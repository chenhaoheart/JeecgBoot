package org.jeecg.modules.airag.shreport.materialagent;

import org.bsc.langgraph4j.state.AgentState;
import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资料报告 Agent 图状态（独立于现有 ShReportGraphState / ai_flow 流程）。
 * 节点返回的 Map 按 key 整份覆盖（不使用 appender），与现有报告图一致。
 */
public class MaterialReportAgentState extends AgentState {

    public static final String RUN_ID = "runId";
    public static final String BATCH_NO = "batchNo";
    public static final String REPORT_ID = "reportId";
    public static final String REPORT_NAME = "reportName";
    public static final String REPORT_MODE = "reportMode";
    public static final String LINKED_LYBM = "linkedLybm";
    public static final String LINKED_LYMC = "linkedLymc";
    public static final String LYBM = "lybm";
    public static final String LYMC = "lymc";
    public static final String REQUIREMENT = "requirement";
    public static final String BASE_REQUIREMENT = "baseRequirement";
    public static final String OUTLINE = "outline";
    public static final String MODEL_ID = "modelId";
    public static final String THOUGHT_LEVEL = "thoughtLevel";
    public static final String TARGET_CHAPTERS = "targetChapters";
    public static final String CHAPTERS = "chapters";
    public static final String CITATIONS = "citations";
    public static final String QC_ISSUES = "qcIssues";
    public static final String CONSISTENCY_ISSUES = "consistencyIssues";
    public static final String RETRY_COUNT = "retryCount";
    public static final String MAX_RETRY = "maxRetry";
    public static final String CANCELLED = "cancelled";
    public static final String FULL_REPORT = "fullReport";
    public static final String CH7_WRITTEN = "ch7Written";
    public static final String SUCCESS = "success";
    public static final String BLOCKED = "blocked";
    public static final String PLAN_ONLY = "planOnly";
    public static final String COVERAGE_JSON = "coverageJson";
    public static final String EVIDENCE_COUNT = "evidenceCount";
    public static final String ERROR = "error";

    public static final String ROUTE_END = "end";
    public static final String ROUTE_ANALYZE = "analyze";
    public static final String ROUTE_DRAFT = "draft";
    public static final String ROUTE_REPAIR = "repair";
    public static final String ROUTE_WRITE_CH7 = "write_ch7";
    public static final String ROUTE_CONSISTENCY = "consistency";
    public static final String ROUTE_PERSIST = "persist";

    public MaterialReportAgentState(Map<String, Object> initData) {
        super(initData);
    }

    public static Map<String, Object> initial(String runId, String batchNo, String lybm, String lymc,
                                              String requirement, String outline, String modelId,
                                              String thoughtLevel, List<Integer> targetChapters,
                                              boolean fullReport, int maxRetry, boolean planOnly) {
        return initialForTask(runId, batchNo, null, null, null, lybm, lymc, requirement, outline, modelId,
                thoughtLevel, targetChapters, fullReport, maxRetry, planOnly);
    }

    /**
     * 资料独立报告任务初始化：reportId/reportMode 贯穿；material 模式 lybm 可空，
     * lymc 作为报告展示名（=reportName）。
     */
    public static Map<String, Object> initialForTask(String runId, String batchNo, String reportId,
                                                     String reportName, String reportMode,
                                                     String linkedLybm, String linkedLymc,
                                                     String requirement, String outline, String modelId,
                                                     String thoughtLevel, List<Integer> targetChapters,
                                                     boolean fullReport, int maxRetry, boolean planOnly) {
        Map<String, Object> m = new HashMap<>();
        m.put(RUN_ID, nvl(runId));
        m.put(BATCH_NO, nvl(batchNo));
        m.put(REPORT_ID, nvl(reportId));
        m.put(REPORT_NAME, nvl(reportName));
        m.put(REPORT_MODE, nvl(reportMode).isBlank() ? "material" : reportMode);
        m.put(LINKED_LYBM, nvl(linkedLybm));
        m.put(LINKED_LYMC, nvl(linkedLymc));
        m.put(LYBM, nvl(linkedLybm));
        m.put(LYMC, nvl(lymcOr(reportName, linkedLymc)));
        m.put(REQUIREMENT, nvl(requirement));
        m.put(BASE_REQUIREMENT, nvl(requirement));
        m.put(OUTLINE, nvl(outline));
        m.put(MODEL_ID, nvl(modelId));
        m.put(THOUGHT_LEVEL, nvl(thoughtLevel));
        m.put(TARGET_CHAPTERS, new ArrayList<>(targetChapters));
        m.put(CHAPTERS, new LinkedHashMap<String, String>());
        m.put(CITATIONS, new LinkedHashMap<String, String>());
        m.put(QC_ISSUES, new LinkedHashMap<String, List<ShReportQcIssue>>());
        m.put(CONSISTENCY_ISSUES, new ArrayList<ShReportQcIssue>());
        m.put(RETRY_COUNT, 0);
        m.put(MAX_RETRY, maxRetry);
        m.put(CANCELLED, false);
        m.put(FULL_REPORT, fullReport);
        m.put(CH7_WRITTEN, false);
        m.put(SUCCESS, false);
        m.put(BLOCKED, false);
        m.put(PLAN_ONLY, planOnly);
        m.put(COVERAGE_JSON, "");
        m.put(EVIDENCE_COUNT, 0);
        m.put(ERROR, "");
        return m;
    }

    public String runId() {
        return str(RUN_ID);
    }

    public String batchNo() {
        return str(BATCH_NO);
    }

    public String reportId() {
        return str(REPORT_ID);
    }

    public String reportName() {
        String rn = str(REPORT_NAME);
        if (!rn.isBlank()) {
            return rn;
        }
        String mc = str(LYMC);
        return mc.isBlank() ? str(LINKED_LYMC) : mc;
    }

    public boolean hasReportTask() {
        return !reportId().isBlank();
    }

    /** 资料独立模式：无 reportId 的旧流域模式按 hybrid 兼容处理 */
    public String reportMode() {
        String mode = str(REPORT_MODE);
        if (mode.isBlank()) {
            return reportId().isBlank() ? "hybrid" : "material";
        }
        return mode;
    }

    public boolean materialOnly() {
        return hasReportTask() && "material".equalsIgnoreCase(reportMode());
    }

    public boolean hybridMode() {
        return !materialOnly();
    }

    public String lybm() {
        return str(LYBM);
    }

    public String lymc() {
        return str(LYMC);
    }

    public String requirement() {
        return str(REQUIREMENT);
    }

    public String baseRequirement() {
        return str(BASE_REQUIREMENT);
    }

    public String outline() {
        return str(OUTLINE);
    }

    public String modelId() {
        return str(MODEL_ID);
    }

    public String thoughtLevel() {
        return str(THOUGHT_LEVEL);
    }

    public List<Integer> targetChapters() {
        return intList(TARGET_CHAPTERS);
    }

    public Map<Integer, String> chapters() {
        Object v = value(CHAPTERS).orElse(null);
        if (v instanceof Map<?, ?> raw) {
            Map<Integer, String> out = new LinkedHashMap<>();
            raw.forEach((k, val) -> out.put(toInt(k), val == null ? "" : String.valueOf(val)));
            return out;
        }
        return new LinkedHashMap<>();
    }

    public static Map<String, String> chaptersPayload(Map<Integer, String> chapters) {
        Map<String, String> out = new LinkedHashMap<>();
        if (chapters != null) {
            chapters.forEach((k, v) -> out.put(String.valueOf(k), v == null ? "" : v));
        }
        return out;
    }

    public Map<String, String> citations() {
        Object v = value(CITATIONS).orElse(null);
        if (v instanceof Map<?, ?> raw) {
            Map<String, String> out = new LinkedHashMap<>();
            raw.forEach((k, val) -> out.put(String.valueOf(k), val == null ? "" : String.valueOf(val)));
            return out;
        }
        return new LinkedHashMap<>();
    }

    public Map<Integer, List<ShReportQcIssue>> qcIssues() {
        Object v = value(QC_ISSUES).orElse(null);
        if (v instanceof Map<?, ?> raw) {
            Map<Integer, List<ShReportQcIssue>> out = new LinkedHashMap<>();
            raw.forEach((k, val) -> {
                List<ShReportQcIssue> list = new ArrayList<>();
                if (val instanceof Collection<?> c) {
                    for (Object o : c) {
                        if (o instanceof ShReportQcIssue issue) {
                            list.add(issue);
                        }
                    }
                }
                out.put(toInt(k), list);
            });
            return out;
        }
        return new LinkedHashMap<>();
    }

    public static Map<String, List<ShReportQcIssue>> qcIssuesPayload(Map<Integer, List<ShReportQcIssue>> issues) {
        Map<String, List<ShReportQcIssue>> out = new LinkedHashMap<>();
        if (issues != null) {
            issues.forEach((k, v) -> out.put(String.valueOf(k), v == null ? List.of() : v));
        }
        return out;
    }

    public List<ShReportQcIssue> consistencyIssues() {
        Object v = value(CONSISTENCY_ISSUES).orElse(null);
        List<ShReportQcIssue> list = new ArrayList<>();
        if (v instanceof Collection<?> c) {
            for (Object o : c) {
                if (o instanceof ShReportQcIssue issue) {
                    list.add(issue);
                }
            }
        }
        return list;
    }

    public int retryCount() {
        return toInt(value(RETRY_COUNT).orElse(0));
    }

    public int maxRetry() {
        return toInt(value(MAX_RETRY).orElse(2));
    }

    public boolean cancelled() {
        return Boolean.TRUE.equals(value(CANCELLED).orElse(false));
    }

    public boolean fullReport() {
        return Boolean.TRUE.equals(value(FULL_REPORT).orElse(false));
    }

    public boolean ch7Written() {
        return Boolean.TRUE.equals(value(CH7_WRITTEN).orElse(false));
    }

    public boolean success() {
        return Boolean.TRUE.equals(value(SUCCESS).orElse(false));
    }

    public boolean blocked() {
        return Boolean.TRUE.equals(value(BLOCKED).orElse(false));
    }

    public boolean planOnly() {
        return Boolean.TRUE.equals(value(PLAN_ONLY).orElse(false));
    }

    /** 工作台单章重新生成：仅重写目标章节，跳过跨章校验避免连带改写其它章节 */
    public boolean singleChapterRewrite() {
        return !fullReport() && targetChapters().size() == 1;
    }

    public String coverageJson() {
        return str(COVERAGE_JSON);
    }

    public int evidenceCount() {
        return toInt(value(EVIDENCE_COUNT).orElse(0));
    }

    public String error() {
        return str(ERROR);
    }

    public boolean hasBlocking() {
        for (List<ShReportQcIssue> issues : qcIssues().values()) {
            if (hasBlockingIssues(issues)) {
                return true;
            }
        }
        return false;
    }

    public List<Integer> failedChapters() {
        List<Integer> failed = new ArrayList<>();
        qcIssues().forEach((ch, issues) -> {
            if (hasBlockingIssues(issues)) {
                failed.add(ch);
            }
        });
        Collections.sort(failed);
        return failed;
    }

    public List<Integer> consistencyConflictChapters() {
        List<Integer> nos = new ArrayList<>();
        for (ShReportQcIssue issue : consistencyIssues()) {
            if (issue == null) {
                continue;
            }
            for (int n : issue.chapterNos()) {
                if (n >= 1 && n <= 7 && !nos.contains(n)) {
                    nos.add(n);
                }
            }
        }
        Collections.sort(nos);
        return nos;
    }

    /** prepare 后：无可用资料 -> end，否则进入 analyze */
    public String routeAfterPrepare() {
        if (cancelled() || blocked()) {
            return ROUTE_END;
        }
        return ROUTE_ANALYZE;
    }

    /** plan 后：仅出计划 -> end，否则进入 draft */
    public String routeAfterPlan() {
        if (cancelled()) {
            return ROUTE_END;
        }
        return planOnly() ? ROUTE_END : ROUTE_DRAFT;
    }

    /** verify 后：阻断且可重试 -> repair；否则写第7章或进入跨章校验 */
    public String routeAfterVerify() {
        if (cancelled()) {
            return ROUTE_CONSISTENCY;
        }
        if (hasBlocking() && retryCount() < maxRetry()) {
            return ROUTE_REPAIR;
        }
        if (fullReport() && !ch7Written()) {
            return ROUTE_WRITE_CH7;
        }
        return ROUTE_CONSISTENCY;
    }

    /** 跨章校验后：矛盾且可重试 -> repair，否则 persist */
    public String routeAfterConsistency() {
        if (cancelled()) {
            return ROUTE_PERSIST;
        }
        if (!consistencyConflictChapters().isEmpty() && retryCount() < maxRetry()) {
            return ROUTE_REPAIR;
        }
        return ROUTE_PERSIST;
    }

    private static boolean hasBlockingIssues(List<ShReportQcIssue> issues) {
        if (issues == null) {
            return false;
        }
        return issues.stream().anyMatch(ShReportQcIssue::isBlock);
    }

    private String str(String key) {
        return value(key).map(v -> v == null ? "" : String.valueOf(v)).orElse("");
    }

    private List<Integer> intList(String key) {
        Object v = value(key).orElse(null);
        List<Integer> out = new ArrayList<>();
        if (v instanceof Collection<?> c) {
            for (Object o : c) {
                out.add(toInt(o));
            }
        }
        return out;
    }

    private static int toInt(Object o) {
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

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String lymcOr(String reportName, String lymc) {
        if (reportName != null && !reportName.isBlank()) {
            return reportName;
        }
        return lymc == null ? "" : lymc;
    }
}