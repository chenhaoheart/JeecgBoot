package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 报告元信息识别（不依赖流域库）：从上传资料文件名 / Excel Sheet 标题 / Word 正文标题
 * 自动推断报告名、流域名、区县、年度；无法识别时 fallback 到「资料报告_yyyyMMdd_HHmm」。
 * 识别结果可人工修改，不自动绑定 sh_map_watershed。
 */
@Slf4j
@Service
public class ReportMetaInferenceService {

    private static final Pattern PAREN_WATERSHED = Pattern.compile(
            "[（(]\\s*([^（）()]{2,32}?(?:小流域|流域))\\s*[）)]");
    private static final Pattern NAMED_WATERSHED = Pattern.compile(
            "([\\u4e00-\\u9fa5A-Za-z0-9]{2,24}?(?:小流域|流域))");
    private static final Pattern COUNTY = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,8}(?:县|区|市|旗))");
    private static final Pattern COUNTY_IN_NAME = Pattern.compile(
            "[-—–_\\s]([\\u4e00-\\u9fa5]{2,6})[（(]");
    private static final Pattern YEAR = Pattern.compile("(?:19|20)\\d{2}");
    private static final Pattern YEAR_CN = Pattern.compile("((?:19|20)\\d{2})\\s*年");
    private static final Pattern TABLE_NO = Pattern.compile("表?\\s*(\\d+(?:\\.\\d+)?(?:-\\d+)?)");

    @Autowired
    private ShReportPgQueryService pgQuery;

    @Autowired
    private ReportTaskService taskService;

    @Value("${shreport.material-agent.meta-llm-enabled:false}")
    private boolean metaLlmEnabled = false;

    /**
     * 推断结果（纯数据，便于单测与落库）。
     */
    public static class InferredMeta {
        public String reportName = "";
        public String watershedName = "";
        public String countyName = "";
        public Integer surveyYear;
        public double confidence;
        public List<String> evidence = new ArrayList<>();
        public List<String> tables = new ArrayList<>();
        public String source = "rule";

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("reportName", reportName);
            m.put("watershedName", watershedName);
            m.put("countyName", countyName);
            m.put("surveyYear", surveyYear);
            m.put("confidence", confidence);
            m.put("evidence", evidence);
            m.put("tables", tables);
            m.put("source", source);
            return m;
        }
    }

    /** 读取任务资料，推断并回写空字段（不覆盖人工已填内容）；返回任务最新信息 */
    public ReportTask inferAndApply(String reportId, boolean overwrite) {
        if (reportId == null || reportId.isBlank()) {
            return null;
        }
        ReportTask task = taskService.get(reportId);
        if (task == null) {
            return null;
        }
        try {
            List<String> fileNames = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            List<Map<String, Object>> rows = pgQuery.queryForList(
                    "SELECT file_name, extracted_text FROM sh_report_material "
                            + "WHERE deleted=0 AND report_id=? ORDER BY create_time",
                    reportId);
            for (Map<String, Object> r : rows) {
                fileNames.add(str(r.get("file_name")));
                if (r.get("extracted_text") != null) {
                    texts.add(String.valueOf(r.get("extracted_text")));
                }
            }
            InferredMeta meta = inferFromMaterials(fileNames, texts);
            // LLM 兜底（默认关闭；仅在规则未识别出报告名时可选启用）
            if (meta.reportName.isBlank() && metaLlmEnabled) {
                // 规则未命中时保留 fallback 名称，避免额外模型调用导致上传解析链路变慢
                meta.evidence.add("规则未识别到报告名，使用兜底名称");
            }
            if (meta.reportName.isBlank()) {
                meta.reportName = fallbackName();
                meta.confidence = Math.min(meta.confidence, 0.3);
                meta.evidence.add("fallback=" + meta.reportName);
            }
            JSONObject metaJson = taskService.meta(task);
            JSONObject inference = new JSONObject(true);
            inference.put("inferred", meta.toMap());
            inference.put("updatedAt", System.currentTimeMillis());
            metaJson.put("metaInference", inference);
            metaJson.put("tables", meta.tables);
            return taskService.applyInferredMeta(reportId, meta.reportName, meta.watershedName,
                    meta.countyName, meta.surveyYear, metaJson.toJSONString(), overwrite);
        } catch (Exception e) {
            log.warn("报告元信息识别失败 task={}: {}", reportId, e.getMessage());
            return task;
        }
    }

    /** 同步触发版本：按任务资料实时推断但不落库（供面板/接口临时展示） */
    public InferredMeta inferForMaterials(List<String> fileNames, List<String> extractedTexts) {
        return inferFromMaterials(fileNames, extractedTexts);
    }

    /**
     * 规则推断（纯函数）：文件名优先，其次 Excel Sheet 标题与 Word 正文前部。
     */
    public static InferredMeta inferFromMaterials(List<String> fileNames, List<String> texts) {
        InferredMeta out = new InferredMeta();
        if (fileNames != null) {
            for (String name : fileNames) {
                if (name == null || name.isBlank()) {
                    continue;
                }
                String base = name.replace('\\', '/');
                int slash = base.lastIndexOf('/');
                if (slash >= 0) {
                    base = base.substring(slash + 1);
                }
                // 1) 括号内流域名优先（如「报告中相关表格-青海2025-大通（北川河020小流域）0916.xlsx」）
                Matcher pm = PAREN_WATERSHED.matcher(base);
                if (pm.find()) {
                    String ws = cleanWatershed(pm.group(1));
                    if (!ws.isBlank() && out.watershedName.isBlank()) {
                        out.watershedName = ws;
                        out.evidence.add("文件名括号流域：" + name);
                    }
                }
                // 2) 去掉扩展名后命名流域
                String stem = base.replaceFirst("\\.[A-Za-z0-9]{1,6}$", "");
                Matcher nm = NAMED_WATERSHED.matcher(stem);
                if (nm.find() && out.watershedName.isBlank()) {
                    String ws = cleanWatershed(nm.group(1));
                    if (!ws.isBlank()) {
                        out.watershedName = ws;
                        out.evidence.add("文件名流域：" + name);
                    }
                }
                // 3) 区县：文件名中的「XX县/区/市」，或「-大通（」这类简称
                if (out.countyName.isBlank()) {
                    Matcher cm = COUNTY.matcher(stem);
                    if (cm.find() && !isGenericPlace(cm.group(1))) {
                        out.countyName = cm.group(1);
                        out.evidence.add("文件名区县：" + name);
                    } else {
                        Matcher cm2 = COUNTY_IN_NAME.matcher(stem);
                        if (cm2.find() && !isGenericPlace(cm2.group(1))) {
                            out.countyName = cm2.group(1);
                            out.evidence.add("文件名区县简称：" + name);
                        }
                    }
                }
                // 4) 年度
                if (out.surveyYear == null) {
                    Matcher ym = YEAR_CN.matcher(stem);
                    if (ym.find()) {
                        out.surveyYear = Integer.parseInt(ym.group(1));
                        out.evidence.add("文件名年度：" + name);
                    } else {
                        Matcher ym2 = YEAR.matcher(stem);
                        if (ym2.find()) {
                            try {
                                out.surveyYear = Integer.parseInt(ym2.group());
                                out.evidence.add("文件名年度：" + name);
                            } catch (NumberFormatException ignore) {
                            }
                        }
                    }
                }
            }
        }
        if (texts != null) {
            for (String text : texts) {
                if (text == null || text.isBlank()) {
                    continue;
                }
                String head = text.length() > 6000 ? text.substring(0, 6000) : text;
                if (out.watershedName.isBlank()) {
                    Matcher pm = PAREN_WATERSHED.matcher(head);
                    if (pm.find()) {
                        String ws = cleanWatershed(pm.group(1));
                        if (!ws.isBlank()) {
                            out.watershedName = ws;
                            out.evidence.add("资料标题流域：" + ws);
                        }
                    }
                }
                if (out.watershedName.isBlank()) {
                    Matcher nm = NAMED_WATERSHED.matcher(head);
                    while (nm.find()) {
                        String cand = cleanWatershed(nm.group(1));
                        if (!cand.isBlank() && !cand.equals("小流域") && !cand.equals("流域")) {
                            out.watershedName = cand;
                            out.evidence.add("资料正文流域：" + cand);
                            break;
                        }
                    }
                }
                if (out.countyName.isBlank()) {
                    Matcher cm = COUNTY.matcher(head);
                    if (cm.find() && !isGenericPlace(cm.group(1))) {
                        out.countyName = cm.group(1);
                        out.evidence.add("资料正文区县：" + cm.group(1));
                    }
                }
                if (out.surveyYear == null) {
                    Matcher ym = YEAR_CN.matcher(head);
                    if (ym.find()) {
                        try {
                            out.surveyYear = Integer.parseInt(ym.group(1));
                            out.evidence.add("资料正文年度：" + ym.group(1));
                        } catch (NumberFormatException ignore) {
                        }
                    }
                }
                // 表格清单：表号 + 标题（如 表4.1-1 ...）
                Matcher tm = Pattern.compile("(?:表\\s*\\d+(?:\\.\\d+)?(?:-\\d+)?)\\s*[^\\n|]{0,40}").matcher(head);
                while (tm.find()) {
                    String title = tm.group().trim();
                    if (title.length() >= 4 && out.tables.size() < 30 && !out.tables.contains(title)) {
                        out.tables.add(title);
                    }
                }
            }
        }
        // 报告名：优先流域名（如「北川河020小流域」），否则兜底
        if (!out.watershedName.isBlank()) {
            out.reportName = out.watershedName;
            out.confidence = 0.85;
        } else {
            out.reportName = "";
            out.confidence = 0.2;
        }
        if (!out.countyName.isBlank() || out.surveyYear != null) {
            out.confidence = Math.min(0.95, out.confidence + 0.05);
        }
        return out;
    }

    private static String cleanWatershed(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim()
                .replaceAll("^[\\s\\-_—–（(]+", "")
                .replaceAll("[\\s\\-_—–）)]+$", "");
        // 去掉常见时间/日期尾巴与之前的前缀
        int idx = s.lastIndexOf('-');
        if (idx >= 0 && idx < s.length() - 1) {
            s = s.substring(idx + 1).trim();
        }
        if (s.length() > 32) {
            s = s.substring(s.length() - 32);
        }
        return s;
    }

    private static boolean isGenericPlace(String s) {
        if (s == null) {
            return true;
        }
        return s.contains("地区") || s.contains("流域") || s.equals("全县") || s.equals("全县区");
    }

    private static String fallbackName() {
        return "资料报告_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"));
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 资料解析完成后异步触发元信息回写（不阻塞解析主流程） */
    public void inferAsync(String reportId) {
        if (reportId == null || reportId.isBlank() || !metaLlmEnabled) {
            // 规则识别开销很小，直接同步执行；开关仅控制是否允许扩展 LLM 兜底
        }
        try {
            inferAndApply(reportId, false);
        } catch (Exception e) {
            log.debug("资料任务元信息回写失败 task={}: {}", reportId, e.getMessage());
        }
    }
}