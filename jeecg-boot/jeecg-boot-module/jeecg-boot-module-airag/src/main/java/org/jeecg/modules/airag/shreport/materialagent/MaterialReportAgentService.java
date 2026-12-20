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
 * 负责批次锁、并发闸门、后台执行、心跳、取消联动、事件适配（ReportEventSink）与会话上下文更新。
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

    /** 请求级运行句柄：requestId -> 运行信息（取消/查询用） */
    private final ConcurrentHashMap<String, RunInfo> runs = new ConcurrentHashMap<>();

    private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "sh-material-report-agent");
        t.setDaemon(true);
        return t;
    });

    public record RunInfo(String runId, String conversationId, String batchNo, String lybm) {
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 当前流域已解析资料数（按流域维度，不限定批次，供路由预检与面板使用） */
    public int readyMaterialCount(String lybm) {
        try {
            return evidenceService.readyMaterials(lybm, null).size();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 当前流域仍在解析/等待解析的资料数 */
    public int unreadyMaterialCount(String lybm) {
        try {
            return evidenceService.countUnready(lybm, null);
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
        String lybm = context.getString("lybm");
        String lymc = context.getString("lymc");
        if (lybm == null || lybm.isBlank()) {
            out.text("还没有绑定流域，请先告诉我要生成哪个流域的报告。");
            out.done("ok");
            finish.run();
            return null;
        }
        String batchNo = context.getString("batchNo");
        if (batchNo == null || batchNo.isBlank()) {
            batchNo = "BM" + System.currentTimeMillis();
            context.put("batchNo", batchNo);
            try {
                sessionStore.save(conversationId, context);
            } catch (Exception ignore) {
            }
        }
        if (materialCountReady(lybm, batchNo) == 0) {
            int unready = evidenceService.countUnready(lybm, batchNo);
            if (unready > 0) {
                out.text("当前流域有 " + unready + " 份资料仍在解析中，请稍后刷新资料面板，解析完成后再生成报告。");
            } else {
                out.text("当前流域还没有已解析的资料。请先在报告工作台的「流域资料」面板上传资料，解析完成后我再根据资料生成报告。");
            }
            out.done("ok");
            finish.run();
            return null;
        }
        String lockToken = batchLock.tryLock(batchNo, lybm);
        if (lockToken == null) {
            out.text("该批次该流域已有生成任务正在进行，请等待完成或查看章节面板状态。");
            out.refresh(batchNo);
            out.done("ok");
            finish.run();
            return null;
        }
        if (!concurrencyLimiter.tryStartTask()) {
            batchLock.unlock(batchNo, lybm, lockToken);
            out.text(concurrencyLimiter.busyMessage());
            out.refresh(batchNo);
            out.done("ok");
            finish.run();
            return null;
        }
        String runId = "MR" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String modelId = context.getString("modelId");
        String thought = context.getString("thought");
        String lymcValue = lymc == null || lymc.isBlank() ? lybm : lymc;
        final String fBatchNo = batchNo;
        final String fRunId = runId;
        final String fLybm = lybm;
        final String fLymc = lymcValue;
        if (requestId != null && !requestId.isBlank()) {
            runs.put(requestId, new RunInfo(runId, conversationId, batchNo, lybm));
        }
        AtomicBoolean heartbeatStop = new AtomicBoolean(false);
        startHeartbeat(out, heartbeatStop);
        AtomicReference<JSONArray> planRef = new AtomicReference<>();
        MaterialReportAgentListener listener = new MaterialReportAgentListener() {
            @Override
            public void text(String text) {
                out.text(text);
            }

            @Override
            public void progress(int chapterNo, String status, String message, String batch) {
                out.progress(chapterNo, status, message, batch == null ? fBatchNo : batch);
            }

            @Override
            public void refresh(String batch) {
                out.refresh(batch == null ? fBatchNo : batch);
            }

            @Override
            public void graph(String node, String phase, Map<String, Object> snapshot) {
                JSONObject p = new JSONObject();
                if (snapshot != null) {
                    p.putAll(snapshot);
                }
                p.put("node", node);
                p.put("phase", phase);
                p.put("batchNo", fBatchNo);
                p.put("runId", fRunId);
                p.put("runType", "material_agent");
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
                return sessionStore.isCancelled(conversationId);
            }
        };
        try {
            executor.submit(() -> {
                boolean ok = false;
                boolean cancelled = false;
                try {
                    ok = runner.run(fRunId, fBatchNo, fLybm, fLymc, requirement, outline,
                            modelId, thought, planOnly, listener);
                    cancelled = sessionStore.isCancelled(conversationId);
                } catch (Exception e) {
                    log.error("资料报告 Agent 任务执行异常 conv={} run={}", conversationId, fRunId, e);
                    out.error("资料报告生成失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                } finally {
                    heartbeatStop.set(true);
                    if (requestId != null && !requestId.isBlank()) {
                        runs.remove(requestId);
                    }
                    batchLock.unlock(fBatchNo, fLybm, lockToken);
                    concurrencyLimiter.finishTask();
                    updateSessionContext(conversationId, fBatchNo, fRunId, planOnly, ok, cancelled, planRef.get());
                    out.done("ok");
                    finish.run();
                }
            });
            return runId;
        } catch (RuntimeException e) {
            heartbeatStop.set(true);
            batchLock.unlock(batchNo, lybm, lockToken);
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

    private int materialCountReady(String lybm, String batchNo) {
        try {
            return evidenceService.readyMaterials(lybm, batchNo).size();
        } catch (Exception e) {
            return 0;
        }
    }

    private void updateSessionContext(String conversationId, String batchNo, String runId, boolean planOnly,
                                      boolean ok, boolean cancelled, JSONArray plan) {
        try {
            JSONObject ctx = sessionStore.getOrCreate(conversationId, batchNo);
            if (ctx == null) {
                return;
            }
            if (ctx.getString("batchNo") == null || ctx.getString("batchNo").isBlank()) {
                ctx.put("batchNo", batchNo);
            }
            JSONObject ma = new JSONObject(true);
            ma.put("runId", runId);
            ma.put("batchNo", batchNo);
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
        try {
            if (conversationId != null && !conversationId.isBlank()) {
                sessionStore.setCancelled(conversationId, true);
            }
            if (batchNo != null && lybm != null) {
                chapterStore.cancelGenerating(batchNo, lybm, "用户取消");
            }
        } catch (Exception e) {
            log.warn("资料 Agent 取消失败 conv={}: {}", conversationId, e.getMessage());
        }
    }

    /** 手动触发资料分析并返回覆盖度摘要（供工作台资料面板使用） */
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
            throw new IllegalArgumentException("请先绑定流域");
        }
        evidenceService.analyzeAll(code, batchNo, modelId, thought, null, null);
        JSONObject snap = analysisSnapshot(conversationId, code, batchNo);
        if (name != null && !name.isBlank()) {
            snap.put("lymc", name);
        }
        return snap;
    }

    /** 资料解析/分析状态 + 当前覆盖度快照（不触发模型） */
    public JSONObject analysisSnapshot(String conversationId, String lybm, String batchNo) {
        JSONObject ctx = null;
        if (conversationId != null && !conversationId.isBlank()) {
            try {
                ctx = sessionStore.get(conversationId);
            } catch (Exception ignore) {
            }
        }
        String code = lybm;
        String name = null;
        String batch = batchNo;
        if (ctx != null) {
            if (code == null || code.isBlank()) {
                code = ctx.getString("lybm");
            }
            name = ctx.getString("lymc");
            if (batch == null || batch.isBlank()) {
                batch = ctx.getString("batchNo");
            }
        }
        JSONObject out = new JSONObject(true);
        out.put("lybm", code == null ? "" : code);
        out.put("lymc", name == null ? "" : name);
        out.put("batchNo", batch == null ? "" : batch);
        List<JSONObject> materials = new ArrayList<>();
        if (code != null && !code.isBlank()) {
            try {
                for (Map<String, Object> m : evidenceService.allMaterialsStatus(code, batch)) {
                    JSONObject item = new JSONObject(true);
                    item.put("id", m.get("id"));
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
                out.put("coverage", coverageService.buildCoverage(code, name == null ? code : name, batch));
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