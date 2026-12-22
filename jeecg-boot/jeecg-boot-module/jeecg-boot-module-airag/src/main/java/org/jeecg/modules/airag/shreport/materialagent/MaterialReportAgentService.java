package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.component.ShReportBatchLock;
import org.jeecg.modules.airag.shreport.component.ShReportConcurrencyLimiter;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.component.ShReportUsageTracker;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 资料报告 Agent 任务服务：独立于 ShReportGenerateService / LiteFlow 流程。
 * 负责任务/批次锁、并发闸门、后台执行、心跳、取消联动、事件适配（ReportEventSink）与会话上下文更新。
 * <p>
 * 资料独立模式（reportId）：不再要求绑定流域；旧流域模式（无 reportId 但有 lybm）保持兼容。
 */
@Slf4j
@Service
public class MaterialReportAgentService {

    @Value("${shreport.material-agent.enabled:true}")
    private boolean enabled = true;

    @Autowired
    private MaterialReportAgentRunner runner;

    @Autowired
    private MaterialEvidenceService evidenceService;

    @Autowired
    private MaterialCoverageService coverageService;

    @Autowired
    private MaterialChapterStore chapterStore;

    @Autowired
    private ShReportSessionStore sessionStore;

    @Autowired
    private ShReportBatchLock batchLock;

    @Autowired
    private ShReportConcurrencyLimiter concurrencyLimiter;

    @Autowired
    private ShReportUsageTracker usageTracker;

    @Autowired(required = false)
    private ReportTaskService reportTaskService;

    @Autowired(required = false)
    private ReportMetaInferenceService metaInferenceService;

    /** 请求级运行句柄：requestId -> 运行信息（取消/查询用） */
    private final ConcurrentHashMap<String, RunInfo> runs = new ConcurrentHashMap<>();

    private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "sh-material-report-agent");
        t.setDaemon(true);
        return t;
    });

    public record RunInfo(String runId, String conversationId, String batchNo, String lybm, String reportId) {
        public RunInfo(String runId, String conversationId, String batchNo, String lybm) {
            this(runId, conversationId, batchNo, lybm, null);
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 当前流域已解析资料数（旧流域模式兼容） */
    public int readyMaterialCount(String lybm) {
        try {
            return evidenceService.readyMaterials(lybm, null).size();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 当前资料报告任务已解析资料数 */
    public int readyMaterialCountByReport(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return 0;
        }
        try {
            return evidenceService.readyMaterialsByReport(reportId, null).size();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 当前流域仍在解析/等待解析的资料数（旧流域模式兼容） */
    public int unreadyMaterialCount(String lybm) {
        try {
            return evidenceService.countUnready(lybm, null);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 当前资料报告任务仍在解析/等待解析的资料数 */
    public int unreadyMaterialCountByReport(String reportId) {
        if (reportId == null || reportId.isBlank()) {
            return 0;
        }
        try {
            return evidenceService.countUnreadyByReport(reportId, null);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 启动物料报告 Agent（异步）。返回 runId；未启动返回 null（已向 sink 输出提示并触发 onFinished）。
     */
    public String start(String conversationId, String requestId, JSONObject ctx, String requirement,
                        String outline, boolean planOnly, ReportEventSink sink, Runnable onFinished) {
        ReportEventSink out = sink == null ? new ReportEventSink() {
            @Override
            public void text(String text) {
            }
        } : sink;
        Runnable finish = onFinished == null ? () -> {
        } : onFinished;
        if (!enabled) {
            out.text("资料报告 Agent 当前未启用，请先在配置中开启 shreport.material-agent.enabled。");
            out.done("ok");
            finish.run();
            return null;
        }
        JSONObject context = ctx == null ? new JSONObject() : ctx;
        String reportId = trimToNull(context.getString("reportId"));
        String lybm = trimToNull(context.getString("lybm"));
        String lymc = trimToNull(context.getString("lymc"));
        ReportTask task = null;
        if (reportId != null && reportTaskService != null) {
            task = reportTaskService.get(reportId);
            if (task == null) {
                out.text("资料报告任务不存在或已删除，请重新上传资料创建任务。");
                out.done("ok");
                finish.run();
                return null;
            }
        }
        // 未指定任务且会话未绑定旧流域 -> 自动确保资料报告任务（不要求流域）
        if (task == null && reportId == null && lybm == null && reportTaskService != null
                && conversationId != null && !conversationId.isBlank()) {
            String userId = resolveUser(conversationId);
            task = reportTaskService.ensureForConversation(conversationId, userId, null);
            if (task != null) {
                reportId = task.getReportId();
                context.put("reportId", reportId);
            }
        }
        if (task == null && reportId == null && lybm == null) {
            out.text("还没有资料报告任务，请先上传资料或告诉我要生成哪个流域的报告。");
            out.done("ok");
            finish.run();
            return null;
        }
        if (task != null && metaInferenceService != null && isBlank(task.getReportName())) {
            try {
                ReportTask inferred = metaInferenceService.inferAndApply(reportId, false);
                if (inferred != null) {
                    task = inferred;
                }
            } catch (Exception ignore) {
            }
        }
        String mode = task != null ? (task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL) : "hybrid";
        String reportName = task != null ? ReportTaskService.displayName(task)
                : (lymc == null || lymc.isBlank() ? lybm : lymc);
        String linkedLybm = task != null && task.isHybrid() ? task.getLybm() : (task == null ? lybm : null);
        String linkedLymc = task != null && task.isHybrid() ? task.getLymc() : (task == null ? lymc : null);
        String batchNo;
        if (task != null && reportTaskService != null) {
            batchNo = reportTaskService.resolveBatchNo(reportId, null);
            context.put("batchNo", batchNo);
            context.put("reportId", reportId);
            context.put("reportName", reportName);
            context.put("reportMode", mode);
            context.put("activeBatchNo", batchNo);
            if (task.isHybrid()) {
                context.put("lybm", task.getLybm());
                context.put("lymc", task.getLymc());
            } else {
                context.remove("lybm");
                context.remove("lymc");
                context.remove("wsmc");
            }
            try {
                sessionStore.save(conversationId, context);
            } catch (Exception ignore) {
            }
        } else {
            batchNo = trimToNull(context.getString("batchNo"));
            if (batchNo == null) {
                batchNo = "BM" + System.currentTimeMillis();
                context.put("batchNo", batchNo);
                try {
                    sessionStore.save(conversationId, context);
                } catch (Exception ignore) {
                }
            }
        }
        boolean byReport = reportId != null;
        int ready = byReport ? readyMaterialCountByReport(reportId)
                : materialCountReady(lybm, batchNo);
        if (ready == 0) {
            int unready = byReport ? evidenceService.countUnreadyByReport(reportId, null)
                    : evidenceService.countUnready(lybm, batchNo);
            String target = task != null ? "报告《" + reportName + "》" : "当前流域";
            if (unready > 0) {
                out.text(target + "有 " + unready + " 份资料仍在解析中，请稍后刷新资料面板，解析完成后再生成报告。");
            } else {
                out.text(target + "还没有已解析的资料。请先在报告工作台的「资料」面板上传资料，解析完成后我再根据资料生成报告。");
            }
            out.done("ok");
            finish.run();
            return null;
        }
        String lockKey = byReport ? reportId : lybm;
        String lockToken = batchLock.tryLock(batchNo, lockKey);
        if (lockToken == null) {
            out.text(task != null ? "该报告任务已有生成任务正在进行，请等待完成或查看章节面板状态。"
                    : "该批次该流域已有生成任务正在进行，请等待完成或查看章节面板状态。");
            out.refresh(batchNo);
            out.done("ok");
            finish.run();
            return null;
        }
        if (!concurrencyLimiter.tryStartTask()) {
            batchLock.unlock(batchNo, lockKey, lockToken);
            out.text(concurrencyLimiter.busyMessage());
            out.refresh(batchNo);
            out.done("ok");
            finish.run();
            return null;
        }
        String runId = "MR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String modelId = context.getString("modelId");
        String thought = context.getString("thought");
        final String fBatchNo = batchNo;
        final String fRunId = runId;
        final String fLybm = linkedLybm == null ? "" : linkedLybm;
        final String fLymc = reportName;
        final String fReportId = reportId;
        final String fReportName = reportName;
        final String fMode = mode;
        final String fLockKey = lockKey;
        final String fLinkedLybm = linkedLybm;
        final String fLinkedLymc = linkedLymc;
        if (requestId != null && !requestId.isBlank()) {
            runs.put(requestId, new RunInfo(runId, conversationId, batchNo, fLybm, reportId));
        }
        AtomicBoolean heartbeatStop = new AtomicBoolean(false);
        startHeartbeat(out, heartbeatStop);
        AtomicReference<JSONArray> planRef = new AtomicReference<>();
        MaterialReportAgentListener listener = buildListener(conversationId, out, fBatchNo, fRunId,
                fReportId, fReportName, fMode, planRef);
        try {
            executor.submit(() -> {
                boolean ok = false;
                boolean cancelled = false;
                try {
                    ok = runner.runForTask(fRunId, fBatchNo, fReportId, fReportName, fMode,
                            fLinkedLybm, fLinkedLymc, requirement, outline, modelId, thought,
                            defaultTargets(), true, planOnly, listener);
                    cancelled = sessionStore.isCancelled(conversationId);
                } catch (Exception e) {
                    log.error("资料报告 Agent 任务执行异常 conv={} run={}", conversationId, fRunId, e);
                    out.error("资料报告生成失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                } finally {
                    heartbeatStop.set(true);
                    if (requestId != null && !requestId.isBlank()) {
                        runs.remove(requestId);
                    }
                    batchLock.unlock(fBatchNo, fLockKey, lockToken);
                    concurrencyLimiter.finishTask();
                    updateSessionContext(conversationId, fBatchNo, fRunId, planOnly, ok, cancelled,
                            planRef.get(), fReportId, fReportName, fMode);
                    out.done("ok");
                    finish.run();
                }
            });
            return runId;
        } catch (RuntimeException e) {
            heartbeatStop.set(true);
            batchLock.unlock(batchNo, fLockKey, lockToken);
            concurrencyLimiter.finishTask();
            if (requestId != null) {
                runs.remove(requestId);
            }
            log.error("资料报告 Agent 提交失败 conv={}", conversationId, e);
            out.error("资料报告任务提交失败：" + e.getMessage());
            out.done("ok");
            finish.run();
            return null;
        }
    }

    /**
     * 单章重新生成（工作台章节面板调用）：按 reportId 定位资料任务，只重写指定章节。
     */
    public String rewriteChapter(String conversationId, String reportId, String batchNo, int chapterNo,
                                 String requirement, String modelId, String thought,
                                 ReportEventSink sink, Runnable onFinished) {
        ReportEventSink out = sink == null ? new ReportEventSink() {
            @Override
            public void text(String text) {
            }
        } : sink;
        Runnable finish = onFinished == null ? () -> {
        } : onFinished;
        if (!enabled) {
            out.text("资料报告 Agent 当前未启用。");
            out.done("ok");
            finish.run();
            return null;
        }
        if (chapterNo < 1 || chapterNo > 7) {
            out.text("章节号必须在 1-7 之间。");
            out.done("ok");
            finish.run();
            return null;
        }
        String rid = trimToNull(reportId);
        if (rid == null && conversationId != null && !conversationId.isBlank()) {
            try {
                JSONObject ctx = sessionStore.get(conversationId);
                if (ctx != null) {
                    rid = trimToNull(ctx.getString("reportId"));
                }
            } catch (Exception ignore) {
            }
        }
        ReportTask task = rid != null && reportTaskService != null ? reportTaskService.get(rid) : null;
        if (task == null && reportTaskService != null && conversationId != null && !conversationId.isBlank()) {
            String userId = resolveUser(conversationId);
            task = reportTaskService.ensureForConversation(conversationId, userId, null);
            if (task != null) {
                rid = task.getReportId();
            }
        }
        if (task == null) {
            out.text("未找到对应的资料报告任务，无法重新生成。");
            out.done("ok");
            finish.run();
            return null;
        }
        String reportIdValue = rid;
        String mode = task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL;
        String reportName = ReportTaskService.displayName(task);
        String batchNoValue = reportTaskService.resolveBatchNo(reportIdValue, batchNo);
        String linkedLybm = task.isHybrid() ? task.getLybm() : null;
        String linkedLymc = task.isHybrid() ? task.getLymc() : null;
        int ready = readyMaterialCountByReport(reportIdValue);
        if (ready == 0) {
            int unready = evidenceService.countUnreadyByReport(reportIdValue, null);
            out.text(unready > 0
                    ? "报告《" + reportName + "》有 " + unready + " 份资料仍在解析中，请稍候再重新生成。"
                    : "报告《" + reportName + "》还没有已解析资料，请先上传资料。");
            out.done("ok");
            finish.run();
            return null;
        }
        String lockKey = reportIdValue;
        String lockToken = batchLock.tryLock(batchNoValue, lockKey);
        if (lockToken == null) {
            out.text("该报告任务已有生成任务正在进行，请等待完成后再重新生成。");
            out.done("ok");
            finish.run();
            return null;
        }
        if (!concurrencyLimiter.tryStartTask()) {
            batchLock.unlock(batchNoValue, lockKey, lockToken);
            out.text(concurrencyLimiter.busyMessage());
            out.done("ok");
            finish.run();
            return null;
        }
        String runId = "MR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        final String fBatchNo = batchNoValue;
        final String fRunId = runId;
        final String fReportId = reportIdValue;
        final String fReportName = reportName;
        final String fMode = mode;
        final String fLinkedLybm = linkedLybm;
        final String fLinkedLymc = linkedLymc;
        AtomicBoolean heartbeatStop = new AtomicBoolean(false);
        startHeartbeat(out, heartbeatStop);
        AtomicReference<JSONArray> planRef = new AtomicReference<>();
        MaterialReportAgentListener listener = buildListener(conversationId, out, fBatchNo, fRunId,
                fReportId, fReportName, fMode, planRef);
        try {
            executor.submit(() -> {
                boolean ok = false;
                boolean cancelled = false;
                try {
                    ok = runner.runForTask(fRunId, fBatchNo, fReportId, fReportName, fMode,
                            fLinkedLybm, fLinkedLymc, requirement, null, modelId, thought,
                            List.of(chapterNo), false, false, listener);
                    cancelled = sessionStore != null && conversationId != null
                            && sessionStore.isCancelled(conversationId);
                } catch (Exception e) {
                    log.error("资料报告单章重写失败 task={} chapter={} run={}", fReportId, chapterNo, fRunId, e);
                    out.error("重新生成失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                } finally {
                    heartbeatStop.set(true);
                    batchLock.unlock(fBatchNo, lockKey, lockToken);
                    concurrencyLimiter.finishTask();
                    if (conversationId != null && !conversationId.isBlank()) {
                        updateSessionContext(conversationId, fBatchNo, fRunId, false, ok, cancelled,
                                null, fReportId, fReportName, fMode);
                    }
                    out.done("ok");
                    finish.run();
                }
            });
            return runId;
        } catch (RuntimeException e) {
            heartbeatStop.set(true);
            batchLock.unlock(batchNoValue, lockKey, lockToken);
            concurrencyLimiter.finishTask();
            log.error("资料报告单章重写提交失败 task={} chapter={}", fReportId, chapterNo, e);
            out.error("重新生成提交失败：" + e.getMessage());
            out.done("ok");
            finish.run();
            return null;
        }
    }

    private MaterialReportAgentListener buildListener(String conversationId, ReportEventSink out,
                                                      String batchNo, String runId, String reportId,
                                                      String reportName, String mode,
                                                      AtomicReference<JSONArray> planRef) {
        return new MaterialReportAgentListener() {
            @Override
            public void text(String text) {
                out.text(text);
            }

            @Override
            public void progress(int chapterNo, String status, String message, String batch) {
                out.progress(chapterNo, status, message, batch == null ? batchNo : batch);
            }

            @Override
            public void refresh(String batch) {
                out.refresh(batch == null ? batchNo : batch);
            }

            @Override
            public void graph(String node, String phase, Map<String, Object> snapshot) {
                JSONObject p = new JSONObject();
                if (snapshot != null) {
                    p.putAll(snapshot);
                }
                p.put("node", node);
                p.put("phase", phase);
                p.put("batchNo", batchNo);
                p.put("runId", runId);
                p.put("runType", "material_agent");
                if (reportId != null) {
                    p.put("reportId", reportId);
                }
                if (reportName != null) {
                    p.put("reportName", reportName);
                }
                if (mode != null) {
                    p.put("reportMode", mode);
                }
                out.graph(p);
            }

            @Override
            public void outline(JSONArray outline) {
                planRef.set(outline);
                out.outline(outline);
            }

            @Override
            public void coverage(JSONObject coverage) {
                out.materialCoverage(coverage);
            }

            @Override
            public void usage(JSONObject usage) {
                if (usage == null || usage.isEmpty()) {
                    return;
                }
                try {
                    usageTracker.record(conversationId, usage);
                } catch (Exception e) {
                    log.debug("资料 Agent 记录用量失败：{}", e.getMessage());
                }
                if (out.wantsUsageEvents()) {
                    JSONObject snapshot = usageTracker.snapshot(conversationId);
                    if (snapshot != null) {
                        out.usage(snapshot);
                    }
                }
            }

            @Override
            public boolean isCancelled() {
                return conversationId != null && !conversationId.isBlank()
                        && sessionStore.isCancelled(conversationId);
            }
        };
    }

    private static List<Integer> defaultTargets() {
        return new ArrayList<>(List.of(1, 2, 3, 4, 5, 6));
    }

    private int materialCountReady(String lybm, String batchNo) {
        try {
            return evidenceService.readyMaterials(lybm, batchNo).size();
        } catch (Exception e) {
            return 0;
        }
    }

    private void updateSessionContext(String conversationId, String batchNo, String runId, boolean planOnly,
                                      boolean ok, boolean cancelled, JSONArray plan) {
        updateSessionContext(conversationId, batchNo, runId, planOnly, ok, cancelled, plan, null, null, null);
    }

    private void updateSessionContext(String conversationId, String batchNo, String runId, boolean planOnly,
                                      boolean ok, boolean cancelled, JSONArray plan, String reportId,
                                      String reportName, String mode) {
        if (conversationId == null || conversationId.isBlank()) {
            return;
        }
        try {
            JSONObject ctx = sessionStore.getOrCreate(conversationId, batchNo);
            if (ctx == null) {
                return;
            }
            if (ctx.getString("batchNo") == null || ctx.getString("batchNo").isBlank()) {
                ctx.put("batchNo", batchNo);
            }
            if (reportId != null) {
                ctx.put("reportId", reportId);
                ctx.put("reportName", reportName);
                ctx.put("reportMode", mode);
                ctx.put("activeBatchNo", batchNo);
            }
            JSONObject ma = new JSONObject(true);
            ma.put("runId", runId);
            ma.put("batchNo", batchNo);
            if (reportId != null) {
                ma.put("reportId", reportId);
                ma.put("reportName", reportName);
            }
            ma.put("planOnly", planOnly);
            ma.put("status", cancelled ? "cancelled" : (ok ? "done" : "finished"));
            ma.put("finishedAt", System.currentTimeMillis());
            ctx.put("materialAgent", ma);
            if (plan != null && !plan.isEmpty()) {
                ctx.put("pendingMaterialOutline", plan.toJSONString());
            }
            sessionStore.save(conversationId, ctx);
        } catch (Exception e) {
            log.debug("资料 Agent 更新会话上下文失败：{}", e.getMessage());
        }
    }

    /** 取消运行（由 /airag/chat/stop 联动调用）：写取消标记并标记生成中章节失败 */
    public void markCancelled(String conversationId, String batchNo, String lybm) {
        markCancelled(conversationId, batchNo, lybm, null);
    }

    public void markCancelled(String conversationId, String batchNo, String lybm, String reportId) {
        try {
            if (conversationId != null && !conversationId.isBlank()) {
                sessionStore.setCancelled(conversationId, true);
            }
            if (reportId != null && !reportId.isBlank()) {
                chapterStore.cancelGeneratingFor(reportId, batchNo, lybm, "用户取消");
            } else if (batchNo != null && lybm != null) {
                chapterStore.cancelGenerating(batchNo, lybm, "用户取消");
            }
        } catch (Exception e) {
            log.warn("资料 Agent 取消失败 conv={}: {}", conversationId, e.getMessage());
        }
    }

    /** 手动触发资料分析并返回覆盖度摘要（旧流域模式） */
    public JSONObject analyzeNow(String conversationId, String lybm, String lymc, String batchNo,
                                 String modelId, String thought) {
        String code = lybm;
        String name = lymc;
        JSONObject ctx = conversationId == null || conversationId.isBlank()
                ? null : sessionStore.getOrCreate(conversationId, batchNo);
        if ((code == null || code.isBlank()) && ctx != null) {
            code = ctx.getString("lybm");
            name = ctx.getString("lymc");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("请先绑定流域或上传资料创建资料报告任务");
        }
        evidenceService.analyzeAllFor(null, code, batchNo, modelId, thought, null, null);
        JSONObject snap = analysisSnapshotFor(conversationId, null, code, batchNo);
        if (name != null && !name.isBlank()) {
            snap.put("lymc", name);
        }
        return snap;
    }

    /** 手动触发资料报告任务分析并返回覆盖度摘要（资料独立模式） */
    public JSONObject analyzeNowForTask(String conversationId, String reportId, String batchNo,
                                        String modelId, String thought) {
        String rid = trimToNull(reportId);
        if (rid == null && conversationId != null && !conversationId.isBlank()) {
            try {
                JSONObject ctx = sessionStore.get(conversationId);
                if (ctx != null) {
                    rid = trimToNull(ctx.getString("reportId"));
                }
            } catch (Exception ignore) {
            }
        }
        if (rid == null) {
            if (reportTaskService != null && conversationId != null && !conversationId.isBlank()) {
                String userId = resolveUser(conversationId);
                ReportTask task = reportTaskService.ensureForConversation(conversationId, userId, null);
                if (task != null) {
                    rid = task.getReportId();
                }
            }
        }
        if (rid == null) {
            throw new IllegalArgumentException("请先上传资料创建资料报告任务");
        }
        ReportTask task = reportTaskService == null ? null : reportTaskService.get(rid);
        if (task == null) {
            throw new IllegalArgumentException("资料报告任务不存在：" + rid);
        }
        String batch = reportTaskService.resolveBatchNo(rid, batchNo);
        String lybm = task.isHybrid() ? task.getLybm() : null;
        evidenceService.analyzeAllFor(rid, lybm, batch, modelId, thought, null, null);
        if (metaInferenceService != null) {
            try {
                metaInferenceService.inferAndApply(rid, false);
            } catch (Exception ignore) {
            }
        }
        return analysisSnapshotFor(conversationId, rid, null, batch);
    }

    /** 资料解析/分析状态 + 当前覆盖度快照（不触发模型，旧流域模式） */
    public JSONObject analysisSnapshot(String conversationId, String lybm, String batchNo) {
        return analysisSnapshotFor(conversationId, null, lybm, batchNo);
    }

    /** 资料解析/分析状态 + 当前覆盖度快照（资料报告任务优先） */
    public JSONObject analysisSnapshotForTask(String conversationId, String reportId, String batchNo) {
        return analysisSnapshotFor(conversationId, reportId, null, batchNo);
    }

    public JSONObject analysisSnapshotFor(String conversationId, String reportId, String lybm, String batchNo) {
        JSONObject ctx = null;
        if (conversationId != null && !conversationId.isBlank()) {
            try {
                ctx = sessionStore.get(conversationId);
            } catch (Exception ignore) {
            }
        }
        String rid = trimToNull(reportId);
        String code = trimToNull(lybm);
        String name = null;
        String mode = null;
        String batch = batchNo;
        ReportTask task = null;
        if (rid == null && code == null && ctx != null) {
            rid = trimToNull(ctx.getString("reportId"));
            if (rid == null) {
                code = trimToNull(ctx.getString("lybm"));
            }
        }
        if (rid != null && reportTaskService != null) {
            task = reportTaskService.get(rid);
            if (task != null) {
                name = ReportTaskService.displayName(task);
                mode = task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL;
                code = task.isHybrid() ? task.getLybm() : null;
                if (batch == null || batch.isBlank()) {
                    batch = task.getActiveBatchNo();
                }
            }
        }
        if (ctx != null) {
            if ((rid == null) && (code == null || code.isBlank())) {
                code = ctx.getString("lybm");
            }
            if (name == null) {
                name = ctx.getString("lymc");
            }
            if (mode == null) {
                mode = ctx.getString("reportMode");
            }
            if (batch == null || batch.isBlank()) {
                batch = ctx.getString("batchNo");
            }
        }
        JSONObject out = new JSONObject(true);
        out.put("reportId", rid == null ? "" : rid);
        out.put("reportName", name == null ? "" : name);
        out.put("reportMode", mode == null ? (rid == null ? "" : ReportTask.MODE_MATERIAL) : mode);
        out.put("lybm", code == null ? "" : code);
        out.put("lymc", name == null ? "" : name);
        out.put("batchNo", batch == null ? "" : batch);
        List<JSONObject> materials = new ArrayList<>();
        if (rid != null || (code != null && !code.isBlank())) {
            try {
                for (Map<String, Object> m : evidenceService.allMaterialsStatusFor(rid, code, batch)) {
                    JSONObject item = new JSONObject(true);
                    item.put("id", m.get("id"));
                    item.put("reportId", m.get("report_id"));
                    item.put("fileName", m.get("file_name"));
                    item.put("fileType", m.get("file_type"));
                    item.put("category", m.get("category"));
                    item.put("chapterNos", m.get("chapter_nos"));
                    item.put("dataOverride", m.get("data_override"));
                    item.put("parseStatus", m.get("parse_status"));
                    item.put("analysisStatus", m.get("analysis_status"));
                    item.put("analyzedAt", m.get("analyzed_at"));
                    item.put("updateTime", m.get("update_time"));
                    materials.add(item);
                }
            } catch (Exception e) {
                log.debug("读取资料分析状态失败：{}", e.getMessage());
            }
            try {
                JSONObject cov = coverageService.buildCoverageFor(rid, code,
                        name == null ? (code == null ? "" : code) : name, batch,
                        mode == null ? ReportTask.MODE_MATERIAL : mode);
                out.put("coverage", cov);
            } catch (Exception e) {
                log.debug("构建资料覆盖度失败：{}", e.getMessage());
            }
        }
        out.put("materials", materials);
        if (ctx != null && ctx.getJSONObject("materialAgent") != null) {
            out.put("lastRun", ctx.getJSONObject("materialAgent"));
        }
        return out;
    }

    private String resolveUser(String conversationId) {
        try {
            return sessionStore.resolveUser(conversationId);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }

    private void startHeartbeat(ReportEventSink sink, AtomicBoolean stop) {
        Thread t = new Thread(() -> {
            while (!stop.get()) {
                try {
                    Thread.sleep(15000);
                } catch (InterruptedException e) {
                    return;
                }
                if (stop.get()) {
                    return;
                }
                try {
                    sink.ping();
                } catch (Exception e) {
                    return;
                }
            }
        }, "sh-material-agent-heartbeat");
        t.setDaemon(true);
        t.start();
    }
}