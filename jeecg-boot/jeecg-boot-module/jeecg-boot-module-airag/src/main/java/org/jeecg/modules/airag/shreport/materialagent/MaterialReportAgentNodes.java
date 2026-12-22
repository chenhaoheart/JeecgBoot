package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.RunnableConfig;
import org.jeecg.modules.airag.shreport.component.ShReportQualityChecker;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.jeecg.modules.airag.shreport.service.ShReportMetricService;
import org.jeecg.modules.airag.shreport.service.ShReportOutlineService;
import org.jeecg.modules.airag.shreport.util.ShReportConsistencyChecker;
import org.jeecg.modules.airag.shreport.util.ShReportTextChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 资料报告 Agent 图节点：独立于现有 ShReportGraphNodes / LiteFlow 流程。
 */
@Slf4j
@Component
public class MaterialReportAgentNodes {

    static final String META_LISTENER = "listener";

    @Autowired
    private MaterialEvidenceService evidenceService;

    @Autowired
    private MaterialCoverageService coverageService;

    @Autowired
    private MaterialChapterWriter writer;

    @Autowired
    private ShReportCitationVerifier verifier;

    @Autowired
    private ShReportQualityChecker qualityChecker;

    @Autowired
    private MaterialChapterStore store;

    @Autowired(required = false)
    private ShReportMetricService metricService;

    @Autowired(required = false)
    private ShReportConstants.ShReportDataPacketService dataPacketService;

    @Autowired(required = false)
    private MaterialReportTraceStore traceStore;

    @Autowired(required = false)
    private org.jeecg.modules.airag.shreport.task.ReportTaskService reportTaskService;

    @Autowired(required = false)
    private ReportMetaInferenceService metaInferenceService;

    @Value("${shreport.material-agent.chapter-threads:2}")
    private int chapterThreads = 2;

    private ExecutorService chapterPool;

    @PostConstruct
    public void initPool() {
        int n = Math.max(1, chapterThreads);
        AtomicInteger seq = new AtomicInteger(1);
        chapterPool = Executors.newFixedThreadPool(n, r -> {
            Thread t = new Thread(r, "sh-material-agent-chapter-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdown() {
        if (chapterPool != null) {
            chapterPool.shutdownNow();
        }
    }

    // ==================================================== 节点

    public Map<String, Object> prepare(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_PREPARE, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                out.put(MaterialReportAgentState.BLOCKED, true);
                return out;
            }
            String reportId = state.reportId();
            String lybm = state.lybm();
            if ((reportId == null || reportId.isBlank()) && (lybm == null || lybm.isBlank())) {
                l.text("未找到资料报告任务，请先上传资料或选择要生成报告的流域。");
                out.put(MaterialReportAgentState.BLOCKED, true);
                out.put(MaterialReportAgentState.ERROR, "未找到报告任务或流域");
                return out;
            }
            boolean materialOnly = state.materialOnly();
            String displayName = state.reportName().isBlank()
                    ? (materialOnly ? "资料报告" : "当前流域") : state.reportName();
            List<Map<String, Object>> ready = evidenceService.readyMaterialsFor(reportId, lybm, state.batchNo());
            int unready = evidenceService.countUnreadyFor(reportId, lybm, state.batchNo());
            if (ready.isEmpty()) {
                if (unready > 0) {
                    l.text("《" + displayName + "》有 " + unready + " 份资料仍在解析中，请稍后刷新资料面板，解析完成后再生成报告。");
                } else {
                    l.text("《" + displayName + "》还没有已解析的资料。请先在报告工作台的「资料」面板上传资料，解析完成后我再根据资料生成报告。");
                }
                out.put(MaterialReportAgentState.BLOCKED, true);
                out.put(MaterialReportAgentState.ERROR, "无已解析资料");
                return out;
            }
            if (unready > 0) {
                l.text("另有 " + unready + " 份资料尚未解析完成，本次只使用已解析的 " + ready.size() + " 份资料。");
            }
            l.text("已加载 " + ready.size() + " 份已解析资料，开始资料分析与证据抽取…");
            // 仅生成资料分析/提纲计划时不改动章节状态
            if (!state.planOnly()) {
                List<Integer> targets = state.targetChapters().isEmpty() ? List.of(1, 2, 3, 4, 5, 6) : state.targetChapters();
                if (!materialOnly && metricService != null && lybm != null && !lybm.isBlank()) {
                    try {
                        metricService.lockDataMetrics(state.batchNo(), lybm);
                    } catch (Exception e) {
                        log.debug("资料 Agent 锁定指标失败：{}", e.getMessage());
                    }
                }
                for (int ch : targets) {
                    store.markGeneratingFor(reportId, state.batchNo(), lybm, state.lymc(), ch,
                            MaterialChapterWriter.AGENT_VERSION);
                    l.progress(ch, ShReportConstants.STATUS_GENERATING, "开始生成", state.batchNo());
                }
                l.refresh(state.batchNo());
                updateTaskStatus(reportId, "generating");
            }
            return out;
        });
    }

    public Map<String, Object> analyze(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_ANALYZE, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            int count = evidenceService.analyzeAllFor(state.reportId(), state.lybm(), state.batchNo(),
                    state.modelId(), state.thoughtLevel(), l::text, l::isCancelled);
            out.put(MaterialReportAgentState.EVIDENCE_COUNT, count);
            if (!state.reportId().isBlank() && metaInferenceService != null) {
                try {
                    metaInferenceService.inferAndApply(state.reportId(), false);
                } catch (Exception ignore) {
                }
            }
            if (count == 0) {
                l.text(state.materialOnly()
                        ? "未从资料中抽取到结构化证据，缺失数据统一写「暂无调查数据」，严禁编造。"
                        : "未从资料中抽取到结构化证据，将主要依据实测数据包写作，缺失数据统一写「暂无调查数据」。");
            } else {
                l.text("资料证据抽取完成，共获得 " + count + " 条结构化证据。");
            }
            return out;
        });
    }

    public Map<String, Object> coverage(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_COVERAGE, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            JSONObject coverage = coverageService.buildCoverageFor(state.reportId(), state.lybm(),
                    state.lymc(), state.batchNo(), state.reportMode());
            out.put(MaterialReportAgentState.COVERAGE_JSON, coverage.toJSONString());
            l.coverage(coverage);
            String summary = coverage.getString("summary");
            if (summary != null && !summary.isBlank()) {
                l.text(summary);
            }
            return out;
        });
    }

    public Map<String, Object> plan(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_PLAN, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            JSONArray outline = null;
            String provided = state.outline();
            if (provided != null && !provided.isBlank()) {
                try {
                    outline = JSON.parseArray(provided);
                } catch (Exception ignore) {
                }
            }
            JSONObject coverage = null;
            if (state.coverageJson() != null && !state.coverageJson().isBlank()) {
                try {
                    coverage = JSON.parseObject(state.coverageJson());
                } catch (Exception ignore) {
                }
            }
            if (outline == null || outline.isEmpty()) {
                outline = coverageService.buildMaterialOutline(state.lymc(), state.requirement(), coverage);
            }
            out.put(MaterialReportAgentState.OUTLINE, outline.toJSONString());
            // 仅生成计划时输出大纲卡片供确认；正式生成只在对话里文字提示
            if (state.planOnly()) {
                l.outline(outline);
                l.text("已基于资料覆盖度整理好《" + state.lymc() + "》的报告提纲，请确认后继续生成报告。");
            } else {
                l.text("已基于资料覆盖度生成写作提纲，开始按章节撰写正文…");
            }
            return out;
        });
    }

    public Map<String, Object> draft(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_DRAFT, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            List<Integer> targets = state.targetChapters();
            if (targets.isEmpty()) {
                targets = List.of(1, 2, 3, 4, 5, 6);
            }
            Map<Integer, String> chapters = new LinkedHashMap<>(state.chapters());
            Map<String, String> citations = new LinkedHashMap<>(state.citations());
            List<Integer> parallel = new ArrayList<>();
            for (int ch : targets) {
                if (ch >= 1 && ch <= 6) {
                    parallel.add(ch);
                }
            }
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            Map<Integer, MaterialChapterWriter.Result> results = new java.util.concurrent.ConcurrentHashMap<>();
            for (int ch : parallel) {
                final int chapterNo = ch;
                futures.add(CompletableFuture.runAsync(() -> {
                    MaterialChapterWriter.Result r = writeOne(state, chapterNo, state.requirement(), l);
                    results.put(chapterNo, r);
                }, chapterPool));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
            for (int ch : parallel) {
                MaterialChapterWriter.Result r = results.get(ch);
                if (r == null) {
                    continue;
                }
                chapters.put(ch, r.content);
                citations.put(String.valueOf(ch), r.citations.toJSONString());
            }
            if (targets.contains(7)) {
                Map<Integer, String> all = new LinkedHashMap<>(chapters);
                if (all.size() < 6) {
                    all.putAll(store.loadChapterContentsFor(state.reportId(), state.batchNo(), state.lybm()));
                }
                MaterialReportAgentState withChapters = new MaterialReportAgentState(
                        merge(state.data(), Map.of(MaterialReportAgentState.CHAPTERS,
                                MaterialReportAgentState.chaptersPayload(all))));
                MaterialChapterWriter.Result r = writeOne(withChapters, 7, state.requirement(), l);
                chapters.put(7, r.content);
                citations.put("7", r.citations.toJSONString());
            }
            out.put(MaterialReportAgentState.CHAPTERS, MaterialReportAgentState.chaptersPayload(chapters));
            out.put(MaterialReportAgentState.CITATIONS, citations);
            return out;
        });
    }

    private MaterialChapterWriter.Result writeOne(MaterialReportAgentState state, int chapterNo,
                                                 String requirement, MaterialReportAgentListener l) {
        String batchNo = state.batchNo();
        l.progress(chapterNo, ShReportConstants.STATUS_GENERATING, "开始生成", batchNo);
        l.text("正在撰写《" + ShReportConstants.chapterName(chapterNo) + "》…");
        String prevDraft = null;
        if (state.retryCount() > 0) {
            String prev = state.chapters().get(chapterNo);
            if (prev != null && !prev.isBlank() && !ShReportTextChecker.isPlaceholder(prev)) {
                prevDraft = prev;
            }
        }
        MaterialChapterWriter.Result result = writer.write(state, chapterNo, requirement, prevDraft, l::usage);
        boolean failed = ShReportTextChecker.isPlaceholder(result.content);
        String status = failed ? ShReportConstants.STATUS_FAILED : ShReportConstants.STATUS_PENDING;
        String failReason = failed ? placeholderReason(result.content) : null;
        store.saveChapterFor(state.reportId(), batchNo, state.lybm(), state.lymc(), chapterNo, result.content, status,
                null, failReason, MaterialChapterWriter.AGENT_VERSION, result.materialVer,
                result.citations.toJSONString(), Boolean.TRUE);
        l.progress(chapterNo, status, failed ? "生成失败" : "正文已生成，核验中", batchNo);
        l.refresh(batchNo);
        return result;
    }

    public Map<String, Object> verify(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_VERIFY, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            List<Integer> targets = state.targetChapters().isEmpty() ? List.of(1, 2, 3, 4, 5, 6) : state.targetChapters();
            Map<Integer, String> chapters = state.chapters();
            Map<Integer, List<ShReportQcIssue>> all = new LinkedHashMap<>(state.qcIssues());
            boolean hasHistory = evidenceService.hasHistoryMaterialsFor(state.reportId(), state.lybm(), state.batchNo());
            Set<String> knownFiles = new LinkedHashSet<>();
            for (Map<String, Object> m : evidenceService.readyMaterialsFor(state.reportId(), state.lybm(), state.batchNo())) {
                String fn = m.get("file_name") == null ? "" : String.valueOf(m.get("file_name"));
                if (!fn.isBlank()) {
                    knownFiles.add(fn);
                }
            }
            for (int ch : targets) {
                String content = chapters.getOrDefault(ch, "");
                List<ShReportQcIssue> issues = new ArrayList<>(qualityChecker.check(content, ch, state.lymc(), hasHistory));
                MaterialEvidenceService.EvidenceBundle bundle =
                        evidenceService.bundleForChapterFor(state.reportId(), state.lybm(), state.batchNo(), ch);
                String packet = "";
                if (dataPacketService != null && !state.materialOnly()
                        && state.lybm() != null && !state.lybm().isBlank()) {
                    try {
                        packet = dataPacketService.buildPacket(ch, state.lybm(), state.lymc(), hasHistory);
                    } catch (Exception ignore) {
                    }
                }
                issues.addAll(verifier.verify(content, ch, bundle.block, packet, knownFiles));
                all.put(ch, issues);
                if (issues.stream().anyMatch(ShReportQcIssue::isBlock)) {
                    l.text("《" + ShReportConstants.chapterName(ch) + "》核验未过（" + toNote(issues) + "）");
                }
            }
            out.put(MaterialReportAgentState.QC_ISSUES, MaterialReportAgentState.qcIssuesPayload(all));
            return out;
        });
    }

    public Map<String, Object> writeCh7(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_WRITE_CH7, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            out.put(MaterialReportAgentState.CH7_WRITTEN, true);
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            Map<Integer, String> chapters = new LinkedHashMap<>(state.chapters());
            if (chapters.size() < 6) {
                chapters.putAll(store.loadChapterContentsFor(state.reportId(), state.batchNo(), state.lybm()));
            }
            for (int i = 1; i <= 6; i++) {
                String c = chapters.get(i);
                if (c == null || c.isBlank() || ShReportTextChecker.isPlaceholder(c)) {
                    l.text("《" + ShReportConstants.chapterName(i) + "》缺失或失败，第七章汇总将不含该章内容。");
                }
            }
            MaterialReportAgentState withChapters = new MaterialReportAgentState(
                    merge(state.data(), Map.of(MaterialReportAgentState.CHAPTERS,
                            MaterialReportAgentState.chaptersPayload(chapters))));
            store.markGeneratingFor(state.reportId(), state.batchNo(), state.lybm(), state.lymc(), 7,
                    MaterialChapterWriter.AGENT_VERSION);
            MaterialChapterWriter.Result result = writeOne(withChapters, 7, state.requirement(), l);
            chapters.put(7, result.content);
            Map<String, String> citations = new LinkedHashMap<>(state.citations());
            citations.put("7", result.citations.toJSONString());
            out.put(MaterialReportAgentState.CHAPTERS, MaterialReportAgentState.chaptersPayload(chapters));
            out.put(MaterialReportAgentState.CITATIONS, citations);
            return out;
        });
    }

    public Map<String, Object> consistency(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_CONSISTENCY, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            if (l.isCancelled() || state.cancelled()) {
                out.put(MaterialReportAgentState.CANCELLED, true);
                return out;
            }
            List<ShReportQcIssue> issues = new ArrayList<>();
            if (!state.singleChapterRewrite()) {
                Map<Integer, String> chapters = new LinkedHashMap<>(state.chapters());
                if (chapters.size() < 2) {
                    chapters.putAll(store.loadChapterContentsFor(state.reportId(), state.batchNo(), state.lybm()));
                }
                Map<String, String> metrics = (metricService == null || state.materialOnly()
                        || state.lybm() == null || state.lybm().isBlank())
                        ? Map.of() : metricService.metricMap(state.batchNo(), state.lybm());
                issues = ShReportConsistencyChecker.check(chapters, metrics);
            }
            out.put(MaterialReportAgentState.CONSISTENCY_ISSUES, issues);
            if (!issues.isEmpty()) {
                l.text("跨章一致性校验发现 " + issues.size() + " 处疑似矛盾："
                        + issues.get(0).getMessage() + (issues.size() > 1 ? " 等。" : ""));
            }
            return out;
        });
    }

    public Map<String, Object> repair(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_REPAIR, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            out.put(MaterialReportAgentState.RETRY_COUNT, state.retryCount() + 1);
            List<Integer> failed = state.failedChapters();
            if (failed.isEmpty()) {
                failed = state.consistencyConflictChapters();
            }
            if (failed.isEmpty()) {
                failed = state.targetChapters();
            }
            String note = collectNotes(state, failed);
            boolean placeholderRetry = failed.stream().allMatch(ch ->
                    ShReportTextChecker.isPlaceholder(state.chapters().get(ch)));
            String req = state.baseRequirement();
            if (!note.isBlank() && !placeholderRetry) {
                req = (req.isBlank() ? "" : req + "\n")
                        + "上一版存在以下问题，请重新完整撰写并逐项改正：" + note;
            }
            out.put(MaterialReportAgentState.REQUIREMENT, req);
            out.put(MaterialReportAgentState.TARGET_CHAPTERS, failed);
            if (failed.stream().anyMatch(n -> n < 7)) {
                out.put(MaterialReportAgentState.CH7_WRITTEN, false);
            }
            l.text("核验/跨章未过，第 " + failed + " 章定向修订（第 " + (state.retryCount() + 1) + " 次）…");
            return out;
        });
    }

    public Map<String, Object> persist(MaterialReportAgentState state, RunnableConfig config) {
        return traced(MaterialReportAgentTopology.NODE_PERSIST, state, config, () -> {
            MaterialReportAgentListener l = listener(config);
            Map<String, Object> out = new HashMap<>();
            boolean cancelled = l.isCancelled() || state.cancelled();
            if (cancelled) {
                store.cancelGeneratingFor(state.reportId(), state.batchNo(), state.lybm(), "用户取消");
                updateTaskStatus(state.reportId(), "ready");
                out.put(MaterialReportAgentState.CANCELLED, true);
                out.put(MaterialReportAgentState.SUCCESS, false);
                l.text("已停止生成。已生成的章节会保留。");
                l.refresh(state.batchNo());
                return out;
            }
            Map<Integer, String> chapters = state.chapters();
            Map<Integer, List<ShReportQcIssue>> qc = state.qcIssues();
            Map<String, String> citations = state.citations();
            String materialVer = evidenceService.materialVersionFor(state.reportId(), state.lybm(), state.batchNo());
            boolean success = chapters.values().stream().noneMatch(ShReportTextChecker::isPlaceholder);
            if (state.fullReport() && !chapters.containsKey(7)) {
                success = false;
            }
            for (Map.Entry<Integer, String> e : chapters.entrySet()) {
                int ch = e.getKey();
                String content = e.getValue();
                List<ShReportQcIssue> issues = qc.getOrDefault(ch, List.of());
                boolean failed = ShReportTextChecker.isPlaceholder(content);
                String status = failed ? ShReportConstants.STATUS_FAILED : ShReportConstants.STATUS_PENDING;
                String note = toNote(issues);
                String failReason = failed ? (placeholderReason(content) == null ? "生成失败" : placeholderReason(content)) : null;
                store.saveChapterFor(state.reportId(), state.batchNo(), state.lybm(), state.lymc(), ch, content, status, null,
                        failReason, MaterialChapterWriter.AGENT_VERSION, materialVer,
                        citations.get(String.valueOf(ch)), Boolean.TRUE);
                store.persistIssuesFor(state.reportId(), state.batchNo(), state.lybm(), ch, issues);
                if (ch == 1 && !failed && metricService != null && !state.materialOnly()
                        && state.lybm() != null && !state.lybm().isBlank()) {
                    try {
                        metricService.lockFromChapterOne(state.batchNo(), state.lybm(), content);
                    } catch (Exception ignore) {
                    }
                }
                l.progress(ch, status, failed ? "生成失败" : (note == null ? "已完成" : note), state.batchNo());
                l.text("《" + ShReportConstants.chapterName(ch) + "》"
                        + (failed ? "生成失败。" : "已生成完毕" + (note == null ? "。" : "（" + note + "）。")));
            }
            List<ShReportQcIssue> cons = state.consistencyIssues();
            if (!cons.isEmpty()) {
                store.replaceConsistencyIssuesFor(state.reportId(), state.batchNo(), state.lybm(), cons);
            }
            updateTaskStatus(state.reportId(), success ? "reviewing" : "ready");
            l.refresh(state.batchNo());
            l.text(success ? "资料报告生成完成，已保存为待审核章节，请在工作台审核。"
                    : "资料报告生成结束，部分章节失败或无内容，请在章节面板检查后重新生成。");
            out.put(MaterialReportAgentState.SUCCESS, success);
            out.put(MaterialReportAgentState.CANCELLED, false);
            return out;
        });
    }

    // ==================================================== 内部工具

    private void updateTaskStatus(String reportId, String status) {
        if (reportTaskService == null || reportId == null || reportId.isBlank()) {
            return;
        }
        try {
            reportTaskService.updateStatus(reportId, status);
        } catch (Exception e) {
            log.debug("更新资料任务状态失败 task={} status={}: {}", reportId, status, e.getMessage());
        }
    }

    private Map<String, Object> traced(String node, MaterialReportAgentState state, RunnableConfig config,
                                       Supplier<Map<String, Object>> body) {
        emitGraph(node, "enter", state, config);
        Map<String, Object> out = body.get();
        MaterialReportAgentState next = new MaterialReportAgentState(
                merge(state.data(), out == null ? Map.of() : out));
        emitGraph(node, "leave", next, config);
        return out;
    }

    private void emitGraph(String node, String phase, MaterialReportAgentState state, RunnableConfig config) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("batchNo", state.batchNo());
        snap.put("runId", state.runId());
        snap.put("reportId", state.reportId());
        snap.put("reportName", state.reportName());
        snap.put("reportMode", state.reportMode());
        snap.put("retryCount", state.retryCount());
        snap.put("maxRetry", state.maxRetry());
        snap.put("targetChapters", state.targetChapters());
        snap.put("fullReport", state.fullReport());
        snap.put("cancelled", state.cancelled());
        snap.put("success", state.success());
        snap.put("planOnly", state.planOnly());
        snap.put("evidenceCount", state.evidenceCount());
        snap.put("hasBlocking", state.hasBlocking());
        snap.put("routeAfterPrepare", state.routeAfterPrepare());
        snap.put("routeAfterPlan", state.routeAfterPlan());
        snap.put("routeAfterVerify", state.routeAfterVerify());
        snap.put("routeAfterConsistency", state.routeAfterConsistency());
        listener(config).graph(node, phase, snap);
        if (traceStore != null && state.batchNo() != null && !state.batchNo().isBlank()) {
            traceStore.accept(node, phase, snap);
        }
    }

    private String collectNotes(MaterialReportAgentState state, List<Integer> chapters) {
        List<String> notes = new ArrayList<>();
        Map<Integer, List<ShReportQcIssue>> qc = state.qcIssues();
        for (int ch : chapters) {
            String n = toNote(qc.get(ch));
            if (n != null && !n.isBlank()) {
                notes.add("《" + ShReportConstants.chapterName(ch) + "》" + n);
            }
        }
        for (ShReportQcIssue issue : state.consistencyIssues()) {
            if (issue != null && issue.getMessage() != null) {
                notes.add(issue.getMessage());
            }
        }
        return String.join("；", notes);
    }

    private static String toNote(List<ShReportQcIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return null;
        }
        List<String> msgs = new ArrayList<>();
        for (ShReportQcIssue q : issues) {
            if (q != null && q.getMessage() != null && !msgs.contains(q.getMessage())) {
                msgs.add(q.getMessage());
            }
        }
        return msgs.isEmpty() ? null : String.join("；", msgs);
    }

    private static String placeholderReason(String content) {
        if (content == null) {
            return null;
        }
        String t = content.trim();
        String marker = "【系统默认内容】";
        if (t.startsWith(marker)) {
            String r = t.substring(marker.length()).trim();
            return r.isEmpty() ? "生成失败" : r;
        }
        return null;
    }

    static MaterialReportAgentListener listener(RunnableConfig config) {
        if (config == null) {
            return new MaterialReportAgentListener() {
            };
        }
        return config.metadata(META_LISTENER)
                .filter(MaterialReportAgentListener.class::isInstance)
                .map(MaterialReportAgentListener.class::cast)
                .orElseGet(() -> new MaterialReportAgentListener() {
                });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> patch) {
        Map<String, Object> m = new HashMap<>(base);
        m.putAll(patch);
        return m;
    }
}