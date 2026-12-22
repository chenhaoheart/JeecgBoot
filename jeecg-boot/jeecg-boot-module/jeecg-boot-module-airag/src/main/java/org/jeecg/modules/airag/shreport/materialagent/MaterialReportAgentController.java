package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONObject;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 资料报告 Agent 独立接口：拓扑、轨迹、资料分析快照/触发、HTTP 触发生成。
 * 统一对话框入口仍走 /airag/chat/send 的 flood_report_agent.generate_from_materials。
 */
@Slf4j
@Tag(name = "山洪报告-资料报告Agent")
@RestController
@RequestMapping("/sh/report/material-agent")
public class MaterialReportAgentController {

    @Autowired
    private MaterialReportAgentService agentService;

    @Autowired
    private MaterialReportTraceStore traceStore;

    @Autowired
    private ShReportSessionStore sessionStore;

    @Autowired(required = false)
    private ReportTaskService reportTaskService;

    @Operation(summary = "资料报告 Agent 图拓扑")
    @GetMapping("/schema")
    public Result<Map<String, Object>> schema() {
        return Result.OK(MaterialReportAgentTopology.schema());
    }

    @Operation(summary = "资料报告 Agent 运行轨迹")
    @GetMapping("/trace")
    public Result<Map<String, Object>> trace(@RequestParam(required = false) String batchNo) {
        return Result.OK(traceStore.get(batchNo));
    }

    @Operation(summary = "资料解析/分析状态与覆盖度快照")
    @GetMapping("/analysis")
    public Result<JSONObject> analysis(@RequestParam(required = false) String conversationId,
                                       @RequestParam(required = false) String reportId,
                                       @RequestParam(required = false) String lybm,
                                       @RequestParam(required = false) String batchNo) {
        try {
            if (reportId != null && !reportId.isBlank()) {
                return Result.OK(agentService.analysisSnapshotForTask(conversationId, reportId, batchNo));
            }
            JSONObject snap = agentService.analysisSnapshotFor(conversationId, null, lybm, batchNo);
            return Result.OK(snap);
        } catch (Exception e) {
            log.error("查询资料分析快照失败", e);
            return Result.error("查询失败：" + e.getMessage());
        }
    }

    @Operation(summary = "触发资料分析与覆盖度评估")
    @PostMapping("/analyze")
    public Result<JSONObject> analyze(@RequestBody(required = false) JSONObject body) {
        try {
            JSONObject b = body == null ? new JSONObject() : body;
            String conversationId = b.getString("conversationId");
            String reportId = b.getString("reportId");
            String lybm = b.getString("lybm");
            String lymc = b.getString("lymc");
            String batchNo = b.getString("batchNo");
            JSONObject ctx = conversationId == null || conversationId.isBlank()
                    ? null : sessionStore.getOrCreate(conversationId, batchNo);
            if (ctx != null) {
                if (reportId == null || reportId.isBlank()) {
                    reportId = ctx.getString("reportId");
                }
                if (lybm == null || lybm.isBlank()) {
                    lybm = ctx.getString("lybm");
                }
                if (lymc == null || lymc.isBlank()) {
                    lymc = ctx.getString("lymc");
                }
                if (batchNo == null || batchNo.isBlank()) {
                    batchNo = ctx.getString("batchNo");
                }
            }
            if (reportId != null && !reportId.isBlank()) {
                return Result.OK(agentService.analyzeNowForTask(conversationId, reportId, batchNo,
                        b.getString("modelId"), b.getString("thought")));
            }
            return Result.OK(agentService.analyzeNow(conversationId, lybm, lymc, batchNo,
                    b.getString("modelId"), b.getString("thought")));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("资料分析失败", e);
            return Result.error("分析失败：" + e.getMessage());
        }
    }

    @Operation(summary = "HTTP 触发资料报告生成（异步，事件不推送 SSE）")
    @PostMapping("/generate")
    public Result<Map<String, Object>> generate(@RequestBody JSONObject body) {
        try {
            String conversationId = body.getString("conversationId");
            JSONObject ctx = sessionStore.getOrCreate(conversationId, body.getString("batchNo"));
            String reportId = body.getString("reportId");
            if (reportId == null || reportId.isBlank()) {
                reportId = ctx.getString("reportId");
            }
            if (reportId == null || reportId.isBlank()) {
                if (reportTaskService != null && conversationId != null && !conversationId.isBlank()) {
                    String userId = null;
                    try {
                        userId = sessionStore.resolveUser(conversationId);
                    } catch (Exception ignore) {
                    }
                    ReportTask task = reportTaskService.ensureForConversation(conversationId, userId, null);
                    if (task != null) {
                        reportId = task.getReportId();
                    }
                }
            }
            if (reportId != null && !reportId.isBlank()) {
                ctx.put("reportId", reportId);
                if (reportTaskService != null) {
                    ReportTask task = reportTaskService.get(reportId);
                    if (task != null) {
                        ctx.put("reportName", ReportTaskService.displayName(task));
                        ctx.put("reportMode", task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL);
                        if (body.getString("batchNo") == null || body.getString("batchNo").isBlank()) {
                            ctx.put("batchNo", reportTaskService.resolveBatchNo(reportId, null));
                        }
                        if (task.isHybrid()) {
                            ctx.put("lybm", task.getLybm());
                            ctx.put("lymc", task.getLymc());
                        }
                    }
                }
            }
            if (body.getString("lybm") != null) {
                ctx.put("lybm", body.getString("lybm"));
            }
            if (body.getString("lymc") != null) {
                ctx.put("lymc", body.getString("lymc"));
            }
            if (body.getString("batchNo") != null) {
                ctx.put("batchNo", body.getString("batchNo"));
            }
            if (body.getString("modelId") != null) {
                ctx.put("modelId", body.getString("modelId"));
            }
            if (body.getString("thought") != null) {
                ctx.put("thought", body.getString("thought"));
            }
            sessionStore.save(conversationId, ctx);
            boolean planOnly = Boolean.TRUE.equals(body.getBoolean("planOnly"));
            ReportEventSink sink = new ReportEventSink() {
                @Override
                public void text(String text) {
                    log.info("[资料报告 Agent] {}", text);
                }
            };
            String runId = agentService.start(conversationId, null, ctx, body.getString("requirement"),
                    body.getString("outline"), planOnly, sink, null);
            if (runId == null) {
                return Result.error("资料报告生成未启动，请检查资料任务与资料解析状态");
            }
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("runId", runId);
            out.put("batchNo", ctx.getString("batchNo"));
            out.put("reportId", ctx.getString("reportId"));
            out.put("reportName", ctx.getString("reportName"));
            out.put("reportMode", ctx.getString("reportMode"));
            return Result.OK(out);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("资料报告生成启动失败", e);
            return Result.error("启动失败：" + e.getMessage());
        }
    }
}