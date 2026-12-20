package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.service.ShReportOutlineService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资料覆盖度分析：按 7 章标准结构统计证据、缺口、冲突，并生成资料增强提纲。
 */
@Slf4j
@Service
public class MaterialCoverageService {

    private static final Pattern NUMBER = Pattern.compile("(-?\\d+(?:\\.\\d+)?)");
    private static final String[] GENERAL_KEYS = {"数据", "数值", "数量", "指标", "统计", "关键描述"};
    private static final String[] CHAPTER_NAMES = {
            "一、流域概况", "二、前期准备", "三、外业调查成果", "四、影响分析",
            "五、历史山洪灾害情况", "六、防治区分析", "七、成果与建议"};

    @Autowired
    private MaterialEvidenceService evidenceService;

    @Autowired(required = false)
    private ShReportConstants.ShReportDataPacketService dataPacketService;

    @Autowired(required = false)
    private ShReportOutlineService outlineService;

    @Autowired(required = false)
    private MaterialTableService tableService;

    public JSONObject buildCoverage(String lybm, String lymc, String batchNo) {
        JSONObject out = new JSONObject(true);
        List<Map<String, Object>> materials = evidenceService.allMaterialsStatus(lybm, batchNo);
        int ready = 0;
        int parsing = 0;
        int failed = 0;
        for (Map<String, Object> m : materials) {
            String st = str(m.get("parse_status"));
            if ("ready".equals(st)) {
                ready++;
            } else if ("pending".equals(st) || "parsing".equals(st)) {
                parsing++;
            } else if ("failed".equals(st)) {
                failed++;
            }
        }
        JSONObject stat = new JSONObject(true);
        stat.put("total", materials.size());
        stat.put("ready", ready);
        stat.put("parsing", parsing);
        stat.put("failed", failed);
        out.put("materials", stat);

        List<Map<String, Object>> evidence = evidenceService.allEvidenceRows(lybm, batchNo);
        List<Map<String, Object>> conflicts = new ArrayList<>();
        JSONArray chapters = new JSONArray();
        List<Integer> gapChapters = new ArrayList<>();
        for (int ch = 1; ch <= 7; ch++) {
            int evidenceCount = 0;
            Set<String> files = new LinkedHashSet<>();
            List<Map<String, Object>> chapterEvidence = new ArrayList<>();
            for (Map<String, Object> r : evidence) {
                boolean hit = MaterialEvidenceService.coversChapter(str(r.get("evidence_chapters")), ch)
                        || MaterialEvidenceService.coversChapter(str(r.get("material_chapters")), ch);
                if (hit) {
                    evidenceCount++;
                    if (!str(r.get("file_name")).isBlank()) {
                        files.add(str(r.get("file_name")));
                    }
                    chapterEvidence.add(r);
                } else if (evidenceCount == 0 && "基础数据".equals(str(r.get("category")))) {
                    // 基础数据兜底不计入命中数，只作为可选参考
                }
            }
            JSONObject c = new JSONObject(true);
            c.put("chapterNo", ch);
            c.put("chapterName", CHAPTER_NAMES[ch - 1]);
            c.put("evidenceCount", evidenceCount);
            c.put("files", new ArrayList<>(files));
            JSONArray tables = ch == 3 && tableService != null ? tableService.tableSummaries(lybm, batchNo) : null;
            boolean hasTables = tables != null && !tables.isEmpty();
            if (hasTables) {
                c.put("tables", tables);
                c.put("tableCount", tables.size());
            }
            String status = evidenceCount >= 3 ? "充足" : (evidenceCount >= 1 ? "有资料" : (hasTables ? "有资料表格" : "缺失"));
            c.put("status", status);
            c.put("gap", evidenceCount == 0 && !hasTables);
            if (evidenceCount == 0 && !hasTables) {
                gapChapters.add(ch);
                c.put("gapText", "本章暂无资料证据，写作时缺失数据统一写「暂无调查数据」，严禁编造。");
            } else if (hasTables) {
                c.put("gapText", "已匹配 Excel 调查成果表 " + tables.size() + " 张，写作时按原表写入并预留现场照片列。");
            } else {
                c.put("gapText", "");
            }
            // 与实测数据包冲突检测（仅对非通用 key 的数值事实）
            if (dataPacketService != null && evidenceCount > 0) {
                String packet = "";
                try {
                    packet = dataPacketService.buildPacket(ch, lybm, lymc,
                            evidenceService.hasHistoryMaterials(lybm, batchNo));
                } catch (Exception e) {
                    log.debug("构建第{}章数据包失败: {}", ch, e.getMessage());
                }
                if (packet != null && !packet.isBlank()) {
                    for (Map<String, Object> ev : chapterEvidence) {
                        Map<String, Object> conflict = detectConflict(ch, ev, packet);
                        if (conflict != null) {
                            conflicts.add(conflict);
                        }
                    }
                }
            }
            chapters.add(c);
        }
        out.put("chapters", chapters);
        out.put("conflicts", conflicts);
        out.put("gaps", gapChapters);
        out.put("summary", summaryText(out));
        return out;
    }

    /**
     * 冲突检测（确定性）：资料数值事实 key 命中数据包同行，且数值不同。
     * 仅作为提示/写作约束，不作为阻断。
     */
    private Map<String, Object> detectConflict(int chapterNo, Map<String, Object> ev, String packet) {
        if (!"number".equalsIgnoreCase(str(ev.get("fact_type")))) {
            return null;
        }
        String key = str(ev.get("fact_key"));
        if (key.isBlank() || key.length() < 2 || isGeneralKey(key)) {
            return null;
        }
        String valText = str(ev.get("fact_value"));
        Double matVal = parseFirstNumber(valText);
        if (matVal == null) {
            return null;
        }
        for (String line : packet.split("\\n")) {
            if (!line.contains(key)) {
                continue;
            }
            Double packetVal = parseFirstNumber(line);
            if (packetVal == null) {
                continue;
            }
            if (Math.abs(packetVal - matVal) > 0.011) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("chapterNo", chapterNo);
                c.put("chapterName", CHAPTER_NAMES[chapterNo - 1]);
                c.put("key", key);
                c.put("materialValue", valText + (str(ev.get("unit")).isBlank() ? "" : " " + str(ev.get("unit"))));
                c.put("packetValue", packetVal);
                c.put("materialFile", str(ev.get("file_name")));
                boolean override = num(ev.get("data_override")) == 1;
                c.put("resolution", override ? "以此为准（资料优先）" : "以实测数据包为准");
                return c;
            }
        }
        return null;
    }

    private static boolean isGeneralKey(String key) {
        for (String g : GENERAL_KEYS) {
            if (g.equals(key)) {
                return true;
            }
        }
        return false;
    }

    private static Double parseFirstNumber(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = NUMBER.matcher(text.replace(",", ""));
        if (m.find()) {
            try {
                return Double.parseDouble(m.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * 资料增强提纲：在标准 7 章提纲基础上，把覆盖度/缺口/冲突写入各章 note，供写作提示词使用。
     */
    public JSONArray buildMaterialOutline(String lymc, String requirement, JSONObject coverage) {
        JSONArray base;
        try {
            base = outlineService != null
                    ? outlineService.buildOutline(lymc, requirement)
                    : ShReportOutlineService.defaultOutline();
        } catch (Exception e) {
            base = ShReportOutlineService.defaultOutline();
        }
        if (base == null || base.isEmpty()) {
            base = ShReportOutlineService.defaultOutline();
        }
        if (coverage != null) {
            JSONArray chapters = coverage.getJSONArray("chapters");
            if (chapters != null) {
                for (int i = 0; i < chapters.size(); i++) {
                    JSONObject cov = chapters.getJSONObject(i);
                    if (cov == null) {
                        continue;
                    }
                    int chNo = cov.getIntValue("chapterNo");
                    JSONObject target = findChapter(base, chNo);
                    if (target == null) {
                        continue;
                    }
                    StringBuilder note = new StringBuilder(str(target.getString("note")));
                    if (chNo == 3 && cov.containsKey("tableCount") && cov.getIntValue("tableCount") > 0) {
                        appendNote(note, "本章必须包含上传 Excel 中的调查成果表（3.2-2、4.1-1～4.5-1），"
                                + "系统会按原表自动追加并预留「现场照片」列；正文逐表说明成果，不得遗漏任何一类。");
                    } else if (cov.getIntValue("evidenceCount") > 0) {
                        JSONArray files = cov.getJSONArray("files");
                        List<String> names = files == null ? List.of() : files.toJavaList(String.class);
                        appendNote(note, "本章有 " + cov.getIntValue("evidenceCount") + " 条资料证据"
                                + (names.isEmpty() ? "" : "（来源：" + String.join("、", names) + "）")
                                + "，具体事实必须标注来源文件名。");
                    } else {
                        appendNote(note, "本章暂无资料证据，缺失数据统一写「暂无调查数据」，严禁编造。");
                    }
                    target.put("note", note.toString());
                }
            }
        }
        return base;
    }

    private static JSONObject findChapter(JSONArray arr, int chapterNo) {
        for (int i = 0; i < arr.size(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o != null && o.getIntValue("chapterNo") == chapterNo) {
                return o;
            }
        }
        return null;
    }

    private static void appendNote(StringBuilder sb, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(' ');
        }
        sb.append(text);
    }

    public String summaryText(JSONObject coverage) {
        if (coverage == null) {
            return "";
        }
        JSONObject materials = coverage.getJSONObject("materials");
        JSONArray chapters = coverage.getJSONArray("chapters");
        JSONArray conflicts = coverage.getJSONArray("conflicts");
        StringBuilder sb = new StringBuilder("资料分析完成：");
        if (materials != null) {
            sb.append("已解析资料 ").append(materials.getIntValue("ready")).append(" 份");
            if (materials.getIntValue("parsing") > 0) {
                sb.append("，解析中 ").append(materials.getIntValue("parsing")).append(" 份");
            }
            if (materials.getIntValue("failed") > 0) {
                sb.append("，解析失败 ").append(materials.getIntValue("failed")).append(" 份");
            }
            sb.append("。");
        }
        if (chapters != null) {
            List<String> covered = new ArrayList<>();
            List<String> gaps = new ArrayList<>();
            for (int i = 0; i < chapters.size(); i++) {
                JSONObject c = chapters.getJSONObject(i);
                if (c == null) {
                    continue;
                }
                String name = c.getString("chapterName");
                if (c.getIntValue("evidenceCount") > 0 || c.getIntValue("tableCount") > 0) {
                    covered.add(name + "(" + c.getIntValue("evidenceCount") + "条"
                            + (c.getIntValue("tableCount") > 0 ? "，原表" + c.getIntValue("tableCount") + "张" : "") + ")");
                } else {
                    gaps.add(name);
                }
            }
            if (!covered.isEmpty()) {
                sb.append("有资料支撑章节：").append(String.join("、", covered)).append("。");
            }
            if (!gaps.isEmpty()) {
                sb.append("资料缺口章节：").append(String.join("、", gaps)).append("。");
            }
        }
        if (conflicts != null && !conflicts.isEmpty()) {
            sb.append("发现 ").append(conflicts.size()).append(" 处资料与数据包疑似冲突，写作时按「以此为准/数据包优先」规则处理。");
        }
        return sb.toString();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static int num(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        if (o == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}