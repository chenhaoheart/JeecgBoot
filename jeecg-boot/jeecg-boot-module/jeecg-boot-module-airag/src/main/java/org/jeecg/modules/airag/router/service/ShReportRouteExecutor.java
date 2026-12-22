package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.app.service.UnifiedChatEventSender;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionStore;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.jeecg.modules.airag.common.vo.event.EventData;
import org.jeecg.modules.airag.common.vo.event.EventMessageData;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;
import org.jeecg.modules.airag.shreport.service.ShReportAgentService;
import org.jeecg.modules.airag.shreport.service.ShReportGenerateService;
import org.jeecg.modules.airag.shreport.service.ShReportMaterialService;
import org.jeecg.modules.airag.shreport.service.ShReportOutlineService;
import org.jeecg.modules.airag.shreport.component.ShReportUsageTracker;
import org.jeecg.modules.airag.shreport.materialagent.MaterialReportAgentService;
import org.jeecg.modules.airag.shreport.materialagent.ReportMetaInferenceService;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.jeecg.modules.airag.shreport.util.ReportWordBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 山洪报告路由目标执行器：把 flood_report_agent / report_material 路由决策在通用对话 SSE 内执行。
 * 复用现有报告域服务（生成/大纲/资料/导出），统一输出 JSON EventData SSE 事件：
 * MESSAGE / REPORT_PROGRESS / REPORT_GRAPH / REPORT_OUTLINE / REPORT_WATERSHED / REPORT_REFRESH /
 * REPORT_DOWNLOAD / REPORT_KB_SOURCES / CLARIFY / USAGE / AGENT_ACTION / MESSAGE_END / ERROR。
 */
@Slf4j
@Service
public class ShReportRouteExecutor {

    public static final String ROUTE_FLOOD_REPORT = "flood_report_agent";
    public static final String ROUTE_REPORT_MATERIAL = "report_material";

    public static final String EVENT_REPORT_PROGRESS = "REPORT_PROGRESS";
    public static final String EVENT_REPORT_GRAPH = "REPORT_GRAPH";
    public static final String EVENT_REPORT_OUTLINE = "REPORT_OUTLINE";
    public static final String EVENT_REPORT_WATERSHED = "REPORT_WATERSHED";
    public static final String EVENT_REPORT_REFRESH = "REPORT_REFRESH";
    public static final String EVENT_REPORT_DOWNLOAD = "REPORT_DOWNLOAD";
    public static final String EVENT_REPORT_KB_SOURCES = "REPORT_KB_SOURCES";
    public static final String EVENT_REPORT_MATERIAL_ANALYSIS = "REPORT_MATERIAL_ANALYSIS";
    public static final String EVENT_AGENT_ACTION = "AGENT_ACTION";
    public static final String EVENT_USAGE = "USAGE";
    public static final String REPORT_ASSISTANT_PATH = "/super/airag/shreport/ShReportAssistant";

    @Value("${airag.chat.unified-report:true}")
    private boolean unifiedReportEnabled = true;

    @Autowired
    private UnifiedChatSessionStore unifiedStore;

    @Autowired
    private ShReportSessionStore reportSessionStore;

    @Autowired
    private ShReportAgentService agentService;

    @Autowired
    private ShReportGenerateService generateService;

    @Autowired(required = false)
    private ShReportMaterialService materialService;

    @Autowired(required = false)
    private ShReportUsageTracker usageTracker;

    @Autowired(required = false)
    private MaterialReportAgentService materialReportAgentService;

    @Autowired(required = false)
    private ReportTaskService reportTaskService;

    @Autowired(required = false)
    private ReportMetaInferenceService reportMetaInferenceService;

    @Autowired(required = false)
    private AiragAppMapper airagAppMapper;

    @Value("${airag.chat.deep-think-prompt-id:2099990000000000109}")
    private String deepThinkPromptAppId = "2099990000000000109";

    /** requestId -> 运行中的报告长任务，供 /airag/chat/stop 联动取消 */
    private final ConcurrentHashMap<String, RunHandle> runs = new ConcurrentHashMap<>();

    private static final class RunHandle {
        final String conversationId;
        final String batchNo;
        final String lybm;
        final boolean materialAgent;
        final String reportId;

        RunHandle(String conversationId, String batchNo, String lybm) {
            this(conversationId, batchNo, lybm, false, null);
        }

        RunHandle(String conversationId, String batchNo, String lybm, boolean materialAgent) {
            this(conversationId, batchNo, lybm, materialAgent, null);
        }

        RunHandle(String conversationId, String batchNo, String lybm, boolean materialAgent, String reportId) {
            this.conversationId = conversationId;
            this.batchNo = batchNo;
            this.lybm = lybm;
            this.materialAgent = materialAgent;
            this.reportId = reportId;
        }
    }

    private enum ActionOutcome {
        SYNC_DONE,
        ASYNC_RUNNING
    }

    /** 是否为报告执行器负责的路由决策 */
    public boolean supports(RouteDecision decision) {
        if (!unifiedReportEnabled || decision == null || decision.isFallback() || decision.isClarify()) {
            return false;
        }
        String code = decision.getRouteCode();
        return ROUTE_FLOOD_REPORT.equals(code) || ROUTE_REPORT_MATERIAL.equals(code);
    }

    /**
     * 执行报告路由决策。返回 true 表示已接管本轮 SSE（同步动作已发送 MESSAGE_END 并关闭，长任务保持 SSE 打开）。
     */
    public boolean execute(String requestId, String conversationId, String topicId, String userId,
                           ChatSendParams sendParams, RouteDecision decision) {
        if (!supports(decision)) {
            return false;
        }
        if (StringUtils.isBlank(userId)) {
            userId = unifiedStore.ownerOf(conversationId);
        }
        if (StringUtils.isBlank(userId)) {
            log.warn("[ShReportRoute]无法识别会话用户 conv={}", conversationId);
            UnifiedChatEventSender.complete(requestId, endEvent(requestId, conversationId, topicId, new JSONObject()));
            return true;
        }
        JSONObject session = unifiedStore.get(userId, conversationId);
        if (session == null) {
            session = unifiedStore.getOrCreate(userId, conversationId);
        }
        JSONObject ctx = reportSessionStore.getOrCreate(userId, conversationId, null);
        if (ctx == null) {
            ctx = new JSONObject();
        }
        syncSessionSettings(session, ctx);
        reportSessionStore.save(conversationId, ctx);

        String routeCode = decision.getRouteCode();
        Map<String, Object> args = decision.getArgs() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(decision.getArgs());
        String action = normalizeAction(routeCode, args.get("action"));
        updateReportFlags(userId, conversationId, routeCode, action);

        UnifiedReportSink sink = new UnifiedReportSink(requestId, conversationId, topicId, userId, ctx, action);
        try {
            if (ROUTE_REPORT_MATERIAL.equals(routeCode)) {
                executeMaterial(sink, ctx, args);
                sink.finish();
                return true;
            }
            ActionOutcome outcome = executeFloodAction(sink, userId, conversationId, ctx, action, args, false);
            if (outcome == ActionOutcome.SYNC_DONE) {
                sink.finish();
            }
            return true;
        } catch (Exception e) {
            log.error("[ShReportRoute]执行报告动作失败 conv={} action={}: {}", conversationId, action, e.getMessage(), e);
            sink.error("处理失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
            sink.finish();
            return true;
        }
    }

    /** /airag/chat/stop/{requestId} 联动取消报告生成 */
    public void cancelByRequestId(String requestId) {
        if (StringUtils.isBlank(requestId)) {
            return;
        }
        RunHandle handle = runs.get(requestId);
        if (handle == null) {
            return;
        }
        try {
            reportSessionStore.setCancelled(handle.conversationId, true);
            if (handle.materialAgent && materialReportAgentService != null) {
                materialReportAgentService.markCancelled(handle.conversationId, handle.batchNo, handle.lybm, handle.reportId);
            } else {
                generateService.cancelGenerating(handle.batchNo, handle.lybm, "用户取消");
            }
            UnifiedChatEventSender.send(requestId, event(requestId, handle.conversationId, null, EventData.EVENT_MESSAGE,
                    EventMessageData.builder().message("已停止。已生成的章节会保留。").build()));
            sendRefresh(requestId, handle.conversationId, null, handle.batchNo);
        } catch (Exception e) {
            log.warn("[ShReportRoute]取消报告生成失败 conv={}: {}", handle.conversationId, e.getMessage());
        }
    }

    private void syncSessionSettings(JSONObject session, JSONObject ctx) {
        if (session == null || ctx == null) {
            return;
        }
        String thought = session.getString("thoughtLevel");
        if (StringUtils.isNotBlank(thought)) {
            ctx.put("thought", thought);
        }
        if (session.containsKey("modelId")) {
            ctx.put("modelId", StringUtils.defaultString(session.getString("modelId")));
            ctx.put("modelLabel", StringUtils.defaultString(session.getString("modelLabel")));
        }
    }

    private void updateReportFlags(String userId, String conversationId, String routeCode, String action) {
        try {
            unifiedStore.update(userId, conversationId, session -> {
                JSONObject flags = session.getJSONObject("reportFlags");
                if (flags == null) {
                    flags = new JSONObject();
                    session.put("reportFlags", flags);
                }
                flags.put("lastRouteCode", routeCode);
                if (StringUtils.isNotBlank(action)) {
                    flags.put("lastReportAction", action);
                }
                JSONObject rc = session.getJSONObject("reportContext");
                if (rc != null && (StringUtils.isNotBlank(rc.getString("batchNo"))
                        || StringUtils.isNotBlank(rc.getString("lybm"))
                        || StringUtils.isNotBlank(rc.getString("reportId")))) {
                    flags.put("hasReport", true);
                }
            });
        } catch (Exception ignore) {
        }
    }

    // ==================================================== 报告动作

    private ActionOutcome executeFloodAction(ReportEventSink sink, String userId, String conversationId,
                                             JSONObject ctx, String action, Map<String, Object> args, boolean fromConfirm) {
        if (sink instanceof UnifiedReportSink unifiedSink) {
            unifiedSink.setAction(action);
        }
        String batchNo = firstNonBlank(str(args.get("batchNo")), ctx.getString("batchNo"));
        if (StringUtils.isNotBlank(batchNo)) {
            ctx.put("batchNo", batchNo);
        }
        switch (action) {
            case "generate":
                return executeGenerate(sink, conversationId, ctx, args, false);
            case "generate_from_materials":
                return executeGenerateFromMaterials(sink, userId, conversationId, ctx, args);
            case "modify":
                return executeModify(sink, conversationId, ctx, args);
            case "outline":
                return executeOutline(sink, conversationId, ctx, args);
            case "confirm_outline":
                return executeConfirmOutline(sink, userId, conversationId, ctx, args);
            case "status":
                return executeStatus(sink, ctx, args);
            case "export":
                return executeExport(sink, conversationId, ctx, args);
            case "bind_watershed":
            case "bind":
                return executeBindWatershed(sink, userId, conversationId, ctx, args);
            default:
                sink.text("请告诉我要执行的报告操作：生成整份报告、修改某一章、先出大纲、确认大纲、查看进度或导出 Word。");
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
        }
    }

    private ActionOutcome executeGenerate(ReportEventSink sink, String conversationId, JSONObject ctx,
                                          Map<String, Object> args, boolean fromConfirm) {
        String requirement = augmentRequirement(ctx, str(args.get("requirement")));
        if (!ensureWatershedForAction(sink, conversationId, ctx, "generate", requirement, args)) {
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        if (!fromConfirm) {
            // 直接生成时忽略未确认的大纲草稿
            ctx.remove("pendingAction");
            ctx.remove("pendingOutline");
        }
        // batchNo 可选：优先复用会话当前批次，其次按流域取当前有效批次，都没有才新建
        ctx.put("batchNo", activeBatchFor(ctx, ctx.getString("lybm"), "B"));
        String lymc = StringUtils.defaultString(ctx.getString("lymc"), ctx.getString("lybm"));
        String reply = StringUtils.isNotBlank(requirement)
                ? "好的，开始生成《" + lymc + "》的整份报告。"
                : "好的，现在开始生成《" + lymc + "》的整份报告。";
        sink.text(reply);
        reportSessionStore.save(conversationId, ctx);
        emitAgentAction(sink, "generate", conversationId, ctx);
        return startAsyncGenerate(sink, conversationId, ctx, requirement, null);
    }

    /**
     * 根据上传资料生成报告：交给独立 MaterialReportAgent 流程执行（不经过 ai_flow）。
     * 资料独立模式不再要求绑定流域：自动使用/创建资料报告任务（reportId）；
     * 旧会话已绑定流域且无 reportId 时保留 lybm 兼容路径。
     */
    private ActionOutcome executeGenerateFromMaterials(ReportEventSink sink, String userId, String conversationId,
                                                       JSONObject ctx, Map<String, Object> args) {
        if (materialReportAgentService == null || !materialReportAgentService.isEnabled()) {
            sink.text("资料报告 Agent 当前未启用。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String requirement = augmentRequirement(ctx, str(args.get("requirement")));
        String reportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        String oldLybm = ctx.getString("lybm");
        if (reportId == null && (oldLybm == null || oldLybm.isBlank())) {
            // 旧客户端显式传 watershedCode 且会话未建立资料任务时，按旧流域资料路径兼容
            String codeArg = firstNonBlank(str(args.get("watershedCode")), str(args.get("lybm")));
            if (StringUtils.isNotBlank(codeArg) && (reportTaskService == null || reportTaskService.currentForConversation(conversationId) == null)) {
                String nameArg = firstNonBlank(str(args.get("watershed")), str(args.get("wsmc")));
                applyBoundWatershed(ctx, codeArg, StringUtils.defaultIfBlank(nameArg, generateService.queryWatershedName(codeArg)));
                oldLybm = ctx.getString("lybm");
            }
        }
        // ---------------- 资料独立报告任务模式 ----------------
        if (reportId != null || (oldLybm == null || oldLybm.isBlank())) {
            ReportTask task = null;
            if (reportTaskService == null) {
                sink.text("资料报告任务服务未启用，请稍后重试或联系管理员。");
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
            if (reportId != null) {
                task = reportTaskService.get(reportId);
            }
            if (task == null && conversationId != null && !conversationId.isBlank()) {
                task = reportTaskService.ensureForConversation(conversationId, userId, str(args.get("reportName")));
            }
            if (task == null) {
                sink.text("未找到资料报告任务，请先在工作台上传资料创建报告任务。");
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
            reportId = task.getReportId();
            if (reportMetaInferenceService != null && StringUtils.isBlank(task.getReportName())) {
                try {
                    ReportTask inferred = reportMetaInferenceService.inferAndApply(reportId, false);
                    if (inferred != null) {
                        task = inferred;
                    }
                } catch (Exception ignore) {
                }
            }
            String reportName = ReportTaskService.displayName(task);
            String mode = task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL;
            long ready;
            long parsing;
            try {
                ready = materialReportAgentService.readyMaterialCountByReport(reportId);
                parsing = materialReportAgentService.unreadyMaterialCountByReport(reportId);
            } catch (Exception e) {
                sink.text("读取报告资料失败：" + e.getMessage());
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
            if (ready == 0) {
                if (parsing > 0) {
                    sink.text("《" + reportName + "》有 " + parsing + " 份资料仍在解析中，请稍后刷新「资料」面板，解析完成后再生成报告。");
                } else {
                    sink.text("《" + reportName + "》还没有已解析的资料。请先在报告工作台的「资料」面板上传资料，解析完成后我再根据资料生成报告。");
                }
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
            boolean planOnly = truthy(args.get("planOnly"));
            if (!planOnly) {
                ctx.remove("pendingAction");
                ctx.remove("pendingOutline");
            }
            String curBatch = reportTaskService.resolveBatchNo(reportId,
                    firstNonBlank(str(args.get("batchNo")), null));
            ctx.put("reportId", reportId);
            ctx.put("reportName", reportName);
            ctx.put("reportMode", mode);
            ctx.put("activeBatchNo", curBatch);
            ctx.put("batchNo", curBatch);
            if (task.isHybrid()) {
                ctx.put("lybm", task.getLybm());
                ctx.put("lymc", task.getLymc());
                ctx.put("wsmc", task.getLymc());
            } else {
                ctx.remove("lybm");
                ctx.remove("lymc");
                ctx.remove("wsmc");
            }
            if (planOnly) {
                sink.text("好的，先根据上传资料整理《" + reportName + "》的报告提纲与资料覆盖度评估。");
            } else {
                sink.text("好的，开始根据上传资料生成《" + reportName + "》的报告。");
            }
            reportSessionStore.save(conversationId, ctx);
            sink.watershed(task.isHybrid() ? task.getLybm() : null, reportName, curBatch);
            if (!planOnly) {
                emitAgentAction(sink, "generate_from_materials", conversationId, ctx);
            }
            String outline = str(args.get("outline"));
            return startMaterialGenerate(sink, conversationId, ctx, requirement, planOnly, outline);
        }
        // ---------------- 旧流域资料模式兼容 ----------------
        long ready;
        long parsing;
        try {
            ready = materialReportAgentService.readyMaterialCount(oldLybm);
            parsing = materialReportAgentService.unreadyMaterialCount(oldLybm);
        } catch (Exception e) {
            sink.text("读取流域资料失败：" + e.getMessage());
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        if (ready == 0) {
            if (parsing > 0) {
                sink.text("当前流域有 " + parsing + " 份资料仍在解析中，请稍后刷新「流域资料」面板，解析完成后再生成报告。");
            } else {
                sink.text("当前流域还没有已解析的资料。请先在报告工作台的「流域资料」面板上传资料，解析完成后我再根据资料生成报告。");
            }
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        boolean planOnly = truthy(args.get("planOnly"));
        if (!planOnly) {
            ctx.remove("pendingAction");
            ctx.remove("pendingOutline");
        }
        String curBatch = activeBatchFor(ctx, oldLybm, "B");
        ctx.put("batchNo", curBatch);
        String lymc = StringUtils.defaultIfBlank(ctx.getString("lymc"), oldLybm);
        if (planOnly) {
            sink.text("好的，先根据上传资料整理《" + lymc + "》的报告提纲与资料覆盖度评估。");
        } else {
            sink.text("好的，开始根据上传资料生成《" + lymc + "》的报告。");
        }
        reportSessionStore.save(conversationId, ctx);
        sink.watershed(oldLybm, lymc, curBatch);
        if (!planOnly) {
            emitAgentAction(sink, "generate_from_materials", conversationId, ctx);
        }
        String outline = str(args.get("outline"));
        return startMaterialGenerate(sink, conversationId, ctx, requirement, planOnly, outline);
    }

    private ActionOutcome startMaterialGenerate(ReportEventSink sink, String conversationId, JSONObject ctx,
                                                String requirement, boolean planOnly, String outline) {
        String batchNo = ctx.getString("batchNo");
        String lybm = str(ctx.getString("lybm"));
        String reportId = firstNonBlank(ctx.getString("reportId"), null);
        RunHandle handle = new RunHandle(conversationId, batchNo, lybm, true, reportId);
        String requestId = sink instanceof UnifiedReportSink unified ? unified.requestId : null;
        if (StringUtils.isNotBlank(requestId)) {
            runs.put(requestId, handle);
        }
        AtomicBoolean removed = new AtomicBoolean(false);
        Runnable onFinished = () -> {
            if (removed.compareAndSet(false, true)) {
                if (StringUtils.isNotBlank(requestId)) {
                    runs.remove(requestId, handle);
                }
                if (sink instanceof UnifiedReportSink unified) {
                    unified.finish();
                }
            }
        };
        String runId = materialReportAgentService.start(conversationId, requestId, ctx, requirement,
                outline == null || outline.isBlank() ? null : outline, planOnly, sink, onFinished);
        if (runId == null) {
            return ActionOutcome.SYNC_DONE;
        }
        return ActionOutcome.ASYNC_RUNNING;
    }

    private ActionOutcome startMaterialRewrite(ReportEventSink sink, String conversationId, JSONObject ctx,
                                               Map<String, Object> args, int chapterNo, String requirement) {
        String reportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        if (reportId == null && reportTaskService != null) {
            ReportTask task = reportTaskService.ensureForConversation(conversationId, null, null);
            if (task != null) {
                reportId = task.getReportId();
            }
        }
        if (reportId == null) {
            sink.text("未找到资料报告任务，无法重新生成该章节。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        ReportTask task = reportTaskService == null ? null : reportTaskService.get(reportId);
        if (task == null) {
            sink.text("资料报告任务不存在。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String reportName = ReportTaskService.displayName(task);
        String mode = task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL;
        String curBatch = reportTaskService.resolveBatchNo(reportId, str(args.get("batchNo")));
        ctx.put("reportId", reportId);
        ctx.put("reportName", reportName);
        ctx.put("reportMode", mode);
        ctx.put("batchNo", curBatch);
        ctx.put("activeBatchNo", curBatch);
        if (task.isHybrid()) {
            ctx.put("lybm", task.getLybm());
            ctx.put("lymc", task.getLymc());
        } else {
            ctx.remove("lybm");
            ctx.remove("lymc");
            ctx.remove("wsmc");
        }
        reportSessionStore.save(conversationId, ctx);
        sink.text("好的，正在重新生成《" + reportName + "》的" + ShReportConstants.chapterName(chapterNo) + "。");
        emitAgentAction(sink, "modify", conversationId, ctx);
        String requestId = sink instanceof UnifiedReportSink unified ? unified.requestId : null;
        RunHandle handle = new RunHandle(conversationId, curBatch, task.isHybrid() ? task.getLybm() : null,
                true, reportId);
        if (StringUtils.isNotBlank(requestId)) {
            runs.put(requestId, handle);
        }
        AtomicBoolean removed = new AtomicBoolean(false);
        Runnable onFinished = () -> {
            if (removed.compareAndSet(false, true)) {
                if (StringUtils.isNotBlank(requestId)) {
                    runs.remove(requestId, handle);
                }
                if (sink instanceof UnifiedReportSink unified) {
                    unified.finish();
                }
            }
        };
        String runId = materialReportAgentService.rewriteChapter(conversationId, reportId, curBatch, chapterNo,
                requirement, ctx.getString("modelId"), ctx.getString("thought"), sink, onFinished);
        return runId == null ? ActionOutcome.SYNC_DONE : ActionOutcome.ASYNC_RUNNING;
    }

    private ActionOutcome executeModify(ReportEventSink sink, String conversationId, JSONObject ctx, Map<String, Object> args) {
        Integer chapterNo = toInteger(args.get("chapterNo"));
        if (chapterNo == null || chapterNo < 1 || chapterNo > ShReportConstants.CHAPTER_COUNT) {
            sink.text("请告诉我要生成/修改第几章（1-7）。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String requirement = augmentRequirement(ctx, str(args.get("requirement")));
        String modifyReportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        if (modifyReportId != null && materialReportAgentService != null && reportTaskService != null) {
            ReportTask task = reportTaskService.get(modifyReportId);
            if (task != null) {
                ctx.remove("pendingAction");
                ctx.remove("pendingOutline");
                return startMaterialRewrite(sink, conversationId, ctx, args, chapterNo, requirement);
            }
        }
        if (!ensureWatershedForAction(sink, conversationId, ctx, "modify", requirement, args)) {
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        ctx.put("batchNo", activeBatchFor(ctx, ctx.getString("lybm"), "B"));
        sink.text("好的，正在生成《" + ShReportConstants.chapterName(chapterNo) + "》。");
        reportSessionStore.save(conversationId, ctx);
        emitAgentAction(sink, "modify", conversationId, ctx);
        return startAsyncGenerate(sink, conversationId, ctx, requirement, chapterNo);
    }

    private ActionOutcome executeOutline(ReportEventSink sink, String conversationId, JSONObject ctx, Map<String, Object> args) {
        String requirement = str(args.get("requirement"));
        if (!ensureWatershedForAction(sink, conversationId, ctx, "outline", requirement, args)) {
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        agentService.prepareOutline(sink, conversationId, ctx, requirement);
        return ActionOutcome.SYNC_DONE;
    }

    private ActionOutcome executeConfirmOutline(ReportEventSink sink, String userId, String conversationId,
                                                JSONObject ctx, Map<String, Object> args) {
        JSONObject pending = ctx.getJSONObject("pendingAction");
        if (pending == null) {
            // 资料独立报告任务：确认的是资料 Agent 生成的提纲计划，直接进入资料报告生成
            String confirmReportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
            if (confirmReportId != null) {
                JSONArray materialOutline = parseOutline(args.get("outline"));
                if (materialOutline == null || materialOutline.isEmpty()) {
                    materialOutline = parseOutline(ctx.getString("pendingMaterialOutline"));
                }
                if (materialOutline == null || materialOutline.isEmpty()) {
                    materialOutline = parseOutline(ctx.getString("pendingOutline"));
                }
                if (materialOutline != null && !materialOutline.isEmpty()) {
                    ctx.put("outline", materialOutline.toJSONString());
                    ctx.remove("pendingMaterialOutline");
                    Map<String, Object> genArgs = new LinkedHashMap<>();
                    genArgs.put("action", "generate_from_materials");
                    genArgs.put("reportId", confirmReportId);
                    genArgs.put("outline", materialOutline.toJSONString());
                    genArgs.put("requirement", str(args.get("requirement")));
                    if (args.get("batchNo") != null) {
                        genArgs.put("batchNo", args.get("batchNo"));
                    }
                    return executeGenerateFromMaterials(sink, userId, conversationId, ctx, genArgs);
                }
            }
            sink.text("没有待确认的大纲。你可以直接说「生成整份报告」，或先说「先出一份大纲」。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        JSONArray outline = parseOutline(args.get("outline"));
        if (outline == null || outline.isEmpty()) {
            outline = parseOutline(ctx.getString("pendingOutline"));
        }
        if (outline == null || outline.isEmpty()) {
            outline = parseOutline(ctx.getString("outline"));
        }
        if (outline == null || outline.isEmpty()) {
            sink.text("没有待确认的大纲。你可以直接说「生成整份报告」，或先说「先出一份大纲」。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        if (StringUtils.isBlank(ctx.getString("lybm"))) {
            Map<String, Object> pendingArgs = new LinkedHashMap<>();
            pendingArgs.put("action", pending.getString("action"));
            pendingArgs.put("requirement", pending.getString("requirement"));
            pendingArgs.put("watershed", pending.getString("watershed"));
            if (pending.getString("watershed") == null) {
                pendingArgs.put("watershed", pending.getString("wsmc"));
            }
            if (!ensureWatershedForAction(sink, conversationId, ctx, "confirm_outline",
                    pending.getString("requirement"), pendingArgs)) {
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
        }
        String requirement = pending.getString("requirement");
        String notes = ShReportOutlineService.collectNotes(outline);
        if (StringUtils.isNotBlank(notes)) {
            requirement = StringUtils.isBlank(requirement) ? notes : requirement + "\n" + notes;
        }
        String pendingAction = pending.getString("action");
        Integer chapterNo = toInteger(pending.get("chapterNo"));
        boolean singleChapter = ("GENERATE_CHAPTER".equalsIgnoreCase(pendingAction) || "modify".equalsIgnoreCase(pendingAction))
                && chapterNo != null && chapterNo >= 1 && chapterNo <= ShReportConstants.CHAPTER_COUNT;
        ctx.put("outline", outline.toJSONString());
        ctx.remove("pendingAction");
        ctx.remove("pendingOutline");
        ctx.put("batchNo", activeBatchFor(ctx, ctx.getString("lybm"), "B"));
        if (singleChapter) {
            sink.text("大纲已确认，开始按提纲生成《" + ShReportConstants.chapterName(chapterNo) + "》。");
        } else {
            sink.text("大纲已确认，开始按提纲生成全部 7 个章节。");
        }
        reportSessionStore.save(conversationId, ctx);
        emitAgentAction(sink, singleChapter ? "modify" : "generate", conversationId, ctx);
        return startAsyncGenerate(sink, conversationId, ctx, requirement, singleChapter ? chapterNo : null);
    }

    private ActionOutcome executeStatus(ReportEventSink sink, JSONObject ctx, Map<String, Object> args) {
        String lybm = ctx.getString("lybm");
        String reportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        String batchNo;
        if (reportId != null) {
            batchNo = reportTaskService != null
                    ? reportTaskService.resolveBatchNo(reportId, firstNonBlank(str(args.get("batchNo")), null))
                    : generateService.resolveBatchNoByReport(str(args.get("batchNo")), reportId);
        } else {
            batchNo = generateService.resolveBatchNo(
                    firstNonBlank(str(args.get("batchNo")), ctx.getString("batchNo")), lybm);
        }
        String reply = agentService.buildStatusReply(batchNo, lybm, reportId, str(args.get("reply")));
        sink.text(reply);
        if (StringUtils.isNotBlank(batchNo)) {
            sink.refresh(batchNo);
        }
        sink.done("ok");
        return ActionOutcome.SYNC_DONE;
    }

    private ActionOutcome executeExport(ReportEventSink sink, String conversationId, JSONObject ctx, Map<String, Object> args) {
        String reportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        if (reportId == null && StringUtils.isBlank(ctx.getString("lybm"))
                && StringUtils.isNotBlank(str(args.get("watershed")))) {
            Map<String, Object> probe = new LinkedHashMap<>(args);
            probe.put("action", "export");
            if (!ensureWatershedForAction(sink, conversationId, ctx, "export", str(args.get("requirement")), probe)) {
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
        }
        String lybm = ctx.getString("lybm");
        String batchNo;
        List<Map<String, Object>> rows;
        if (reportId != null) {
            batchNo = reportTaskService != null
                    ? reportTaskService.resolveBatchNo(reportId, firstNonBlank(str(args.get("batchNo")), null))
                    : generateService.resolveBatchNoByReport(str(args.get("batchNo")), reportId);
            if (StringUtils.isBlank(batchNo)) {
                batchNo = generateService.resolveBatchNoByReport(str(args.get("batchNo")), reportId);
            }
            rows = generateService.listChapters(batchNo, null, reportId);
        } else {
            // batchNo 可选：未指定时取流域当前有效批次
            batchNo = generateService.resolveBatchNo(
                    firstNonBlank(str(args.get("batchNo")), ctx.getString("batchNo")), lybm);
            if (StringUtils.isBlank(batchNo)) {
                sink.text("还没有可导出的报告。请先生成报告后再导出。");
                sink.done("ok");
                return ActionOutcome.SYNC_DONE;
            }
            rows = generateService.listChapters(batchNo, lybm);
        }
        if (StringUtils.isBlank(batchNo)) {
            sink.text("还没有可导出的报告。请先生成报告后再导出。");
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String chapterNos = str(args.get("chapterNos"));
        if (StringUtils.isBlank(chapterNos) && args.get("chapterNo") != null) {
            chapterNos = String.valueOf(args.get("chapterNo"));
        }
        List<Map<String, Object>> exportRows = ReportWordBuilder.selectExportChapters(rows, chapterNos);
        if (exportRows.isEmpty()) {
            sink.text("当前没有可导出的章节内容，请先生成后再导出。"
                    + agentService.buildStatusReply(batchNo, lybm, reportId, null));
            sink.refresh(batchNo);
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String scope = StringUtils.isBlank(chapterNos) ? "已有章节" : "指定章节";
        sink.text("开始下载 Word（" + scope + "，未生成或生成中的章节会跳过）。");
        sink.download(batchNo, lybm, chapterNos);
        sink.refresh(batchNo);
        sink.done("ok");
        return ActionOutcome.SYNC_DONE;
    }

    private ActionOutcome executeBindWatershed(ReportEventSink sink, String userId, String conversationId,
                                               JSONObject ctx, Map<String, Object> args) {
        boolean bound = bindFromArgs(sink, conversationId, ctx, args);
        if (!bound) {
            sink.done("ok");
            return ActionOutcome.SYNC_DONE;
        }
        String lymc = ctx.getString("lymc");
        sink.text("已选择流域：" + lymc);
        reportSessionStore.save(conversationId, ctx);
        JSONObject pending = ctx.getJSONObject("pendingAction");
        if (pending != null) {
            ctx.remove("pendingAction");
            Map<String, Object> nextArgs = new LinkedHashMap<>();
            for (String key : pending.keySet()) {
                nextArgs.put(key, pending.get(key));
            }
            nextArgs.put("action", normalizeAction(ROUTE_FLOOD_REPORT, pending.getString("action")));
            // 保留本次确认的流域（优先用编码）
            nextArgs.put("watershed", StringUtils.defaultIfBlank(ctx.getString("lymc"), str(nextArgs.get("watershed"))));
            nextArgs.put("watershedCode", StringUtils.defaultIfBlank(ctx.getString("lybm"), str(nextArgs.get("watershedCode"))));
            reportSessionStore.save(conversationId, ctx);
            sink.done("ok");
            // 续走暂存动作：返回异步状态由内部驱动
            return executeFloodAction(sink, userId, conversationId, ctx, normalizeAction(ROUTE_FLOOD_REPORT, pending.getString("action")), nextArgs, false);
        }
        sink.done("ok");
        return ActionOutcome.SYNC_DONE;
    }

    private boolean ensureWatershedForAction(ReportEventSink sink, String conversationId, JSONObject ctx,
                                             String action, String requirement, Map<String, Object> args) {
        String code = str(args.get("watershedCode"));
        if (StringUtils.isBlank(code)) {
            code = str(args.get("lybm"));
        }
        String name = str(args.get("watershed"));
        if (StringUtils.isBlank(name)) {
            name = str(args.get("wsmc"));
        }
        JSONObject intent = new JSONObject();
        intent.put("action", action);
        if (StringUtils.isNotBlank(requirement)) {
            intent.put("requirement", requirement);
        }
        if (args.get("chapterNo") != null) {
            intent.put("chapterNo", args.get("chapterNo"));
        }
        if (StringUtils.isNotBlank(name)) {
            intent.put("wsmc", name);
            intent.put("watershed", name);
        }
        if (StringUtils.isNotBlank(code)) {
            intent.put("watershedCode", code);
            intent.put("lybm", code);
        }
        return bindFromArgs(sink, conversationId, ctx, intent);
    }

    /** 依据参数中的 watershed/watershedCode 或上下文绑定流域；未命中时写 pendingAction 并推送候选 */
    private boolean bindFromArgs(ReportEventSink sink, String conversationId, JSONObject ctx, Map<String, Object> args) {
        String code = firstNonBlank(str(args.get("watershedCode")), str(args.get("lybm")));
        String name = firstNonBlank(str(args.get("watershed")), str(args.get("wsmc")));
        if (StringUtils.isNotBlank(code)) {
            String lymc = StringUtils.isNotBlank(name) ? name : generateService.queryWatershedName(code);
            applyBoundWatershed(ctx, code, StringUtils.defaultIfBlank(lymc, code));
            reportSessionStore.save(conversationId, ctx);
            sink.watershed(code, ctx.getString("lymc"), ctx.getString("batchNo"));
            return true;
        }
        if (StringUtils.isNotBlank(name)) {
            List<Map<String, Object>> hits = generateService.searchWatersheds(name);
            if (hits.size() == 1) {
                Map<String, Object> one = hits.get(0);
                applyBoundWatershed(ctx, String.valueOf(one.get("lybm")), String.valueOf(one.get("lymc")));
                reportSessionStore.save(conversationId, ctx);
                sink.watershed(ctx.getString("lybm"), ctx.getString("lymc"), ctx.getString("batchNo"));
                return true;
            }
            // 调查库没有该流域、但本流域名下已有上传资料（如基于资料生成新流域报告）：直接用流域名作为编码绑定
            if (hits.isEmpty() && materialReportAgentService != null
                    && materialReportAgentService.readyMaterialCount(name) > 0) {
                applyBoundWatershed(ctx, name, name);
                reportSessionStore.save(conversationId, ctx);
                sink.watershed(name, name, ctx.getString("batchNo"));
                return true;
            }
            String pendingAction = normalizeAction(ROUTE_FLOOD_REPORT, args.get("action"));
            if (StringUtils.isBlank(pendingAction)) {
                pendingAction = normalizeAction(ROUTE_FLOOD_REPORT, ctx.getString("lastAction"));
            }
            if (!"bind_watershed".equals(pendingAction) && StringUtils.isNotBlank(pendingAction)) {
                JSONObject pending = new JSONObject(true);
                pending.putAll(args);
                pending.put("action", pendingAction);
                ctx.put("pendingAction", pending);
            } else if ("bind_watershed".equals(pendingAction)) {
                ctx.remove("pendingAction");
            }
            reportSessionStore.save(conversationId, ctx);
            if (hits.size() > 1) {
                sink.text("找到多个同名/相近流域，请点选一个：");
                sink.choose(toJsonArray(hits));
                return false;
            }
            List<Map<String, Object>> fuzzy = generateService.suggestWatersheds(name);
            boolean matched = !fuzzy.isEmpty();
            if (fuzzy.isEmpty()) {
                fuzzy = generateService.listWatersheds(8);
            }
            if (!fuzzy.isEmpty()) {
                sink.text(matched
                        ? "没有精确匹配到「" + name + "」的流域，请点选最接近的一个："
                        : "请从下面点选要生成报告的流域：");
                sink.choose(toJsonArray(fuzzy));
                return false;
            }
            sink.text("知识库中暂时没有可用的流域清单。请直接告诉我流域名称（例如「生成上九三公别河上游的报告」），我会锁定后继续。");
            return false;
        }
        if (StringUtils.isNotBlank(ctx.getString("lybm"))) {
            sink.watershed(ctx.getString("lybm"), ctx.getString("lymc"), ctx.getString("batchNo"));
            return true;
        }
        // 未指定流域：复用 ShReportAgentService 的追问/候选逻辑
        JSONObject intent = new JSONObject(true);
        intent.putAll(args);
        if (StringUtils.isBlank(intent.getString("action"))) {
            intent.put("action", "generate");
        }
        return agentService.ensureWatershed(sink, conversationId, ctx, intent);
    }

    private ActionOutcome startAsyncGenerate(ReportEventSink sink, String conversationId, JSONObject ctx,
                                             String requirement, Integer chapterNo) {
        String batchNo = ctx.getString("batchNo");
        String lybm = ctx.getString("lybm");
        RunHandle handle = new RunHandle(conversationId, batchNo, lybm);
        String requestId = sink instanceof UnifiedReportSink unified ? unified.requestId : null;
        if (StringUtils.isNotBlank(requestId)) {
            runs.put(requestId, handle);
        }
        AtomicBoolean removed = new AtomicBoolean(false);
        Runnable onFinished = () -> {
            if (removed.compareAndSet(false, true)) {
                if (StringUtils.isNotBlank(requestId)) {
                    runs.remove(requestId, handle);
                }
                if (sink instanceof UnifiedReportSink unified) {
                    unified.finish();
                }
            }
        };
        boolean started = agentService.startGenerate(conversationId, ctx, requirement, chapterNo, sink, onFinished);
        if (!started) {
            // startGenerate 在未启动分支已触发 onFinished（完成 SSE）
            return ActionOutcome.SYNC_DONE;
        }
        return ActionOutcome.ASYNC_RUNNING;
    }

    /** 深度思考模式（high，兼容旧值 deep）：把 AI 应用管理中配置的深度思考提示词并入生成要求（章节流程输入 buochong） */
    private String augmentRequirement(JSONObject ctx, String requirement) {
        if (ctx == null) {
            return requirement;
        }
        String thought = ctx.getString("thought");
        if (!"deep".equalsIgnoreCase(thought) && !"high".equalsIgnoreCase(thought)) {
            return requirement;
        }
        String deepPrompt = loadDeepThinkPrompt();
        if (StringUtils.isBlank(deepPrompt)) {
            return requirement;
        }
        if (StringUtils.isBlank(requirement)) {
            return deepPrompt;
        }
        if (requirement.contains(deepPrompt)) {
            return requirement;
        }
        return requirement + System.lineSeparator() + deepPrompt;
    }

    private String loadDeepThinkPrompt() {
        if (StringUtils.isBlank(deepThinkPromptAppId) || airagAppMapper == null) {
            return null;
        }
        try {
            AiragApp app = airagAppMapper.getByIdIgnoreTenant(deepThinkPromptAppId);
            return app == null ? null : StringUtils.trimToNull(app.getPrompt());
        } catch (Exception e) {
            log.warn("[ShReportRoute]读取深度思考提示词失败 id={}: {}", deepThinkPromptAppId, e.getMessage());
            return null;
        }
    }

    // ==================================================== 资料 Agent 动作

    private void executeMaterial(ReportEventSink sink, JSONObject ctx, Map<String, Object> args) {
        if (materialService == null || !materialService.enabled()) {
            sink.text("流域资料功能当前未启用。");
            sink.done("ok");
            return;
        }
        String action = StringUtils.defaultIfBlank(str(args.get("action")), "list").toLowerCase();
        String conversationId = sink instanceof UnifiedReportSink unified ? unified.conversationId : null;
        String reportId = firstNonBlank(str(args.get("reportId")), ctx.getString("reportId"));
        String lybm = firstNonBlank(str(args.get("watershedCode")), str(args.get("lybm")), ctx.getString("lybm"));
        String batchNo = firstNonBlank(str(args.get("batchNo")), ctx.getString("batchNo"));
        ReportTask task = reportId != null && reportTaskService != null ? reportTaskService.get(reportId) : null;
        String reportName = task != null ? ReportTaskService.displayName(task) : null;
        switch (action) {
            case "list":
            case "status": {
                if (StringUtils.isBlank(reportId) && StringUtils.isBlank(lybm)) {
                    sink.text("还没有资料报告任务或绑定流域。请先在报告工作台的「资料」面板上传资料，或告诉我流域名称。");
                    sink.done("ok");
                    return;
                }
                List<Map<String, Object>> rows = materialService.list(conversationId, reportId, lybm, batchNo);
                String lymc = firstNonBlank(reportName, ctx.getString("reportName"),
                        StringUtils.defaultIfBlank(ctx.getString("lymc"), lybm));
                String scopeLabel = reportName != null ? "《" + lymc + "》报告" : "《" + lymc + "》流域";
                if (rows.isEmpty()) {
                    sink.text(scopeLabel + "暂无上传资料。可在报告工作台的「资料」面板上传。");
                } else {
                    StringBuilder sb = new StringBuilder(scopeLabel).append("资料（共 ")
                            .append(rows.size()).append(" 份）：\n");
                    for (Map<String, Object> row : rows) {
                        String status = str(row.get("parseStatus"));
                        sb.append("- ").append(str(row.get("fileName")));
                        if (StringUtils.isNotBlank(status)) {
                            sb.append("（").append(status).append("）");
                        }
                        if (StringUtils.isNotBlank(str(row.get("category")))) {
                            sb.append(" · ").append(str(row.get("category")));
                        }
                        sb.append('\n');
                    }
                    sink.text(sb.toString().trim());
                }
                sink.done("ok");
                return;
            }
            case "delete": {
                Long id = toLong(args.get("id"));
                if (id == null) {
                    sink.text("请提供要删除的资料 id。");
                    sink.done("ok");
                    return;
                }
                materialService.delete(id, conversationId, reportId);
                sink.text("已删除资料 #" + id + "。");
                sink.done("ok");
                return;
            }
            case "reparse": {
                Long id = toLong(args.get("id"));
                if (id == null) {
                    sink.text("请提供要重新解析的资料 id。");
                    sink.done("ok");
                    return;
                }
                materialService.reparse(id, conversationId, reportId);
                sink.text("已提交资料 #" + id + " 重新解析。");
                sink.done("ok");
                return;
            }
            case "update": {
                Long id = toLong(args.get("id"));
                if (id == null) {
                    sink.text("请提供要更新的资料 id。");
                    sink.done("ok");
                    return;
                }
                Boolean override = args.get("dataOverride") == null ? null : Boolean.valueOf(String.valueOf(args.get("dataOverride")));
                materialService.updateTags(id, conversationId, reportId, str(args.get("category")),
                        str(args.get("chapterNos")), override);
                sink.text("已更新资料 #" + id + " 的标签。");
                sink.done("ok");
                return;
            }
            case "upload": {
                sink.text("资料上传请在报告工作台的「流域资料」面板选择文件/文件夹上传，上传后会自动解析并供章节生成引用。");
                sink.done("ok");
                return;
            }
            default:
                sink.text("资料工具支持 list（清单/解析状态）、delete（删除）、reparse（重新解析）、update（调整标签）；上传请到工作台「流域资料」面板。");
                sink.done("ok");
        }
    }

    // ==================================================== 工具方法

    private void emitAgentAction(ReportEventSink sink, String action, String conversationId, JSONObject ctx) {
        if (!(sink instanceof UnifiedReportSink unified)) {
            return;
        }
        JSONObject data = new JSONObject(true);
        data.put("type", "report");
        data.put("action", action);
        data.put("path", REPORT_ASSISTANT_PATH);
        data.put("conversationId", conversationId);
        data.put("batchNo", ctx.getString("batchNo"));
        data.put("lybm", ctx.getString("lybm"));
        data.put("lymc", ctx.getString("lymc"));
        data.put("reportId", ctx.getString("reportId"));
        data.put("reportName", ctx.getString("reportName"));
        data.put("reportMode", ctx.getString("reportMode"));
        data.put("activeBatchNo", ctx.getString("activeBatchNo"));
        UnifiedChatEventSender.send(unified.requestId,
                event(unified.requestId, conversationId, unified.topicId, EVENT_AGENT_ACTION, data));
    }

    private void sendRefresh(String requestId, String conversationId, String topicId, String batchNo) {
        JSONObject data = new JSONObject(true);
        data.put("batchNo", batchNo);
        UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_REFRESH, data));
    }

    private static EventData event(String requestId, String conversationId, String topicId, String event, Object data) {
        EventData eventData = new EventData(requestId, null, event, conversationId, topicId);
        eventData.setRequestId(requestId);
        eventData.setData(data);
        return eventData;
    }

    private static EventData endEvent(String requestId, String conversationId, String topicId, JSONObject data) {
        EventData eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, conversationId, topicId);
        eventData.setRequestId(requestId);
        eventData.setData(data == null ? new JSONObject() : data);
        return eventData;
    }

    static String normalizeAction(String routeCode, Object raw) {
        String action = raw == null ? "" : String.valueOf(raw).trim().toLowerCase();
        if (ROUTE_REPORT_MATERIAL.equals(routeCode)) {
            return StringUtils.isBlank(action) ? "list" : action;
        }
        if ("generate_all".equals(action) || "generate_all_report".equals(action) || "generate".equals(action)) {
            return "generate";
        }
        if ("generate_from_materials".equals(action) || "generate_materials".equals(action)
                || "material_generate".equals(action) || "generate_material_report".equals(action)) {
            return "generate_from_materials";
        }
        if ("generate_chapter".equals(action) || "modify".equals(action)) {
            return "modify";
        }
        if ("prepare_outline".equals(action) || "outline".equals(action)) {
            return "outline";
        }
        if ("confirm".equals(action) || "confirm_outline".equals(action)) {
            return "confirm_outline";
        }
        if ("query_status".equals(action) || "status".equals(action)) {
            return "status";
        }
        if ("export".equals(action)) {
            return "export";
        }
        if ("bind".equals(action) || "bind_watershed".equals(action)) {
            return "bind_watershed";
        }
        return action;
    }

    private static JSONArray parseOutline(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof JSONArray arr) {
            return arr;
        }
        if (raw instanceof List<?> list) {
            JSONArray arr = new JSONArray();
            arr.addAll(list);
            return arr;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            JSONArray arr = JSON.parseArray(text);
            if (arr != null) {
                return arr;
            }
            Object parsed = JSON.parse(text);
            if (parsed instanceof JSONArray a) {
                return a;
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    private static JSONArray toJsonArray(List<Map<String, Object>> rows) {
        JSONArray arr = new JSONArray();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                arr.add(row);
            }
        }
        return arr;
    }

    private static Integer toInteger(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(raw).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Long toLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(raw).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    /** 绑定流域；流域变化时清掉旧流域的批次/提纲/待办，避免跨流域串上下文 */
    private static void applyBoundWatershed(JSONObject ctx, String code, String lymc) {
        String old = ctx == null ? null : ctx.getString("lybm");
        boolean changed = old != null && !old.isBlank() && !old.equals(code);
        ctx.put("lybm", code);
        ctx.put("lymc", lymc);
        ctx.put("wsmc", lymc);
        // 切回旧流域模式时清掉资料任务字段，避免两模式同时生效
        ctx.remove("reportId");
        ctx.remove("reportName");
        ctx.remove("reportMode");
        ctx.remove("activeBatchNo");
        if (changed) {
            ctx.remove("batchNo");
            ctx.remove("outline");
            ctx.remove("pendingOutline");
            ctx.remove("pendingAction");
            ctx.remove("pendingMaterialOutline");
            ctx.remove("materialAgent");
        }
    }

    /**
     * 解析本次生成使用的批次（batch_no 已弱化为可选）：
     * 会话已有批次直接用；否则取该流域当前有效批次；都没有才新建。
     */
    private String activeBatchFor(JSONObject ctx, String lybm, String prefix) {
        String cur = ctx == null ? null : ctx.getString("batchNo");
        if (StringUtils.isNotBlank(cur)) {
            return cur;
        }
        String existing = generateService.currentBatchNo(lybm);
        if (StringUtils.isNotBlank(existing)) {
            return existing;
        }
        return (StringUtils.isBlank(prefix) ? "B" : prefix) + System.currentTimeMillis();
    }

    private static boolean truthy(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(raw).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (StringUtils.isNotBlank(v)) {
                return v;
            }
        }
        return null;
    }

    /**
     * 统一 SSE 事件输出：把报告事件转换为通用 AI 对话框 JSON EventData 协议。
     */
    public final class UnifiedReportSink implements ReportEventSink {
        final String requestId;
        final String conversationId;
        final String topicId;
        final String userId;
        final JSONObject ctx;
        volatile String action;
        private final StringBuilder textBuffer = new StringBuilder();
        private final AtomicBoolean finished = new AtomicBoolean(false);
        private boolean sentText = false;

        UnifiedReportSink(String requestId, String conversationId, String topicId, String userId,
                          JSONObject ctx, String action) {
            this.requestId = requestId;
            this.conversationId = conversationId;
            this.topicId = topicId;
            this.userId = userId;
            this.ctx = ctx;
            this.action = action;
        }

        void setAction(String action) {
            this.action = action;
            if (ctx != null && StringUtils.isNotBlank(action)) {
                ctx.put("lastAction", action);
            }
        }

        @Override
        public void text(String text) {
            if (StringUtils.isBlank(text)) {
                return;
            }
            String payload = sentText ? "\n\n" + text : text;
            sentText = true;
            if (textBuffer.length() > 0) {
                textBuffer.append("\n\n");
            }
            textBuffer.append(text);
            EventData ed = event(requestId, conversationId, topicId, EventData.EVENT_MESSAGE,
                    EventMessageData.builder().message(payload).build());
            UnifiedChatEventSender.send(requestId, ed);
        }

        @Override
        public void thinking(String token) {
            if (StringUtils.isEmpty(token)) {
                return;
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId,
                    EventData.EVENT_THINKING, EventMessageData.builder().message(token).build()));
        }

        @Override
        public void thinkingEnd() {
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId,
                    EventData.EVENT_THINKING_END, EventMessageData.builder().message("").build()));
        }

        @Override
        public void progress(int chapterNo, String status, String message, String batchNo) {
            JSONObject data = new JSONObject(true);
            data.put("chapterNo", chapterNo);
            data.put("status", status);
            data.put("message", message);
            data.put("batchNo", batchNo);
            if (ctx != null) {
                if (StringUtils.isNotBlank(ctx.getString("reportId"))) {
                    data.put("reportId", ctx.getString("reportId"));
                    data.put("reportName", ctx.getString("reportName"));
                    data.put("reportMode", ctx.getString("reportMode"));
                }
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_PROGRESS, data));
            if (StringUtils.isNotBlank(batchNo) && ctx != null) {
                ctx.put("batchNo", batchNo);
            }
        }

        @Override
        public void graph(JSONObject snapshot) {
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_GRAPH,
                    snapshot == null ? new JSONObject() : snapshot));
        }

        @Override
        public void outline(JSONArray outline) {
            JSONObject data = new JSONObject(true);
            data.put("outline", outline == null ? new JSONArray() : outline);
            data.put("lymc", ctx == null ? null : ctx.getString("lymc"));
            data.put("batchNo", ctx == null ? null : ctx.getString("batchNo"));
            if (ctx != null) {
                data.put("reportId", ctx.getString("reportId"));
                data.put("reportName", ctx.getString("reportName"));
                data.put("reportMode", ctx.getString("reportMode"));
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_OUTLINE, data));
        }

        @Override
        public void watershed(String lybm, String lymc, String batchNo) {
            JSONObject data = new JSONObject(true);
            data.put("lybm", lybm);
            data.put("lymc", lymc);
            data.put("batchNo", StringUtils.defaultIfBlank(batchNo, ctx == null ? null : ctx.getString("batchNo")));
            if (ctx != null) {
                if (StringUtils.isNotBlank(ctx.getString("reportId"))) {
                    data.put("reportId", ctx.getString("reportId"));
                    data.put("reportName", ctx.getString("reportName"));
                    data.put("reportMode", ctx.getString("reportMode"));
                    data.put("activeBatchNo", ctx.getString("activeBatchNo"));
                }
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_WATERSHED, data));
        }

        @Override
        public void choose(JSONArray choices) {
            JSONObject pending = ctx == null ? null : ctx.getJSONObject("pendingAction");
            String pendingAction = pending == null ? action : normalizeAction(ROUTE_FLOOD_REPORT, pending.getString("action"));
            String requirement = pending == null ? null : pending.getString("requirement");
            Integer chapterNo = pending == null ? null : toInteger(pending.get("chapterNo"));
            JSONArray options = new JSONArray();
            int index = 1;
            if (choices != null) {
                for (int i = 0; i < choices.size(); i++) {
                    JSONObject hit = choices.getJSONObject(i);
                    if (hit == null) {
                        continue;
                    }
                    String lybm = hit.getString("lybm");
                    String lymc = hit.getString("lymc");
                    JSONObject opt = new JSONObject(true);
                    opt.put("code", "opt" + index++);
                    opt.put("label", (StringUtils.isBlank(lymc) ? "" : lymc) + (StringUtils.isBlank(lybm) ? "" : "（" + lybm + "）"));
                    opt.put("routeCode", ROUTE_FLOOD_REPORT);
                    JSONObject optArgs = new JSONObject(true);
                    optArgs.put("action", pendingAction);
                    optArgs.put("watershed", lymc);
                    optArgs.put("watershedCode", lybm);
                    if (StringUtils.isNotBlank(requirement)) {
                        optArgs.put("requirement", requirement);
                    }
                    if (chapterNo != null) {
                        optArgs.put("chapterNo", chapterNo);
                    }
                    opt.put("args", optArgs);
                    options.add(opt);
                }
            }
            JSONObject data = new JSONObject(true);
            data.put("question", "");
            data.put("options", options);
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, RouteConstants.EVENT_CLARIFY, data));
        }

        @Override
        public void refresh(String batchNo) {
            if (StringUtils.isNotBlank(batchNo) && ctx != null) {
                ctx.put("batchNo", batchNo);
            }
            JSONObject data = new JSONObject(true);
            data.put("batchNo", batchNo);
            if (ctx != null && StringUtils.isNotBlank(ctx.getString("reportId"))) {
                data.put("reportId", ctx.getString("reportId"));
                data.put("reportName", ctx.getString("reportName"));
                data.put("reportMode", ctx.getString("reportMode"));
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_REFRESH, data));
        }

        @Override
        public void download(String batchNo, String lybm, String chapterNos) {
            JSONObject data = new JSONObject(true);
            data.put("batchNo", batchNo);
            data.put("lybm", lybm);
            data.put("chapterNos", chapterNos);
            if (ctx != null && StringUtils.isNotBlank(ctx.getString("reportId"))) {
                data.put("reportId", ctx.getString("reportId"));
                data.put("reportName", ctx.getString("reportName"));
                data.put("reportMode", ctx.getString("reportMode"));
            }
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_DOWNLOAD, data));
        }

        @Override
        public void kbSources(JSONArray sources) {
            JSONObject data = new JSONObject(true);
            data.put("sources", sources == null ? new JSONArray() : sources);
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_REPORT_KB_SOURCES, data));
        }

        @Override
        public void materialCoverage(JSONObject coverage) {
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId,
                    EVENT_REPORT_MATERIAL_ANALYSIS, coverage == null ? new JSONObject() : coverage));
        }

        @Override
        public void usage(JSONObject usage) {
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EVENT_USAGE, usage));
        }

        @Override
        public void error(String message) {
            JSONObject data = new JSONObject(true);
            data.put("message", StringUtils.defaultString(message));
            UnifiedChatEventSender.send(requestId, event(requestId, conversationId, topicId, EventData.EVENT_FLOW_ERROR, data));
        }

        @Override
        public void done(String reason) {
            // 由 finish() 在任务全部收尾后统一发送 MESSAGE_END，保证长任务不提前断流
        }

        @Override
        public void ping() {
            UnifiedChatEventSender.ping(requestId);
        }

        @Override
        public boolean wantsUsageEvents() {
            return true;
        }

        /** 结束本轮：写入助手消息、更新报告标记、发送 MESSAGE_END 并关闭 SSE（幂等） */
        void finish() {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            try {
                String content = textBuffer.toString().trim();
                if (StringUtils.isNotBlank(content) && unifiedStore != null) {
                    JSONObject msg = new JSONObject(true);
                    msg.put("role", "assistant");
                    msg.put("content", content);
                    msg.put("time", System.currentTimeMillis());
                    unifiedStore.addMessage(userId, conversationId, msg);
                }
                if (unifiedStore != null) {
                    unifiedStore.update(userId, conversationId, session -> {
                        JSONObject flags = session.getJSONObject("reportFlags");
                        if (flags == null) {
                            flags = new JSONObject();
                            session.put("reportFlags", flags);
                        }
                        JSONObject sessionRc = session.getJSONObject("reportContext");
                        if (sessionRc != null && (StringUtils.isNotBlank(sessionRc.getString("batchNo"))
                                || StringUtils.isNotBlank(sessionRc.getString("lybm"))
                                || StringUtils.isNotBlank(sessionRc.getString("reportId")))) {
                            flags.put("hasReport", true);
                        }
                    });
                }
            } catch (Exception e) {
                log.warn("[ShReportRoute]收尾保存会话失败 conv={}: {}", conversationId, e.getMessage());
            }
            JSONObject usage = null;
            if (usageTracker != null) {
                try {
                    usage = usageTracker.snapshot(conversationId);
                } catch (Exception ignore) {
                }
            }
            UnifiedChatEventSender.complete(requestId, endEvent(requestId, conversationId, topicId,
                    usage == null ? new JSONObject() : usage));
        }
    }
}
