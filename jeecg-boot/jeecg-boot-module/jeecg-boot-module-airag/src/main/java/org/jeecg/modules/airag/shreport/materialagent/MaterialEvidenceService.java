package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.shreport.component.ShReportConcurrencyLimiter;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资料证据服务：按结构分块、调用模型抽取事实证据（LLM 失败时规则兜底），
 * 证据按资料版本缓存，生成时按章节检索证据束。
 * 不依赖 airag_flow / LiteFlow。
 */
@Slf4j
@Service
public class MaterialEvidenceService {

    private static final Pattern YEAR_PATTERN = Pattern.compile("((?:19|20)\\d{2})\\s*年");
    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(km²|km2|平方公里|平方千米|km|KM|公里|千米|米|m|人|户|处|个|%|‰|m³/s|m³|万元)");
    private static final String[] GENERAL_KEYS = {"数据", "数值", "数量", "指标", "统计"};

    @Autowired
    private ShReportPgQueryService pgQuery;

    @Autowired(required = false)
    private AIChatHandler aiChatHandler;

    @Autowired(required = false)
    private ShReportConcurrencyLimiter concurrencyLimiter;

    @Autowired
    private MaterialReportPrompts prompts;

    @Value("${shreport.material-agent.analysis-llm-enabled:true}")
    private boolean analysisLlmEnabled = true;

    @Value("${shreport.material-agent.analysis-model-id:}")
    private String analysisModelId;

    @Value("${shreport.material-agent.chunk-chars:1200}")
    private int chunkChars = 1200;

    @Value("${shreport.material-agent.max-chunks-per-material:8}")
    private int maxChunksPerMaterial = 8;

    @Value("${shreport.material-agent.chapter-evidences:12}")
    private int chapterEvidences = 12;

    @Value("${shreport.material-agent.chapter-evidence-chars:8000}")
    private int chapterEvidenceChars = 8000;

    // ==================================================== 资料查询

    public List<Map<String, Object>> readyMaterials(String lybm, String batchNo) {
        return readyMaterialsFor(null, lybm, batchNo);
    }

    public List<Map<String, Object>> readyMaterialsByReport(String reportId, String batchNo) {
        return readyMaterialsFor(reportId, null, batchNo);
    }

    /** 已解析资料：reportId 优先（资料独立任务），否则按旧流域 lybm 兼容 */
    public List<Map<String, Object>> readyMaterialsFor(String reportId, String lybm, String batchNo) {
        if (!empty(reportId)) {
            return pgQuery.queryForList(
                    "SELECT id, report_id, lybm, lymc, batch_no, file_name, file_type, ext, category, chapter_nos, "
                            + "data_override, parse_status, analysis_status, analysis_version, extracted_text, update_time "
                            + "FROM sh_report_material WHERE deleted=0 AND parse_status='ready' AND report_id=? "
                            + "ORDER BY data_override DESC, create_time DESC",
                    reportId);
        }
        if (empty(lybm)) {
            return List.of();
        }
        return pgQuery.queryForList(
                "SELECT id, report_id, lybm, lymc, batch_no, file_name, file_type, ext, category, chapter_nos, data_override, "
                        + "parse_status, analysis_status, analysis_version, extracted_text, update_time "
                        + "FROM sh_report_material WHERE deleted=0 AND parse_status='ready' "
                        + "AND COALESCE(lybm,'')=COALESCE(?,'') "
                        + "ORDER BY data_override DESC, create_time DESC",
                lybm);
    }

    public List<Map<String, Object>> allMaterialsStatus(String lybm, String batchNo) {
        return allMaterialsStatusFor(null, lybm, batchNo);
    }

    public List<Map<String, Object>> allMaterialsStatusByReport(String reportId, String batchNo) {
        return allMaterialsStatusFor(reportId, null, batchNo);
    }

    public List<Map<String, Object>> allMaterialsStatusFor(String reportId, String lybm, String batchNo) {
        if (!empty(reportId)) {
            return pgQuery.queryForList(
                    "SELECT id, report_id, file_name, file_type, category, chapter_nos, data_override, parse_status, "
                            + "analysis_status, analyzed_at, update_time "
                            + "FROM sh_report_material WHERE deleted=0 AND report_id=? "
                            + "ORDER BY create_time DESC",
                    reportId);
        }
        if (empty(lybm)) {
            return List.of();
        }
        return pgQuery.queryForList(
                "SELECT id, report_id, file_name, file_type, category, chapter_nos, data_override, parse_status, "
                        + "analysis_status, analyzed_at, update_time "
                        + "FROM sh_report_material WHERE deleted=0 "
                        + "AND COALESCE(lybm,'')=COALESCE(?,'') "
                        + "ORDER BY create_time DESC",
                lybm);
    }

    public int countUnready(String lybm, String batchNo) {
        return countUnreadyFor(null, lybm, batchNo);
    }

    public int countUnreadyByReport(String reportId, String batchNo) {
        return countUnreadyFor(reportId, null, batchNo);
    }

    public int countUnreadyFor(String reportId, String lybm, String batchNo) {
        if (!empty(reportId)) {
            Integer n = pgQuery.queryForObject(
                    "SELECT COUNT(*) FROM sh_report_material WHERE deleted=0 AND report_id=? "
                            + "AND parse_status IN ('pending','parsing')",
                    Integer.class, reportId);
            return n == null ? 0 : n;
        }
        if (empty(lybm)) {
            return 0;
        }
        Integer n = pgQuery.queryForObject(
                "SELECT COUNT(*) FROM sh_report_material WHERE deleted=0 AND COALESCE(lybm,'')=COALESCE(?,'') "
                        + "AND parse_status IN ('pending','parsing')",
                Integer.class, lybm);
        return n == null ? 0 : n;
    }

    public boolean hasHistoryMaterials(String lybm, String batchNo) {
        return hasHistoryMaterialsFor(null, lybm, batchNo);
    }

    public boolean hasHistoryMaterialsFor(String reportId, String lybm, String batchNo) {
        if (!empty(reportId)) {
            Integer n = pgQuery.queryForObject(
                    "SELECT COUNT(*) FROM sh_report_material WHERE deleted=0 AND parse_status='ready' "
                            + "AND report_id=? "
                            + "AND (category='历史山洪调查' OR COALESCE(chapter_nos,'') LIKE '%5%')",
                    Integer.class, reportId);
            return n != null && n > 0;
        }
        if (empty(lybm)) {
            return false;
        }
        Integer n = pgQuery.queryForObject(
                "SELECT COUNT(*) FROM sh_report_material WHERE deleted=0 AND parse_status='ready' "
                        + "AND COALESCE(lybm,'')=COALESCE(?,'') "
                        + "AND (category='历史山洪调查' OR COALESCE(chapter_nos,'') LIKE '%5%')",
                Integer.class, lybm);
        return n != null && n > 0;
    }

    // ==================================================== 证据抽取

    /**
     * 分析全部 ready 资料。单份失败只记录并跳过，不阻塞其它资料。
     *
     * @return 成功抽取的证据总数
     */
    public int analyzeAll(String lybm, String batchNo, String modelId, String thought,
                          Consumer<String> progress, BooleanSupplier cancelled) {
        return analyzeAllFor(null, lybm, batchNo, modelId, thought, progress, cancelled);
    }

    public int analyzeAllFor(String reportId, String lybm, String batchNo, String modelId, String thought,
                             Consumer<String> progress, BooleanSupplier cancelled) {
        List<Map<String, Object>> materials = readyMaterialsFor(reportId, lybm, batchNo);
        int total = 0;
        for (Map<String, Object> m : materials) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                break;
            }
            String name = str(m.get("file_name"));
            try {
                if (progress != null) {
                    progress.accept("正在分析资料《" + name + "》…");
                }
                List<Map<String, Object>> facts = analyzeMaterial(m, modelId, thought, null);
                total += facts.size();
            } catch (Exception e) {
                log.warn("资料分析失败 id={} file={}: {}", m.get("id"), name, e.getMessage());
                if (progress != null) {
                    progress.accept("资料《" + name + "》分析失败，已跳过：" + clip(e.getMessage(), 100));
                }
            }
        }
        return total;
    }

    public List<Map<String, Object>> analyzeMaterial(Map<String, Object> material, String modelId,
                                                     String thought, Consumer<JSONObject> usageSink) {
        Long materialId = toLong(material.get("id"));
        if (materialId == null) {
            throw new IllegalArgumentException("资料 id 为空");
        }
        String text = str(material.get("extracted_text"));
        String version = contentHash(material);
        String status = str(material.get("analysis_status"));
        String cachedVersion = str(material.get("analysis_version"));
        if ("ready".equals(status) && version.equals(cachedVersion)) {
            List<Map<String, Object>> cached = loadEvidenceByMaterial(materialId);
            if (!cached.isEmpty()) {
                return cached;
            }
        }
        try {
            pgQuery.update("UPDATE sh_report_material SET analysis_status='analyzing', analysis_version=?, "
                    + "update_time=NOW() WHERE id=?", version, materialId);
            pgQuery.update("DELETE FROM sh_report_material_evidence WHERE material_id=?", materialId);
            pgQuery.update("DELETE FROM sh_report_material_chunk WHERE material_id=?", materialId);
            List<Map<String, Object>> chunks = buildChunks(str(material.get("file_type")), text);
            if (chunks.isEmpty() && !text.isBlank()) {
                chunks = List.of(chunkOf(0, 0, text.length(), text, "第1段"));
            }
            if (chunks.size() > Math.max(1, maxChunksPerMaterial)) {
                chunks = new ArrayList<>(chunks.subList(0, Math.max(1, maxChunksPerMaterial)));
            }
            List<Map<String, Object>> allFacts = new ArrayList<>();
            int chunkNo = 0;
            for (Map<String, Object> chunk : chunks) {
                chunkNo++;
                String content = str(chunk.get("content"));
                String anchor = str(chunk.get("anchor"));
                Long chunkId = pgQuery.queryForObject(
                        "INSERT INTO sh_report_material_chunk (material_id, chunk_no, sheet_name, char_start, char_end, "
                                + "content, token_estimate) VALUES (?,?,?,?,?,?,?) RETURNING id",
                        Long.class, materialId, chunkNo, blankToNull(str(chunk.get("sheetName"))),
                        chunk.get("charStart"), chunk.get("charEnd"), content,
                        Math.max(1, content.length() / 2));
                List<Map<String, Object>> facts = extractFromChunk(material, content, anchor, modelId, thought, usageSink);
                for (Map<String, Object> fact : facts) {
                    fact.put("materialId", materialId);
                    fact.put("chunkId", chunkId);
                    allFacts.add(insertEvidence(material, fact, version));
                }
            }
            pgQuery.update("UPDATE sh_report_material SET analysis_status='ready', analysis_version=?, "
                    + "analyzed_at=NOW(), update_time=NOW() WHERE id=?", version, materialId);
            return allFacts;
        } catch (Exception e) {
            try {
                pgQuery.update("UPDATE sh_report_material SET analysis_status='failed', update_time=NOW() WHERE id=?",
                        materialId);
            } catch (Exception ignore) {
            }
            throw new IllegalStateException(e.getMessage() == null ? "资料分析失败" : e.getMessage(), e);
        }
    }

    private List<Map<String, Object>> extractFromChunk(Map<String, Object> material, String content, String anchor,
                                                       String modelId, String thought,
                                                       Consumer<JSONObject> usageSink) {
        String fileName = str(material.get("file_name"));
        String chapterHint = str(material.get("chapter_nos"));
        if (analysisLlmEnabled && aiChatHandler != null && !content.isBlank()) {
            try {
                List<ChatMessage> messages = new ArrayList<>();
                messages.add(SystemMessage.from(prompts.extractSystemPrompt()));
                String user = "资料文件名：" + fileName + "\n定位：" + anchor
                        + (chapterHint.isBlank() ? "" : "\n资料章节标签：" + chapterHint)
                        + "\n\n资料片段：\n" + clip(content, Math.max(400, chunkChars * 2));
                messages.add(UserMessage.from(user));
                AIChatParams params = new AIChatParams();
                params.setTemperature(0.0);
                params.setNoThinking(true);
                String useModel = !empty(modelId) ? modelId : analysisModelId;
                String respText;
                JSONObject resp;
                if (concurrencyLimiter != null) {
                    final String finalModel = useModel;
                    resp = concurrencyLimiter.withLlmPermit(
                            () -> aiChatHandler.completionsWithUsage(finalModel, messages, params));
                } else {
                    resp = aiChatHandler.completionsWithUsage(useModel, messages, params);
                }
                respText = resp == null ? null : resp.getString("text");
                if (usageSink != null && resp != null) {
                    JSONObject u = new JSONObject();
                    u.put("scene", "material_analyze");
                    u.put("inputTokens", resp.getLongValue("inputTokens"));
                    u.put("outputTokens", resp.getLongValue("outputTokens"));
                    u.put("estimated", resp.getBooleanValue("estimated"));
                    if (!empty(useModel)) {
                        u.put("model", useModel);
                    }
                    usageSink.accept(u);
                }
                List<Map<String, Object>> parsed = parseFacts(respText);
                if (!parsed.isEmpty()) {
                    return parsed;
                }
            } catch (Exception e) {
                log.debug("资料证据 LLM 抽取失败，改用规则兜底 file={}: {}", fileName, e.getMessage());
            }
        }
        return extractByRules(content, chapterHint, anchor);
    }

    private List<Map<String, Object>> parseFacts(String resp) {
        if (resp == null || resp.isBlank()) {
            return List.of();
        }
        int s = resp.indexOf('[');
        int e = resp.lastIndexOf(']');
        if (s < 0 || e <= s) {
            return List.of();
        }
        try {
            JSONArray arr = JSON.parseArray(resp.substring(s, e + 1));
            List<Map<String, Object>> out = new ArrayList<>();
            if (arr == null) {
                return List.of();
            }
            for (int i = 0; i < arr.size(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o == null) {
                    continue;
                }
                String value = o.getString("value");
                String quote = o.getString("quote");
                if (value == null || value.isBlank()) {
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("factType", firstNonBlank(o.getString("type"), "text"));
                m.put("factKey", firstNonBlank(o.getString("key"), "事实"));
                m.put("factValue", clip(value.trim(), 300));
                m.put("unit", nullToEmpty(o.getString("unit")));
                m.put("year", toInteger(o.getInteger("year")));
                m.put("quote", clip(firstNonBlank(quote, value), 400));
                m.put("sourceAnchor", "");
                m.put("chapterNos", normalizeChapters(o.getString("chapterNos")));
                m.put("confidence", o.getDoubleValue("confidence") <= 0 ? 0.8 : o.getDoubleValue("confidence"));
                out.add(m);
            }
            return out;
        } catch (Exception ex) {
            return List.of();
        }
    }

    /**
     * 规则兜底证据抽取（纯函数，便于单测）：年份、数值+单位、关键描述句。
     */
    public static List<Map<String, Object>> extractByRules(String content, String chapterHint, String anchor) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        String[] segments = content.split("[\\n。；;]");
        for (String raw : segments) {
            String line = raw == null ? "" : raw.trim();
            if (line.length() < 2) {
                continue;
            }
            Matcher ym = YEAR_PATTERN.matcher(line);
            while (ym.find() && out.size() < 20) {
                String year = ym.group(1);
                String key = "年份:" + year;
                if (seen.add(key)) {
                    Map<String, Object> fact = baseFact("year", "历史年份", year, "年", toInteger(year),
                            clip(line, 200), anchor, chapterHint);
                    out.add(fact);
                }
            }
            Matcher nm = NUMBER_PATTERN.matcher(line);
            while (nm.find() && out.size() < 24) {
                String value = nm.group(1);
                String unit = nm.group(2);
                String key = extractKey(line, nm.start());
                String dedupe = "num|" + key + "|" + value + "|" + unit;
                if (seen.add(dedupe)) {
                    Map<String, Object> fact = baseFact("number", key, value, unit, null,
                            clip(line, 200), anchor, chapterHint);
                    out.add(fact);
                }
            }
            if (out.size() < 30 && looksMeaningful(line)) {
                String key = firstNonBlank(keywordOf(line), "关键描述");
                String dedupe = "text|" + clip(line, 60);
                if (seen.add(dedupe)) {
                    Map<String, Object> fact = baseFact("text", key, clip(line, 120), "", null,
                            clip(line, 200), anchor, chapterHint);
                    out.add(fact);
                }
            }
        }
        return out;
    }

    private static Map<String, Object> baseFact(String type, String key, String value, String unit, Integer year,
                                                String quote, String anchor, String chapterHint) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("factType", type);
        m.put("factKey", key);
        m.put("factValue", value);
        m.put("unit", unit == null ? "" : unit);
        m.put("year", year);
        m.put("quote", quote);
        m.put("sourceAnchor", anchor == null ? "" : anchor);
        m.put("chapterNos", normalizeChapters(chapterHint));
        m.put("confidence", 0.65);
        return m;
    }

    private static boolean looksMeaningful(String line) {
        String[] keys = {"山洪", "洪水", "历史", "灾害", "隐患", "流域", "沟道", "桥涵", "人口",
                "面积", "治理", "预警", "监测", "转移", "安置", "损失", "受灾", "调查", "风险", "防治"};
        for (String k : keys) {
            if (line.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static String keywordOf(String line) {
        String[] keys = {"历史山洪灾害", "历史灾害", "受威胁人口", "流域面积", "主沟长度", "沟道比降",
                "隐患点", "桥涵", "防治对象", "防治区", "预警", "监测", "治理", "转移", "损失", "受灾"};
        for (String k : keys) {
            if (line.contains(k)) {
                return k;
            }
        }
        return "关键描述";
    }

    private static String extractKey(String line, int numberStart) {
        int from = Math.max(0, numberStart - 14);
        String prefix = line.substring(from, Math.max(from, numberStart));
        prefix = prefix.replaceAll("[，,、；;：:（）()\\s\\d.-]+", "");
        int cut = prefix.length();
        while (cut > 0 && prefix.charAt(cut - 1) == '的') {
            cut--;
        }
        prefix = prefix.substring(Math.max(0, cut - 8), cut);
        return prefix.length() >= 2 ? prefix : "数据";
    }

    private Map<String, Object> insertEvidence(Map<String, Object> material, Map<String, Object> fact, String version) {
        String chapterNos = normalizeChapters(fact.get("chapterNos") == null ? null : String.valueOf(fact.get("chapterNos")));
        if (chapterNos.isBlank()) {
            chapterNos = normalizeChapters(str(material.get("chapter_nos")));
        }
        String anchor = str(fact.get("sourceAnchor"));
        String sourceAnchor = anchor.isBlank() ? str(material.get("file_name")) : anchor;
        Long id = pgQuery.queryForObject(
                "INSERT INTO sh_report_material_evidence (material_id, chunk_id, chapter_nos, fact_type, fact_key, "
                        + "fact_value, unit, year, quote, source_anchor, confidence, content_hash) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id",
                Long.class, toLong(material.get("id")), toLong(fact.get("chunkId")), chapterNos,
                str(fact.get("factType")), str(fact.get("factKey")), str(fact.get("factValue")),
                str(fact.get("unit")), toInteger(fact.get("year")), str(fact.get("quote")),
                sourceAnchor, fact.get("confidence") instanceof Number n ? n.doubleValue() : 0.7d, version);
        Map<String, Object> row = new LinkedHashMap<>(fact);
        row.put("id", id);
        row.put("chapterNos", chapterNos);
        row.put("sourceAnchor", sourceAnchor);
        return row;
    }

    private List<Map<String, Object>> loadEvidenceByMaterial(Long materialId) {
        return pgQuery.queryForList(
                "SELECT id, material_id, chunk_id, chapter_nos, fact_type, fact_key, fact_value, unit, year, quote, "
                        + "source_anchor, confidence, content_hash FROM sh_report_material_evidence "
                        + "WHERE material_id=? ORDER BY id", materialId);
    }

    // ==================================================== 分块

    public List<Map<String, Object>> buildChunks(String fileType, String text) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        String normalized = text.replace("\r\n", "\n");
        if ("excel".equalsIgnoreCase(fileType) || normalized.contains("\n### ")) {
            String[] parts = normalized.split("(?m)(?=^### )");
            int offset = 0;
            int no = 0;
            for (String part : parts) {
                String p = part == null ? "" : part.trim();
                if (p.isEmpty()) {
                    continue;
                }
                int start = normalized.indexOf(p, offset);
                if (start < 0) {
                    start = offset;
                }
                int end = start + p.length();
                offset = Math.max(end, offset);
                String anchor = "第" + (++no) + "部分";
                String sheet = null;
                if (p.startsWith("### ")) {
                    int nl = p.indexOf('\n');
                    String head = (nl > 0 ? p.substring(0, nl) : p).substring(4).trim();
                    sheet = head;
                    anchor = head;
                }
                if (p.length() <= chunkChars * 2) {
                    out.add(chunkOf(no, start, end, p, anchor, sheet));
                } else {
                    out.addAll(splitLongChunk(no, start, p, anchor, sheet));
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        int max = Math.max(300, chunkChars);
        int start = 0;
        int no = 0;
        while (start < normalized.length() && no < Math.max(1, maxChunksPerMaterial) * 2) {
            int end = Math.min(normalized.length(), start + max);
            if (end < normalized.length()) {
                int br = normalized.lastIndexOf('\n', end);
                if (br > start + max / 2) {
                    end = br;
                }
            }
            String content = normalized.substring(start, end).trim();
            if (!content.isEmpty()) {
                out.add(chunkOf(++no, start, end, content, "第" + no + "段", null));
            }
            start = Math.max(end + 1, start + 1);
        }
        return out;
    }

    private List<Map<String, Object>> splitLongChunk(int no, int baseStart, String text, String anchor, String sheet) {
        List<Map<String, Object>> out = new ArrayList<>();
        int max = Math.max(300, chunkChars);
        int start = 0;
        int part = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + max);
            String content = text.substring(start, end).trim();
            if (!content.isEmpty()) {
                out.add(chunkOf(no * 10 + (++part), baseStart + start, baseStart + end, content,
                        anchor + "（" + part + "）", sheet));
            }
            start = end;
        }
        return out;
    }

    private static Map<String, Object> chunkOf(int no, int start, int end, String content, String anchor) {
        return chunkOf(no, start, end, content, anchor, null);
    }

    private static Map<String, Object> chunkOf(int no, int start, int end, String content, String anchor, String sheet) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chunkNo", no);
        m.put("content", content);
        m.put("anchor", anchor == null || anchor.isBlank() ? "第" + no + "段" : anchor);
        m.put("sheetName", sheet);
        m.put("charStart", start);
        m.put("charEnd", end);
        return m;
    }

    // ==================================================== 章节证据检索

    public static class EvidenceBundle {
        public String block = "";
        public JSONArray citations = new JSONArray();
        public String materialVer = "";
        public int count = 0;
    }

    public EvidenceBundle bundleForChapter(String lybm, String batchNo, int chapterNo) {
        return bundleForChapterFor(null, lybm, batchNo, chapterNo, chapterEvidences, chapterEvidenceChars);
    }

    public EvidenceBundle bundleForChapter(String lybm, String batchNo, int chapterNo, int maxItems, int maxChars) {
        return bundleForChapterFor(null, lybm, batchNo, chapterNo, maxItems, maxChars);
    }

    public EvidenceBundle bundleForChapterFor(String reportId, String lybm, String batchNo, int chapterNo) {
        return bundleForChapterFor(reportId, lybm, batchNo, chapterNo, chapterEvidences, chapterEvidenceChars);
    }

    public EvidenceBundle bundleForChapterFor(String reportId, String lybm, String batchNo, int chapterNo,
                                              int maxItems, int maxChars) {
        EvidenceBundle bundle = new EvidenceBundle();
        List<Map<String, Object>> rows = chapterEvidenceRowsFor(reportId, lybm, batchNo, chapterNo);
        if (rows.isEmpty()) {
            return bundle;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【用户上传资料证据（写作必须优先依据；引用事实需注明来源文件名与定位）】\n");
        int used = 0;
        Set<String> sources = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) {
            if (bundle.count >= Math.max(1, maxItems) || used >= Math.max(1000, maxChars)) {
                break;
            }
            String file = str(r.get("file_name"));
            String anchor = firstNonBlank(str(r.get("source_anchor")), file);
            String type = str(r.get("fact_type"));
            String key = str(r.get("fact_key"));
            String value = str(r.get("fact_value"));
            String unit = str(r.get("unit"));
            String quote = str(r.get("quote"));
            String line = "- [" + type + "] " + key + "：" + value + (unit.isBlank() ? "" : " " + unit);
            if (!quote.isBlank() && !quote.equals(value)) {
                line += "；依据原文：“" + clip(quote, 160) + "”";
            }
            line += "\n";
            String head = "### 来源：" + file + (anchor.equals(file) ? "" : "（" + anchor + "）")
                    + ("1".equals(String.valueOf(r.get("data_override"))) ? "（以此为准）" : "") + "\n";
            if (used + head.length() + line.length() > Math.max(1000, maxChars)) {
                break;
            }
            if (sb.indexOf("### 来源：" + file) < 0) {
                sb.append(head);
            }
            sb.append(line);
            used += head.length() + line.length();
            bundle.count++;
            sources.add(file + "@" + str(r.get("update_time")));
            JSONObject cite = new JSONObject(true);
            cite.put("file", file);
            cite.put("anchor", anchor);
            cite.put("quote", clip(quote, 200));
            cite.put("value", value + (unit.isBlank() ? "" : " " + unit));
            cite.put("dataOverride", "1".equals(String.valueOf(r.get("data_override"))));
            bundle.citations.add(cite);
        }
        if (bundle.count > 0) {
            bundle.block = sb.toString().trim();
            bundle.materialVer = String.join(";", sources);
        }
        return bundle;
    }

    public List<Map<String, Object>> chapterEvidenceRows(String lybm, String batchNo, int chapterNo) {
        return chapterEvidenceRowsFor(null, lybm, batchNo, chapterNo);
    }

    public List<Map<String, Object>> chapterEvidenceRowsFor(String reportId, String lybm, String batchNo, int chapterNo) {
        List<Map<String, Object>> all = allEvidenceRowsFor(reportId, lybm, batchNo);
        List<Map<String, Object>> hits = new ArrayList<>();
        List<Map<String, Object>> fallback = new ArrayList<>();
        for (Map<String, Object> r : all) {
            boolean evHit = coversChapter(str(r.get("evidence_chapters")), chapterNo);
            boolean matHit = coversChapter(str(r.get("material_chapters")), chapterNo);
            String category = str(r.get("category"));
            if (evHit || matHit) {
                hits.add(r);
            } else if ("基础数据".equals(category)) {
                fallback.add(r);
            }
        }
        List<Map<String, Object>> picked = new ArrayList<>(hits);
        if (picked.isEmpty()) {
            picked.addAll(fallback);
        }
        picked.sort(Comparator
                .comparingInt((Map<String, Object> r) -> num(r.get("data_override")) == 1 ? 0 : 1)
                .thenComparingInt(r -> str(r.get("batch_no")).isBlank() ? 1 : 0)
                .thenComparing((Map<String, Object> r) -> doubleVal(r.get("confidence")), Comparator.reverseOrder())
                .thenComparing(r -> str(r.get("id"))));
        return picked;
    }

    public List<Map<String, Object>> allEvidenceRows(String lybm, String batchNo) {
        return allEvidenceRowsFor(null, lybm, batchNo);
    }

    public List<Map<String, Object>> allEvidenceRowsFor(String reportId, String lybm, String batchNo) {
        if (!empty(reportId)) {
            return pgQuery.queryForList(
                    "SELECT e.id, e.material_id, e.chapter_nos AS evidence_chapters, e.fact_type, e.fact_key, "
                            + "e.fact_value, e.unit, e.year, e.quote, e.source_anchor, e.confidence, "
                            + "m.file_name, m.category, m.chapter_nos AS material_chapters, m.data_override, "
                            + "m.batch_no, m.update_time "
                            + "FROM sh_report_material_evidence e "
                            + "JOIN sh_report_material m ON m.id=e.material_id "
                            + "WHERE m.deleted=0 AND m.parse_status='ready' AND m.report_id=? "
                            + "ORDER BY e.id",
                    reportId);
        }
        if (empty(lybm)) {
            return List.of();
        }
        return pgQuery.queryForList(
                "SELECT e.id, e.material_id, e.chapter_nos AS evidence_chapters, e.fact_type, e.fact_key, "
                        + "e.fact_value, e.unit, e.year, e.quote, e.source_anchor, e.confidence, "
                        + "m.file_name, m.category, m.chapter_nos AS material_chapters, m.data_override, "
                        + "m.batch_no, m.update_time "
                        + "FROM sh_report_material_evidence e "
                        + "JOIN sh_report_material m ON m.id=e.material_id "
                        + "WHERE m.deleted=0 AND m.parse_status='ready' "
                        + "AND COALESCE(m.lybm,'')=COALESCE(?,'') "
                        + "ORDER BY e.id",
                lybm);
    }

    /** 第七章写作提示用：读取已落库章节正文（不依赖现有生成服务）。 */
    public List<Map<String, Object>> chapterRowsForPrompt(String batchNo, String lybm) {
        return chapterRowsForPromptFor(null, batchNo, lybm);
    }

    public List<Map<String, Object>> chapterRowsForPromptFor(String reportId, String batchNo, String lybm) {
        if (batchNo == null || batchNo.isBlank()) {
            return List.of();
        }
        try {
            if (!empty(reportId)) {
                return pgQuery.queryForList(
                        "SELECT chapter_no, content FROM sh_report_chapter WHERE batch_no=? "
                                + "AND report_id=? AND status<>'失败' ORDER BY chapter_no",
                        batchNo, reportId);
            }
            return pgQuery.queryForList(
                    "SELECT chapter_no, content FROM sh_report_chapter WHERE batch_no=? "
                            + "AND COALESCE(lybm,'')=COALESCE(?,'') AND status<>'失败' ORDER BY chapter_no",
                    batchNo, lybm);
        } catch (Exception e) {
            return List.of();
        }
    }

    public Map<Integer, String> loadChapterContentsForPrompt(String batchNo, String lybm) {
        return loadChapterContentsForPromptFor(null, batchNo, lybm);
    }

    public Map<Integer, String> loadChapterContentsForPromptFor(String reportId, String batchNo, String lybm) {
        Map<Integer, String> out = new LinkedHashMap<>();
        for (Map<String, Object> r : chapterRowsForPromptFor(reportId, batchNo, lybm)) {
            Object no = r.get("chapter_no");
            if (no instanceof Number n) {
                out.put(n.intValue(), str(r.get("content")));
            }
        }
        return out;
    }

    public String materialVersion(String lybm, String batchNo) {
        return materialVersionFor(null, lybm, batchNo);
    }

    public String materialVersionFor(String reportId, String lybm, String batchNo) {
        List<Map<String, Object>> rows = readyMaterialsFor(reportId, lybm, batchNo);
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add(str(r.get("file_name")) + "@" + str(r.get("update_time")));
        }
        return String.join(";", out);
    }

    // ==================================================== 工具

    public static boolean coversChapter(String chapterNos, int chapterNo) {
        if (chapterNos == null || chapterNos.isBlank()) {
            return false;
        }
        String want = String.valueOf(chapterNo);
        for (String p : chapterNos.split(",")) {
            String s = p.trim();
            if (want.equals(s)) {
                return true;
            }
        }
        return false;
    }

    public static String normalizeChapters(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Set<Integer> nos = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\d+").matcher(raw);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group());
                if (v >= 1 && v <= 7) {
                    nos.add(v);
                }
            } catch (NumberFormatException ignore) {
            }
        }
        List<Integer> sorted = new ArrayList<>(nos);
        sorted.sort(Integer::compareTo);
        List<String> out = new ArrayList<>();
        for (Integer n : sorted) {
            out.add(String.valueOf(n));
        }
        return String.join(",", out);
    }

    private String contentHash(Map<String, Object> material) {
        // 版本只由文件名与正文内容决定：analyzeMaterial 自身会更新 update_time，
        // 若把 update_time 计入哈希，会导致每次生成都缓存失效、重复调用大模型。
        String raw = str(material.get("file_name")) + "|"
                + str(material.get("extracted_text")).length() + "|" + md5(str(material.get("extracted_text")));
        return md5(raw);
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s == null ? 0 : s.hashCode());
        }
    }

    static String clip(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static boolean empty(String s) {
        return s == null || s.isBlank();
    }

    private static String firstNonBlank(String... vals) {
        if (vals != null) {
            for (String v : vals) {
                if (v != null && !v.isBlank()) {
                    return v;
                }
            }
        }
        return "";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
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

    private static double doubleVal(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return o == null ? 0 : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Long toLong(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        if (o == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer toInteger(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        if (o == null) {
            return null;
        }
        try {
            String s = String.valueOf(o).trim();
            return s.isEmpty() ? null : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}