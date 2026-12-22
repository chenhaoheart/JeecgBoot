package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.TokenStream;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.system.util.JwtUtil;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.shreport.component.ShReportConcurrencyLimiter;
import org.jeecg.modules.airag.shreport.component.ShReportModelVariant;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.util.ReportWordBuilder;
import org.jeecg.modules.airag.shreport.component.ShReportUsageTracker;
import org.jeecg.modules.airag.shreport.util.ShReportIntentValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 山洪报告 AI 助手：意图解析交给模型（意图解析与问答的提示词存放在 AI 应用管理中，可在界面修改，保存即生效），
 * 生成统一交给 {@link ShReportGenerateService}。
 */
@Slf4j
@Service
public class ShReportAgentService {

    /** 普通问答带入上下文的历史条数上限 */
    private static final int CHAT_HISTORY_WINDOW = 12;

    /** 写入上下文的单条助手回答长度上限 */
    private static final int CHAT_REPLY_HISTORY_LIMIT = 400;

    /** 会话上下文保留的最大条数（问答轮会同时占用“用户/助手”两条） */
    private static final int HISTORY_LIMIT = 40;

    @Autowired
    private ShReportSessionStore sessionStore;

    @Autowired
    private ShReportGenerateService generateService;

    @Autowired
    private AIChatHandler aiChatHandler;

    @Autowired
    private ShReportOutlineService outlineService;

    @Autowired
    private ShReportModelVariant modelVariantService;

    @Autowired
    private ShReportConcurrencyLimiter concurrencyLimiter;

    @Autowired
    private ShReportUsageTracker usageTracker;

    @Autowired(required = false)
    private ShReportKnowledgeService knowledgeService;

    @Autowired(required = false)
    private ShReportMaterialService materialService;

    @Autowired(required = false)
    private org.jeecg.modules.airag.shreport.materialagent.MaterialReportAgentService materialReportAgentService;

    /** 会话消息服务端落库：对齐通用 AI 助手「后端单点写」的设计，客户端推送只作补充 */
    @Autowired
    private ShReportAgentSessionService agentSessionDao;

    /** 进行中对话轮的内容记录器（按 emitter 弱引用挂载），done 事件或连接结束时落库 */
    private final Map<SseEmitter, TurnRecorder> turnRecorders =
            Collections.synchronizedMap(new WeakHashMap<>());

    @org.springframework.beans.factory.annotation.Value("${shreport.agent.model-id:}")
    private String intentModelId;

    @Autowired
    private AiragAppMapper airagAppMapper;

    /** 意图解析提示词所在的 AI 应用 id（在「AI应用管理」里编辑，见 V3.9.6_4 迁移脚本） */
    @org.springframework.beans.factory.annotation.Value("${shreport.agent.intent-prompt-id:2099990000000000104}")
    private String intentPromptAppId;

    /** 普通问答系统提示词所在的 AI 应用 id */
    @org.springframework.beans.factory.annotation.Value("${shreport.agent.chat-prompt-id:2099990000000000105}")
    private String chatPromptAppId;

    /** 深度思考引导提示词所在的 AI 应用 id（可在 AI 应用管理修改） */
    @org.springframework.beans.factory.annotation.Value("${shreport.agent.deep-think-prompt-id:2099990000000000109}")
    private String deepThinkPromptAppId;

    /** 普通问答可调用的 MCP/插件 id（逗号分隔），默认是「MCP管理」里的 山洪调查数据库 */
    @org.springframework.beans.factory.annotation.Value("${shreport.agent.mcp-plugin-ids:2099990000000000106}")
    private String mcpPluginIds;

    private final ExecutorService flowExecutor = Executors.newFixedThreadPool(3);

    /** 对话 SSE 调度：必须先把 emitter 交还给浏览器，再在后台推 token，否则整段回复会一次性刷出 */
    private final ExecutorService sseDispatch = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "shreport-chat-sse");
        t.setDaemon(true);
        return t;
    });

    /** 当前对话轮：停止按钮据此打断 SSE / TokenStream，而不是只写 cancelled 标记 */
    private static final class LiveChat {
        final SseEmitter emitter;
        final Object sseLock;
        /** 本轮请求标识：断线重连（/receive/{requestId}）据此找回对话轮 */
        final String requestId;
        final AtomicBoolean stop = new AtomicBoolean(false);
        volatile CountDownLatch streamLatch;
        /** 已发送的对话事件缓存（不含 usage/graph），重连时按序补发 */
        final List<Object[]> history = new ArrayList<>();
        /** 事件接入端：首个为原始连接，其余为断线重连追加 */
        final List<SseEmitter> sinks = new ArrayList<>();
        final Object sinkLock = new Object();
        volatile boolean completed = false;

        LiveChat(SseEmitter emitter, Object sseLock, String requestId) {
            this.emitter = emitter;
            this.sseLock = sseLock;
            this.requestId = requestId;
            sinks.add(emitter);
        }
    }

    /**
     * 一轮对话的消息记录器：把 text/delta 事件按前端气泡的拼接规则还原成正文，
     * 在 done 事件（或连接异常结束）时写入服务端会话，保证对话内容不依赖客户端回传。
     * text 事件之间以空行分隔、delta 直接续尾，与前端 AgentChat.readStream 的拼法一致；
     * choose 事件之后的 text 开新气泡，与前端的分段渲染对齐。
     */
    private static final class TurnRecorder {
        final String conversationId;
        final String userKey;
        final String userMessage;
        final long startTs = System.currentTimeMillis();
        private final List<StringBuilder> segments = new ArrayList<>();
        private boolean deltaMode = false;

        TurnRecorder(String conversationId, String userKey, String userMessage) {
            this.conversationId = conversationId;
            this.userKey = userKey;
            this.userMessage = userMessage;
            segments.add(new StringBuilder());
        }

        void append(String event, String data) {
            StringBuilder sb = segments.get(segments.size() - 1);
            if ("choose".equals(event)) {
                if (sb.length() > 0) {
                    segments.add(new StringBuilder());
                    deltaMode = false;
                }
                return;
            }
            if ("text".equals(event)) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(data == null ? "" : data);
                deltaMode = false;
            } else if ("delta".equals(event)) {
                if (!deltaMode) {
                    if (sb.length() > 0) {
                        sb.append("\n\n");
                    }
                    deltaMode = true;
                }
                sb.append(data == null ? "" : data);
            }
        }
    }

    private final ConcurrentHashMap<String, LiveChat> liveChats = new ConcurrentHashMap<>();

    /** 事件源 emitter → 对话轮：sendEvent 据此把事件广播到所有接入端并写入重放缓存 */
    private final Map<SseEmitter, LiveChat> sourceIndex = Collections.synchronizedMap(new WeakHashMap<>());

    /** requestId → 对话轮：重连入口；轮次结束后缓存保留供补拉，同一会话开启新一轮时回收 */
    private final ConcurrentHashMap<String, LiveChat> liveByRequestId = new ConcurrentHashMap<>();

    public boolean handleChat(String conversationId, String userMessage, String batchNoParam, String requestId, SseEmitter emitter) {
        Object sseLock = new Object();
        sessionStore.beginRun(conversationId);
        LiveChat live = new LiveChat(emitter, sseLock, requestId);
        LiveChat prev = liveChats.put(conversationId, live);
        if (prev != null && prev.requestId != null) {
            // 同一会话开启新一轮：上一轮的重连缓存可以回收了
            liveByRequestId.remove(prev.requestId);
        }
        if (requestId != null && !requestId.isEmpty()) {
            liveByRequestId.put(requestId, live);
        }
        sourceIndex.put(emitter, live);
        usageTracker.register(conversationId, emitter, sseLock);
        // 原始连接关闭（正常完成/超时）时同步关闭所有重连接入端
        emitter.onCompletion(() -> finishSinks(live));
        emitter.onTimeout(() -> finishSinks(live));
        // 用户身份必须在请求线程上解析（SSE 后台线程拿不到请求上下文）
        turnRecorders.put(emitter, new TurnRecorder(conversationId, requestUserKey(), userMessage));
        sseDispatch.execute(() -> {
            boolean generateRunning = false;
            try {
                if (live.stop.get() || sessionStore.isCancelled(conversationId)) {
                    sendEvent(emitter, sseLock, "text", "已停止。");
                    sendEvent(emitter, sseLock, "done", "cancelled");
                    return;
                }
                generateRunning = doHandleChat(conversationId, userMessage, batchNoParam, emitter, sseLock, live);
            } catch (Exception e) {
                log.error("山洪报告助手处理对话失败 conv={}", conversationId, e);
                sendEvent(emitter, sseLock, "error", "处理失败：" + e.getMessage());
                sendEvent(emitter, sseLock, "done", "ok");
            } finally {
                // 章节生成由 startGenerate 自己 complete/unregister；普通对话在这里收尾
                if (!generateRunning) {
                    // 流意外中断（未走到 done）时也把已产生的内容补写进服务端会话
                    TurnRecorder leftover = turnRecorders.remove(emitter);
                    if (leftover != null) {
                        saveTurn(leftover);
                    }
                    liveChats.remove(conversationId, live);
                    usageTracker.unregister(conversationId);
                    try {
                        emitter.complete();
                    } catch (Exception ignore) {
                    }
                }
            }
        });
        return true;
    }

    private boolean doHandleChat(String conversationId, String userMessage, String batchNoParam, SseEmitter emitter,
                                 Object sseLock, LiveChat live) {
        JSONObject ctx = sessionStore.getOrCreate(conversationId, batchNoParam);
        sessionStore.save(conversationId, ctx);
        try {
            if (stopped(conversationId, live)) {
                sendEvent(emitter, sseLock, "text", "已停止。");
                sendEvent(emitter, sseLock, "done", "cancelled");
                return false;
            }
            // 流域点选回执是页面上确认按钮发出的固定格式，直接识别；其余自然语言一律交给模型解析意图
            JSONObject intent = parseWatershedConfirm(userMessage);
            if (intent == null) {
                intent = parseIntent(conversationId, ctx, userMessage);
            }
            if (stopped(conversationId, live)) {
                sendEvent(emitter, sseLock, "text", "已停止。");
                sendEvent(emitter, sseLock, "done", "cancelled");
                return false;
            }
            applyWatershedHint(conversationId, ctx, intent);
            String action = intent.getString("action");
            String reply = intent.getString("reply");
            String requirement = intent.getString("requirement");
            String batchNo = ctx.getString("batchNo");

            if (!ensureWatershed(conversationId, ctx, intent, emitter, sseLock)) {
                appendHistory(ctx, conversationId, userMessage, intent.toJSONString());
                sendEvent(emitter, sseLock, "done", "ok");
                return false;
            }
            switch (action == null ? "CHAT" : action) {
                case "GENERATE_ALL":
                    sendEvent(emitter, sseLock, "text", reply == null ? "好的，开始生成全部 7 个章节。" : reply);
                    boolean allStarted = startGenerate(conversationId, ctx, requirement, null, emitter, sseLock);
                    appendHistory(ctx, conversationId, userMessage, intent.toJSONString());
                    return allStarted;
                case "GENERATE_CHAPTER": {
                    Integer chapterNo = intent.getInteger("chapterNo");
                    if (chapterNo == null || chapterNo < 1 || chapterNo > 7) {
                        sendEvent(emitter, sseLock, "text", "请告诉我要生成/修改第几章（1-7）。" + (reply == null ? "" : reply));
                        sendEvent(emitter, sseLock, "done", "ok");
                        appendHistory(ctx, conversationId, userMessage, intent.toJSONString());
                        return false;
                    }
                    sendEvent(emitter, sseLock, "text", reply == null
                            ? "好的，正在生成《" + ShReportConstants.chapterName(chapterNo) + "》。"
                            : reply);
                    boolean chStarted = startGenerate(conversationId, ctx, requirement, chapterNo, emitter, sseLock);
                    appendHistory(ctx, conversationId, userMessage, intent.toJSONString());
                    return chStarted;
                }
                case "QUERY_STATUS":
                    sendEvent(emitter, sseLock, "text", buildStatusReply(batchNo, ctx.getString("lybm"), reply));
                    sendEvent(emitter, sseLock, "refresh", batchNo);
                    sendEvent(emitter, sseLock, "done", "ok");
                    break;
                case "EXPORT":
                    handleExport(ctx, emitter, sseLock, reply, intent.getInteger("chapterNo"));
                    break;
                case "PREPARE_OUTLINE":
                    startOutline(conversationId, ctx, requirement, emitter, sseLock);
                    break;
                case "QUERY_KB": {
                    handleQueryKb(conversationId, ctx, intent, userMessage, emitter, sseLock);
                    break;
                }
                default:
                    streamChatReply(conversationId, ctx, userMessage, emitter, sseLock);
                    sendEvent(emitter, sseLock, "done", "ok");
                    // 问答轮的上下文在 streamChatReply 里按“用户/助手”成对记录，不再写解析结果
                    return false;
            }
            appendHistory(ctx, conversationId, userMessage, intent.toJSONString());
            return false;
        } catch (Exception e) {
            log.error("山洪报告助手处理对话失败 conv={}", conversationId, e);
            sendEvent(emitter, sseLock, "error", "处理失败：" + e.getMessage());
            sendEvent(emitter, sseLock, "done", "ok");
            return false;
        }
    }

    public JSONObject bindWatershed(String conversationId, String lybm, String lymc) {
        JSONObject ctx = sessionStore.getOrCreate(conversationId, null);
        String oldLybm = ctx.getString("lybm");
        boolean changed = oldLybm != null && !oldLybm.isBlank() && !oldLybm.equals(lybm);
        ctx.put("lybm", lybm);
        ctx.put("lymc", lymc);
        ctx.put("wsmc", lymc);
        // 显式绑定流域切回旧模式：清掉资料报告任务字段
        ctx.remove("reportId");
        ctx.remove("reportName");
        ctx.remove("reportMode");
        ctx.remove("activeBatchNo");
        if (changed) {
            // 切换流域后清掉旧流域的批次/提纲/待办，避免跨流域串上下文
            ctx.remove("batchNo");
            ctx.remove("outline");
            ctx.remove("pendingOutline");
            ctx.remove("pendingAction");
            ctx.remove("pendingMaterialOutline");
            ctx.remove("materialAgent");
        }
        sessionStore.save(conversationId, ctx);
        return ctx;
    }

    /** 页面模型选择：绑定已激活模型；modelId 传 null 表示不修改模型、空串表示恢复系统默认 */
    public JSONObject bindModel(String conversationId, String modelId, String modelLabel, String thought) {
        JSONObject ctx = sessionStore.getOrCreate(conversationId, null);
        if (modelId != null) {
            if (modelId.isBlank()) {
                ctx.remove("modelId");
                ctx.remove("modelLabel");
            } else {
                if (!modelVariantService.isModelActive(modelId.trim())) {
                    throw new IllegalArgumentException("模型不存在或未激活：" + modelId);
                }
                ctx.put("modelId", modelId.trim());
                ctx.put("modelLabel", modelLabel);
            }
        }
        applyThought(ctx, thought);
        sessionStore.save(conversationId, ctx);
        return ctx;
    }

    /** 思考强度档位（ZCode 式 thought level）：off 关闭 / low 低 / medium 中 / high 高（兼容旧值 standard/deep） */
    private static final java.util.Set<String> THOUGHT_LEVELS = java.util.Set.of("off", "low", "medium", "high");

    /** 统一思考强度取值：旧值 standard→medium、deep→high，空串/非法值按 off 处理 */
    private static String normalizeThought(String thought) {
        if (thought == null) {
            return "off";
        }
        String t = thought.trim().toLowerCase(java.util.Locale.ROOT);
        if ("standard".equals(t)) {
            return "medium";
        }
        if ("deep".equals(t)) {
            return "high";
        }
        return THOUGHT_LEVELS.contains(t) ? t : "off";
    }

    /** 应用思考强度：thought 为 null 表示不修改，空串/非法值按 off 处理 */
    private void applyThought(JSONObject ctx, String thought) {
        if (thought == null) {
            return;
        }
        ctx.put("thought", normalizeThought(thought));
    }

    /** 本会话实际生效的模型：会话选择优先，其次配置项，最后系统默认（返回 null） */
    private String resolveModelId(JSONObject ctx) {
        String sessionModel = ctx == null ? null : ctx.getString("modelId");
        if (!empty(sessionModel)) {
            return sessionModel;
        }
        return empty(intentModelId) ? null : intentModelId;
    }

    public void cancel(String conversationId) {
        JSONObject ctx = sessionStore.getOrCreate(conversationId, null);
        sessionStore.setCancelled(conversationId, true);
        String reportId = ctx.getString("reportId");
        if (materialReportAgentService != null && reportId != null && !reportId.isBlank()) {
            materialReportAgentService.markCancelled(conversationId, ctx.getString("batchNo"),
                    ctx.getString("lybm"), reportId);
        } else {
            generateService.cancelGenerating(ctx.getString("batchNo"), ctx.getString("lybm"), "用户取消");
        }
        LiveChat live = liveChats.get(conversationId);
        if (live == null) {
            return;
        }
        live.stop.set(true);
        CountDownLatch latch = live.streamLatch;
        if (latch != null) {
            latch.countDown();
        }
        sendEvent(live.emitter, live.sseLock, "text", "已停止。已生成的章节会保留。");
        sendEvent(live.emitter, live.sseLock, "refresh", ctx.getString("batchNo"));
        sendEvent(live.emitter, live.sseLock, "done", "cancelled");
        try {
            live.emitter.complete();
        } catch (Exception ignore) {
        }
    }

    private boolean stopped(String conversationId, LiveChat live) {
        return (live != null && live.stop.get()) || sessionStore.isCancelled(conversationId);
    }

    public JSONObject contextSnapshot(String conversationId) {
        JSONObject ctx = sessionStore.get(conversationId);
        if (ctx == null) {
            return new JSONObject();
        }
        JSONObject out = new JSONObject();
        out.put("batchNo", ctx.getString("batchNo"));
        out.put("reportId", ctx.getString("reportId"));
        out.put("reportName", ctx.getString("reportName"));
        out.put("reportMode", ctx.getString("reportMode"));
        out.put("activeBatchNo", ctx.getString("activeBatchNo"));
        out.put("lybm", ctx.getString("lybm"));
        out.put("lymc", ctx.getString("lymc"));
        out.put("wsmc", ctx.getString("wsmc"));
        out.put("modelId", ctx.getString("modelId"));
        out.put("modelLabel", ctx.getString("modelLabel"));
        out.put("thought", ctx.getString("thought"));
        JSONObject usage = usageTracker.snapshot(conversationId);
        if (usage != null) {
            out.put("usage", usage);
        }
        if (materialService != null && materialService.enabled()) {
            String reportId = ctx.getString("reportId");
            String lybm = ctx.getString("lybm");
            String batchNo = ctx.getString("batchNo");
            try {
                out.put("materials", materialService.list(conversationId, reportId, lybm, batchNo));
                out.put("materialPending", materialService.countUnreadyFor(reportId, lybm, batchNo));
            } catch (Exception e) {
                log.debug("资料快照失败: {}", e.getMessage());
            }
        }
        return out;
    }

    /** 启动生成流程（旧 SSE 链路包装）：返回 false 表示未启动（并发已满，已向用户提示） */
    private boolean startGenerate(String conversationId, JSONObject ctx, String requirement, Integer chapterNo,
                                  SseEmitter emitter, Object sseLock) {
        ReportEventSink sink = legacySink(emitter, sseLock);
        return startGenerate(conversationId, ctx, requirement, chapterNo, sink, () -> {
            liveChats.remove(conversationId);
            try {
                emitter.complete();
            } catch (Exception ignore) {
            }
        });
    }

    /**
     * 启动生成流程（统一领域方法，事件通过 ReportEventSink 输出）。
     * 生成在后台线程执行；返回 false 表示未启动（并发已满/提交失败，已向 sink 输出提示并触发 onFinished）。
     */
    public boolean startGenerate(String conversationId, JSONObject ctx, String requirement, Integer chapterNo,
                                 ReportEventSink sink, Runnable onFinished) {
        ReportEventSink out = sink == null ? new ReportEventSink() {
            @Override
            public void text(String text) {
            }
        } : sink;
        // 并发闸门：大模型处理耗时较长，超过上限直接提示，避免全部排队到模型超时
        if (!concurrencyLimiter.tryStartTask()) {
            out.text(concurrencyLimiter.busyMessage());
            out.refresh(ctx.getString("batchNo"));
            out.done("ok");
            if (onFinished != null) {
                onFinished.run();
            }
            return false;
        }
        String batchNo = ctx.getString("batchNo");
        String lybm = ctx.getString("lybm");
        String lymc = ctx.getString("lymc");
        ShReportGenerateService.ProgressListener listener = new ShReportGenerateService.ProgressListener() {
            @Override
            public void onText(String text) {
                out.text(text);
            }

            @Override
            public void onProgress(int no, String status, String message) {
                out.progress(no, status, message, batchNo);
            }

            @Override
            public void onRefresh(String bn) {
                out.refresh(bn);
            }

            @Override
            public boolean isCancelled() {
                return sessionStore.isCancelled(conversationId);
            }

            @Override
            public void onGraphNode(String node, String phase, Map<String, Object> snapshot) {
                JSONObject p = new JSONObject();
                if (snapshot != null) {
                    p.putAll(snapshot);
                }
                p.put("node", node);
                p.put("phase", phase);
                p.put("batchNo", batchNo);
                out.graph(p);
            }

            @Override
            public void onUsage(Map<String, Object> usage) {
                if (usage == null || usage.isEmpty()) {
                    return;
                }
                usageTracker.record(conversationId, new JSONObject(usage));
                if (out.wantsUsageEvents()) {
                    JSONObject snapshot = usageTracker.snapshot(conversationId);
                    if (snapshot != null) {
                        out.usage(snapshot);
                    }
                }
            }
        };
        AtomicBoolean heartbeatStop = new AtomicBoolean(false);
        startHeartbeat(out, heartbeatStop);
        if (materialService != null && materialService.enabled()) {
            try {
                int pending = materialService.countUnready(lybm, batchNo);
                if (pending > 0) {
                    out.text(pending + " 份资料尚未解析完成，本次生成只使用已解析资料。可等解析完成后再重新生成本章。");
                }
            } catch (Exception e) {
                log.debug("检查未解析资料失败: {}", e.getMessage());
            }
        }
        try {
            flowExecutor.submit(() -> {
                try {
                    String outline = ctx.getString("outline");
                    String modelId = resolveModelId(ctx);
                    if (chapterNo == null) {
                        generateService.generateAll(batchNo, lybm, lymc, requirement, outline, modelId, listener);
                    } else {
                        generateService.generateChapter(batchNo, lybm, lymc, chapterNo, requirement, outline, modelId, listener);
                    }
                    out.done("ok");
                } catch (Exception e) {
                    log.error("山洪报告助手生成失败 conv={}", conversationId, e);
                    out.error("生成失败：" + e.getMessage());
                    out.done("ok");
                } finally {
                    concurrencyLimiter.finishTask();
                    usageTracker.unregister(conversationId);
                    heartbeatStop.set(true);
                    if (onFinished != null) {
                        onFinished.run();
                    }
                }
            });
        } catch (RuntimeException e) {
            // 提交失败（线程池不可用等）：立即归还名额，避免永久占用并发额度
            concurrencyLimiter.finishTask();
            usageTracker.unregister(conversationId);
            heartbeatStop.set(true);
            log.error("山洪报告生成任务提交失败 conv={}", conversationId, e);
            out.error("生成任务提交失败：" + e.getMessage());
            out.done("ok");
            if (onFinished != null) {
                onFinished.run();
            }
            return false;
        }
        return true;
    }

    /**
     * SSE 心跳：章节生成期间可能数分钟无任何事件，代理/浏览器会按空闲超时断流，
     * 断流后前端收不到后续章节完成与 done 事件，表现为「一直转圈」。
     */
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
        }, "shreport-sse-heartbeat");
        t.setDaemon(true);
        t.start();
    }
    /** 两阶段生成之阶段一：产出大纲并推送 outline 事件，生成动作暂存 pendingAction，等用户确认 */
    private void startOutline(String conversationId, JSONObject ctx, String requirement,
                              SseEmitter emitter, Object sseLock) {
        prepareOutline(legacySink(emitter, sseLock), conversationId, ctx, requirement);
    }

    /** 产出大纲并推送 outline 事件（统一领域方法，事件通过 ReportEventSink 输出）；不生成章节 */
    public void prepareOutline(ReportEventSink sink, String conversationId, JSONObject ctx, String requirement) {
        String lymc = ctx.getString("lymc");
        com.alibaba.fastjson.JSONArray outline = outlineService.buildOutline(conversationId, lymc, requirement);
        // 暂存待放行动作：默认生成整份；后续 confirmOutline 消费
        JSONObject pending = new JSONObject();
        pending.put("action", "GENERATE_ALL");
        if (requirement != null && !requirement.isEmpty()) {
            pending.put("requirement", requirement);
        }
        ctx.put("pendingAction", pending);
        ctx.put("pendingOutline", outline.toJSONString());
        ctx.remove("outline");
        sessionStore.save(conversationId, ctx);
        sink.text("已整理好《" + lymc + "》报告的写作提纲，请在弹窗中勾选小节、补充要求后确认，我将严格按提纲生成。");
        sink.outline(outline);
        sink.done("ok");
    }

    /** 两阶段生成之阶段二：用户确认大纲后放行暂存的生成动作（返回 true 表示流程异步执行中） */
    public boolean confirmOutline(String conversationId, com.alibaba.fastjson.JSONArray outline, String userMessage,
                                  String requestId, SseEmitter emitter) {
        JSONObject ctx = sessionStore.get(conversationId);
        Object sseLock = new Object();
        sessionStore.beginRun(conversationId);
        LiveChat live = new LiveChat(emitter, sseLock, requestId);
        LiveChat prev = liveChats.put(conversationId, live);
        if (prev != null && prev.requestId != null) {
            liveByRequestId.remove(prev.requestId);
        }
        if (requestId != null && !requestId.isEmpty()) {
            liveByRequestId.put(requestId, live);
        }
        sourceIndex.put(emitter, live);
        usageTracker.register(conversationId, emitter, sseLock);
        emitter.onCompletion(() -> finishSinks(live));
        emitter.onTimeout(() -> finishSinks(live));
        turnRecorders.put(emitter, new TurnRecorder(conversationId, requestUserKey(), userMessage));
        if (ctx == null) {
            sendEvent(emitter, sseLock, "error", "会话不存在或已过期，请重新发起对话。");
            sendEvent(emitter, sseLock, "done", "ok");
            liveChats.remove(conversationId, live);
            return false;
        }
        JSONObject pending = ctx.getJSONObject("pendingAction");
        if (pending == null) {
            sendEvent(emitter, sseLock, "text", "没有待确认的大纲。你可以直接说「生成整份报告」，或先说「先出一份大纲」。");
            sendEvent(emitter, sseLock, "done", "ok");
            liveChats.remove(conversationId, live);
            return false;
        }
        ctx.put("outline", outline.toJSONString());
        String notes = ShReportOutlineService.collectNotes(outline);
        String requirement = pending.getString("requirement");
        if (notes != null) {
            requirement = requirement == null ? notes : requirement + "\n" + notes;
        }
        // 一次性消费，避免后续普通指令被旧的大纲暂存动作干扰
        ctx.remove("pendingAction");
        sessionStore.save(conversationId, ctx);

        String action = pending.getString("action");
        Integer chapterNo = pending.getInteger("chapterNo");
        if ("GENERATE_CHAPTER".equals(action) && chapterNo != null
                && chapterNo >= 1 && chapterNo <= ShReportConstants.CHAPTER_COUNT) {
            sendEvent(emitter, sseLock, "text", "大纲已确认，开始按提纲生成《" + ShReportConstants.chapterName(chapterNo) + "》。");
            boolean started = startGenerate(conversationId, ctx, requirement, chapterNo, emitter, sseLock);
            if (!started) {
                liveChats.remove(conversationId, live);
            }
            return started;
        }
        sendEvent(emitter, sseLock, "text", "大纲已确认，开始按提纲生成全部 7 个章节。");
        boolean started = startGenerate(conversationId, ctx, requirement, null, emitter, sseLock);
        if (!started) {
            liveChats.remove(conversationId, live);
        }
        return started;
    }

    /** 未绑定流域时：0 条追问，1 条自动绑定，多条推 choose 并记下 pendingAction（旧 SSE 链路包装） */
    private boolean ensureWatershed(String conversationId, JSONObject ctx, JSONObject intent,
                                    SseEmitter emitter, Object sseLock) {
        return ensureWatershed(legacySink(emitter, sseLock), conversationId, ctx, intent);
    }

    /** 未绑定流域时：0 条追问，1 条自动绑定，多条推候选并记下 pendingAction */
    public boolean ensureWatershed(ReportEventSink sink, String conversationId, JSONObject ctx, JSONObject intent) {
        String action = intent.getString("action");
        boolean needWs = "GENERATE_ALL".equals(action) || "GENERATE_CHAPTER".equals(action)
                || "generate".equals(action) || "modify".equals(action)
                || "EXPORT".equals(action) || "export".equals(action)
                || "PREPARE_OUTLINE".equals(action) || "outline".equals(action);
        if (!needWs) {
            return true;
        }
        if (!empty(ctx.getString("lybm"))) {
            sendWatershed(sink, ctx);
            return true;
        }
        String hint = firstNonEmpty(intent.getString("wsmc"), ctx.getString("wsmc"));
        if (hint == null) {
            hint = firstNonEmpty(intent.getString("watershed"), intent.getString("requirement"));
        }
        List<Map<String, Object>> hits = hint == null ? List.of() : generateService.searchWatersheds(hint);
        if (hits.size() == 1) {
            Map<String, Object> one = hits.get(0);
            ctx.put("lybm", String.valueOf(one.get("lybm")));
            ctx.put("lymc", String.valueOf(one.get("lymc")));
            ctx.put("wsmc", ctx.getString("lymc"));
            sessionStore.save(conversationId, ctx);
            sendWatershed(sink, ctx);
            return true;
        }
        if (hits.size() > 1) {
            ctx.put("pendingAction", intent);
            sessionStore.save(conversationId, ctx);
            sink.text("找到多个同名/相近流域，请点选一个：");
            sink.choose(toJsonArray(hits));
            return false;
        }
        ctx.put("pendingAction", intent);
        sessionStore.save(conversationId, ctx);
        // 没有精确命中：按相似度推荐候选流域供点选；未提供名称或相似度都不达标时，直接展示流域清单
        List<Map<String, Object>> fuzzy = hint == null
                ? List.of()
                : generateService.suggestWatersheds(hint);
        boolean matched = !fuzzy.isEmpty();
        if (fuzzy.isEmpty()) {
            fuzzy = generateService.listWatersheds(8);
        }
        if (!fuzzy.isEmpty()) {
            sink.text(matched
                    ? "没有精确匹配到「" + hint + "」的流域，请点选最接近的一个："
                    : "请从下面点选要生成报告的流域：");
            sink.choose(toJsonArray(fuzzy));
            return false;
        }
        sink.text("知识库中暂时没有可用的流域清单。请直接告诉我流域名称（例如「生成上九三公别河上游的报告」），我会锁定后继续。");
        return false;
    }

    static com.alibaba.fastjson.JSONArray toJsonArray(List<Map<String, Object>> rows) {
        com.alibaba.fastjson.JSONArray arr = new com.alibaba.fastjson.JSONArray();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                arr.add(row);
            }
        }
        return arr;
    }

    private void applyWatershedHint(String conversationId, JSONObject ctx, JSONObject intent) {
        String confirm = intent.getString("confirmLybm");
        if (!empty(confirm)) {
            ctx.put("lybm", confirm);
            ctx.put("lymc", firstNonEmpty(intent.getString("confirmLymc"), ctx.getString("lymc")));
            ctx.put("wsmc", ctx.getString("lymc"));
            JSONObject pending = ctx.getJSONObject("pendingAction");
            if (pending != null) {
                intent.put("action", pending.getString("action"));
                if (pending.get("chapterNo") != null) {
                    intent.put("chapterNo", pending.getInteger("chapterNo"));
                }
                if (empty(intent.getString("requirement"))) {
                    intent.put("requirement", pending.getString("requirement"));
                }
                ctx.remove("pendingAction");
            }
            sessionStore.save(conversationId, ctx);
            return;
        }
        if (!empty(intent.getString("wsmc"))) {
            ctx.put("wsmc", intent.getString("wsmc"));
            List<Map<String, Object>> hits = generateService.searchWatersheds(intent.getString("wsmc"));
            if (hits.size() == 1) {
                ctx.put("lybm", String.valueOf(hits.get(0).get("lybm")));
                ctx.put("lymc", String.valueOf(hits.get(0).get("lymc")));
            } else {
                // 点了没对上或对到多个：清掉旧绑定，让后续按本次点名的流域追问或点选，避免沿用上一个流域
                ctx.remove("lybm");
                ctx.remove("lymc");
            }
            sessionStore.save(conversationId, ctx);
        }
    }

    private void handleExport(JSONObject ctx, SseEmitter emitter, Object sseLock, String reply, Integer chapterNo) {
        exportReport(legacySink(emitter, sseLock), ctx, reply, chapterNo);
    }

    /** 导出 Word（统一领域方法，事件通过 ReportEventSink 输出） */
    public void exportReport(ReportEventSink sink, JSONObject ctx, String reply, Integer chapterNo) {
        String batchNo = ctx.getString("batchNo");
        String lybm = ctx.getString("lybm");
        List<Map<String, Object>> rows = generateService.listChapters(batchNo, lybm);
        String chapterNos = chapterNo != null && chapterNo >= 1 && chapterNo <= ShReportConstants.CHAPTER_COUNT
                ? String.valueOf(chapterNo) : "";
        List<Map<String, Object>> exportRows = ReportWordBuilder.selectExportChapters(rows, chapterNos);
        if (exportRows.isEmpty()) {
            sink.text("当前没有可导出的章节内容，请先生成后再导出。" + buildStatusReply(batchNo, lybm, reply));
            sink.refresh(batchNo);
            sink.done("ok");
            return;
        }
        String scope = chapterNos.isEmpty() ? "已有章节" : ("《" + ShReportConstants.chapterName(chapterNo) + "》");
        sink.text("开始下载 Word（" + scope + "，未生成或生成中的章节会跳过）。");
        sink.download(batchNo, lybm, chapterNos);
        sink.refresh(batchNo);
        sink.done("ok");
    }

    private void handleQueryKb(String conversationId, JSONObject ctx, JSONObject intent, String userMessage,
                               SseEmitter emitter, Object sseLock) {
        if (knowledgeService == null || !knowledgeService.available()) {
            sendEvent(emitter, sseLock, "text", "调查成果知识库尚未就绪。请先执行 `python ai_flows/import_sh_survey_kb.py` 导入一期报告。");
            sendEvent(emitter, sseLock, "done", "ok");
            return;
        }
        String lymc = firstNonEmpty(intent.getString("wsmc"), ctx.getString("lymc"), ctx.getString("wsmc"));
        // 多轮追问：取最近两轮用户消息并入检索，让「那塔子沟呢」这类指代能接上上文
        List<String> recentMsgs = recentUserMsgs(ctx);
        ShReportKnowledgeService.KbResult kb = knowledgeService.searchForAnswer(userMessage, lymc, recentMsgs);
        if (kb.isEmpty()) {
            sendEvent(emitter, sseLock, "text", "知识库没有检索到相关内容。目前收录的是白龙江水系大崖沟、塔子沟、噶沟里、南峪沟一期成果报告。");
            sendEvent(emitter, sseLock, "done", "ok");
            return;
        }
        try {
            List<ChatMessage> messages = new ArrayList<>();
            messages.add(SystemMessage.from("你是山洪调查成果助手。只根据给定的检索片段回答，不要编造片段中没有的数字或对象。"));
            StringBuilder question = new StringBuilder();
            if (!recentMsgs.isEmpty()) {
                question.append("最近对话（仅用于理解本次追问的指代）：\n");
                for (String m : recentMsgs) {
                    question.append("用户：").append(m).append('\n');
                }
                question.append('\n');
            }
            question.append("用户问题：").append(userMessage).append("\n\n检索片段：\n").append(kb.getContext());
            messages.add(UserMessage.from(question.toString()));
            AIChatParams params = new AIChatParams();
            params.setTemperature(0.2);
            sendEvent(emitter, sseLock, "kb_sources", JSON.toJSONString(kb.getSources()));
            streamLlmTokens(conversationId, ctx, messages, params, "kb", emitter, sseLock);
        } catch (Exception e) {
            log.warn("调查成果知识库问答失败：{}", e.getMessage());
            sendEvent(emitter, sseLock, "kb_sources", JSON.toJSONString(kb.getSources()));
            sendEvent(emitter, sseLock, "text", "检索到以下片段：\n\n" + kb.getContext() + "\n\n" + buildSourcesText(kb.getSources()));
        }
        sendEvent(emitter, sseLock, "done", "ok");
    }

    /** 会话历史里最近的两条用户消息（去掉「用户：」前缀），用于知识库问答的追问指代 */
    private List<String> recentUserMsgs(JSONObject ctx) {
        List<String> out = new ArrayList<>();
        JSONArray history = ctx.getJSONArray("history");
        if (history == null) {
            return out;
        }
        for (int i = history.size() - 1; i >= 0 && out.size() < 2; i--) {
            String h = history.getString(i);
            if (h != null && h.startsWith("用户：")) {
                out.add(0, h.substring("用户：".length()));
            }
        }
        return out;
    }

    /** 来源清单的 Markdown 文本，附在回答正文后 */
    private static String buildSourcesText(List<Map<String, Object>> sources) {
        if (sources == null || sources.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("📎 参考来源（一期调查成果知识库）：\n");
        int i = 1;
        for (Map<String, Object> s : sources) {
            sb.append(i++).append(". ").append(s.get("docName"));
            if (s.get("score") != null) {
                sb.append("（相似度 ").append(s.get("score")).append("）");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private JSONObject parseIntent(String conversationId, JSONObject ctx, String userMessage) {
        String intentPrompt = loadPrompt(intentPromptAppId, "意图解析");
        if (intentPrompt == null) {
            throw new IllegalStateException("未配置意图解析提示词，请在「AI应用管理」中配置「山洪报告助手-意图解析」的提示词");
        }
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(intentPrompt));
        JSONArray history = ctx.getJSONArray("history");
        if (history != null) {
            for (int i = 0; i < history.size(); i++) {
                messages.add(UserMessage.from(history.getString(i)));
            }
        }
        JSONObject status = new JSONObject();
        status.put("batchNo", ctx.getString("batchNo"));
        status.put("wsmc", ctx.getString("wsmc"));
        status.put("lymc", ctx.getString("lymc"));
        List<Map<String, Object>> brief = new ArrayList<>();
        for (Map<String, Object> r : generateService.listChapters(ctx.getString("batchNo"), ctx.getString("lybm"))) {
            Map<String, Object> one = new java.util.HashMap<>();
            one.put("chapter_no", r.get("chapter_no") == null ? r.get("chapterNo") : r.get("chapter_no"));
            one.put("chapter_name", r.get("chapter_name") == null ? r.get("chapterName") : r.get("chapter_name"));
            one.put("status", r.get("status"));
            brief.add(one);
        }
        status.put("chapters", brief);
        messages.add(UserMessage.from("当前报告状态：" + status.toJSONString() + "\n用户消息：" + userMessage));

        // 意图解析要求确定性输出：temperature=0；模型 JSON 非法（枚举/章节号越界等）时携带错误原因重试 1 次
        // 模型选择优先级：会话内用户选择 > 配置 shreport.agent.model-id > 系统默认
        String chosenModelId = resolveModelId(ctx);
        AIChatParams params = new AIChatParams();
        params.setTemperature(0.0);
        String lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            List<ChatMessage> tryMessages = new ArrayList<>(messages);
            if (lastError != null) {
                tryMessages.add(UserMessage.from("你上一次输出无法被解析，原因：" + lastError
                        + "。请重新只输出一个合法 JSON 对象，不要输出其他文字。"));
            }
            try {
                // completionsWithUsage 对 null 模型走系统默认，模型未返回用量时按字符估算
                com.alibaba.fastjson.JSONObject respWithUsage =
                        aiChatHandler.completionsWithUsage(chosenModelId, tryMessages, params);
                recordIntentUsage(conversationId, chosenModelId, respWithUsage);
                String resp = respWithUsage.getString("text");
                return ShReportIntentValidator.validate(JSON.parseObject(extractJson(resp)));
            } catch (Exception e) {
                lastError = e.getMessage();
                log.warn("意图解析第{}次输出非法：{}", attempt + 1, lastError);
            }
        }
        log.warn("意图解析两次均失败，按普通问答处理");
        JSONObject fallback = new JSONObject();
        fallback.put("action", ShReportIntentValidator.ACTION_CHAT);
        return fallback;
    }

    /** 从 AI 应用管理中读取提示词（每次查库，界面改完下一次对话即生效）；未配置返回 null */
    private String loadPrompt(String appId, String label) {
        if (empty(appId) || airagAppMapper == null) {
            log.warn("山洪报告助手{}提示词未配置应用 id", label);
            return null;
        }
        try {
            AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
            if (app == null || empty(app.getPrompt())) {
                log.warn("山洪报告助手{}提示词为空：AI应用 id={}", label, appId);
                return null;
            }
            return app.getPrompt();
        } catch (Exception e) {
            log.error("读取山洪报告助手{}提示词失败 id={}: {}", label, appId, e.getMessage());
            return null;
        }
    }

    /** 意图解析调用的用量入账（解析失败重试的调用同样计入） */
    private void recordIntentUsage(String conversationId, String modelId, com.alibaba.fastjson.JSONObject respWithUsage) {
        if (conversationId == null || conversationId.isEmpty() || respWithUsage == null) {
            return;
        }
        try {
            JSONObject u = new JSONObject();
            u.put("scene", "intent");
            u.put("inputTokens", respWithUsage.getLongValue("inputTokens"));
            u.put("outputTokens", respWithUsage.getLongValue("outputTokens"));
            u.put("estimated", respWithUsage.getBooleanValue("estimated"));
            if (modelId != null && !modelId.isEmpty()) {
                u.put("model", modelId);
            }
            usageTracker.record(conversationId, u);
        } catch (Exception e) {
            log.debug("意图解析用量统计失败：{}", e.getMessage());
        }
    }

    /**
     * 流域点选回执：页面上点击候选流域后回发「确认使用流域：名称|编码」。
     * 这是页面协议不是自然语言，直接解析；自然语言意图全部由模型解析。
     */
    static JSONObject parseWatershedConfirm(String msg) {
        String m = msg == null ? "" : msg.trim();
        Matcher confirm = Pattern.compile("确认(?:使用)?流域[：:]\\s*(.+?)\\|(.+)").matcher(m);
        if (!confirm.find()) {
            return null;
        }
        JSONObject o = new JSONObject();
        o.put("action", "CHAT");
        o.put("confirmLymc", confirm.group(1).trim());
        o.put("confirmLybm", confirm.group(2).trim());
        o.put("wsmc", confirm.group(1).trim());
        o.put("reply", "已选择流域：" + confirm.group(1).trim());
        return o;
    }

    public String buildStatusReply(String batchNo, String lybm, String modelReply) {
        return buildStatusReply(batchNo, lybm, null, modelReply);
    }

    public String buildStatusReply(String batchNo, String lybm, String reportId, String modelReply) {
        if (batchNo == null || batchNo.isBlank()) {
            // 新会话还没绑批次就问进度（快捷指令「查看当前进度」任何时候都可点），给引导而不是空括号
            return reportId != null && !reportId.isBlank()
                    ? "还没有开始生成报告。请先上传资料，然后说「根据上传资料生成报告」。"
                    : "还没有开始生成报告。请先在顶部选择流域，然后说「生成整份报告」，或点对话区的快捷指令「生成整份报告」。";
        }
        List<Map<String, Object>> rows = generateService.listChapters(batchNo, lybm, reportId);
        if (rows.isEmpty()) {
            return "当前批次（" + batchNo + "）还没有生成任何章节。你可以说「生成整份报告」开始。";
        }
        StringBuilder sb = new StringBuilder("当前批次（" + batchNo + "）章节状态：\n\n");
        for (Map<String, Object> r : rows) {
            // Markdown 无序列表：聊天气泡按 Markdown 渲染，单换行会被折叠，必须用列表语法
            sb.append("- ").append(r.get("chapter_name") == null ? r.get("chapterName") : r.get("chapter_name"))
                    .append("：").append(r.get("status")).append('\n');
        }
        if (modelReply != null && !modelReply.isEmpty()) {
            sb.append('\n').append(modelReply);
        }
        return sb.toString();
    }

    private void appendHistory(JSONObject ctx, String conversationId, String userMessage, String intentJson) {
        JSONArray history = ctx.getJSONArray("history");
        if (history == null) {
            history = new JSONArray();
            ctx.put("history", history);
        }
        history.add("用户：" + userMessage);
        history.add("解析结果：" + intentJson);
        trimHistory(history);
        sessionStore.save(conversationId, ctx);
    }

    private void sendWatershed(ReportEventSink sink, JSONObject ctx) {
        String lybm = ctx.getString("lybm");
        String lymc = ctx.getString("lymc");
        if (!empty(lybm)) {
            sink.watershed(lybm, lymc, ctx.getString("batchNo"));
        }
    }

    private static String extractJson(String resp) {
        if (resp == null) {
            return "{}";
        }
        int s = resp.indexOf('{');
        int e = resp.lastIndexOf('}');
        if (s >= 0 && e > s) {
            return resp.substring(s, e + 1);
        }
        return "{}";
    }

    /**
     * 闲聊/咨询：按 token 推 delta，让对话框边生成边显示。
     * 本轮的提问和回答按“用户：/助手：”成对写入会话上下文，后续追问能接上一轮；意图解析结果不带入问答。
     */
    private void streamChatReply(String conversationId, JSONObject ctx, String userMessage,
                                 SseEmitter emitter, Object sseLock) {
        appendChatUserTurn(ctx, conversationId, userMessage);
        List<ChatMessage> messages = new ArrayList<>();
        String chatPrompt = loadPrompt(chatPromptAppId, "问答");
        if (chatPrompt != null) {
            messages.add(SystemMessage.from(chatPrompt));
        }
        JSONArray history = ctx.getJSONArray("history");
        int from = Math.max(0, history.size() - 1 - (CHAT_HISTORY_WINDOW - 1));
        for (int i = from; i < history.size() - 1; i++) {
            String line = history.getString(i);
            if (line == null || line.startsWith("解析结果：")) {
                continue;
            }
            if (line.startsWith("助手：")) {
                messages.add(AiMessage.from(line.substring(3)));
            } else {
                messages.add(UserMessage.from(line.startsWith("用户：") ? line.substring(3) : line));
            }
        }
        StringBuilder user = new StringBuilder();
        if (!empty(ctx.getString("lymc"))) {
            user.append("当前流域：").append(ctx.getString("lymc")).append('\n');
        }
        user.append(userMessage == null ? "" : userMessage);
        messages.add(UserMessage.from(user.toString()));
        AIChatParams params = new AIChatParams();
        params.setTemperature(0.5);
        // 数据问答由模型调用 MCP 工具（shreport_describe_tables / shreport_query_data）完成，不再走后端固定白名单 SQL
        List<String> pluginIds = new ArrayList<>();
        if (!empty(mcpPluginIds)) {
            for (String id : mcpPluginIds.split(",")) {
                if (id != null && !id.trim().isEmpty()) {
                    pluginIds.add(id.trim());
                }
            }
        }
        if (!pluginIds.isEmpty()) {
            params.setPluginIds(pluginIds);
        }
        streamLlmTokens(conversationId, ctx, messages, params, "chat", emitter, sseLock,
                reply -> appendChatAssistantTurn(ctx, conversationId, reply));
    }

    /** 问答轮的用户提问写入上下文：在生成回答之前写入，保证与助手回答的先后顺序 */
    private void appendChatUserTurn(JSONObject ctx, String conversationId, String userMessage) {
        synchronized (ctx) {
            chatHistory(ctx).add("用户：" + (userMessage == null ? "" : userMessage));
            trimHistory(ctx.getJSONArray("history"));
            sessionStore.save(conversationId, ctx);
        }
    }

    /** 问答轮的助手回答写入上下文：流式结束后才有完整正文，截断避免撑大后续请求 */
    private void appendChatAssistantTurn(JSONObject ctx, String conversationId, String reply) {
        if (reply == null || reply.isBlank()) {
            return;
        }
        synchronized (ctx) {
            String text = reply.trim();
            if (text.length() > CHAT_REPLY_HISTORY_LIMIT) {
                text = text.substring(0, CHAT_REPLY_HISTORY_LIMIT) + "…";
            }
            chatHistory(ctx).add("助手：" + text);
            trimHistory(ctx.getJSONArray("history"));
            sessionStore.save(conversationId, ctx);
        }
    }

    private JSONArray chatHistory(JSONObject ctx) {
        JSONArray history = ctx.getJSONArray("history");
        if (history == null) {
            history = new JSONArray();
            ctx.put("history", history);
        }
        return history;
    }

    /** 会话上下文按条数裁剪（问答轮会同时占用“用户/助手”两条） */
    private void trimHistory(JSONArray history) {
        while (history.size() > HISTORY_LIMIT) {
            history.remove(0);
        }
    }

    /**
     * 把大模型 TokenStream 逐段推成 SSE delta；阻塞到结束，供当前请求线程写完再 done。
     * 思考强度（会话 ctx.thought）：off 关闭（推理内容丢弃，默认）；low/medium/high 以 SSE thinking
     * 事件推送推理过程，high 档额外注入系统提示引导更充分的推理。
     */
    private void streamLlmTokens(String conversationId, JSONObject ctx, List<ChatMessage> messages,
                                 AIChatParams params, String scene, SseEmitter emitter, Object sseLock) {
        streamLlmTokens(conversationId, ctx, messages, params, scene, emitter, sseLock, null);
    }

    /** onCompleteReply：流式正常结束时拿到完整正文（可为 null），用于把回答写回会话上下文 */
    private void streamLlmTokens(String conversationId, JSONObject ctx, List<ChatMessage> messages,
                                 AIChatParams params, String scene, SseEmitter emitter, Object sseLock,
                                 java.util.function.Consumer<String> onCompleteReply) {
        String modelId = resolveModelId(ctx);
        String thought = normalizeThought(ctx == null ? null : ctx.getString("thought"));
        boolean showThinking = !"off".equals(thought);
        params.setNoThinking(!showThinking);
        if ("high".equals(thought)) {
            String deepPrompt = loadPrompt(deepThinkPromptAppId, "深度思考");
            if (deepPrompt != null && !deepPrompt.isBlank()) {
                List<ChatMessage> hinted = new ArrayList<>(messages.size() + 1);
                hinted.add(SystemMessage.from(deepPrompt));
                hinted.addAll(messages);
                messages = hinted;
            }
        }
        TokenStream stream;
        try {
            stream = empty(modelId)
                    ? aiChatHandler.chatByDefaultModel(messages, params)
                    : aiChatHandler.chat(modelId, messages, params);
        } catch (Exception e) {
            log.warn("开启流式对话失败 scene={}：{}", scene, e.getMessage());
            closeMcpQuietly(params);
            sendEvent(emitter, sseLock, "text", "模型调用失败：" + e.getMessage());
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean thinking = new AtomicBoolean(false);
        AtomicBoolean anyDelta = new AtomicBoolean(false);
        LiveChat live = liveChats.get(conversationId);
        if (live != null) {
            live.streamLatch = done;
        }
        if (stopped(conversationId, live)) {
            closeMcpQuietly(params);
            sendEvent(emitter, sseLock, "text", "已停止。");
            return;
        }
        stream.onPartialResponse(token -> {
                    if (stopped(conversationId, live)) {
                        done.countDown();
                        return;
                    }
                    if (token == null || token.isEmpty()) {
                        return;
                    }
                    if ("<think>".equals(token)) {
                        thinking.set(true);
                        return;
                    }
                    if ("</think>".equals(token)) {
                        thinking.set(false);
                        return;
                    }
                    if (thinking.get()) {
                        // 推理过程：思考深度开启时以 thinking 事件透传，前端折叠展示；关闭时丢弃
                        if (showThinking) {
                            sendEvent(emitter, sseLock, "thinking", token);
                        }
                        return;
                    }
                    anyDelta.set(true);
                    sendEvent(emitter, sseLock, "delta", token);
                })
                .onCompleteResponse((ChatResponse response) -> {
                    try {
                        recordStreamUsage(conversationId, modelId, scene, response);
                        if (onCompleteReply != null && response != null && response.aiMessage() != null) {
                            onCompleteReply.accept(response.aiMessage().text());
                        }
                    } finally {
                        done.countDown();
                    }
                })
                .onToolExecuted(toolExecution -> {
                    log.info("山洪报告助手工具调用完成 scene={} tool={} resultLen={}", scene,
                            toolExecution.request() == null ? "" : toolExecution.request().name(),
                            toolExecution.result() == null ? 0 : toolExecution.result().length());
                })
                .onError(err -> {
                    log.warn("流式对话失败 scene={}：{}", scene, err.getMessage());
                    if (!anyDelta.get()) {
                        sendEvent(emitter, sseLock, "text", "模型回复失败：" + err.getMessage());
                    }
                    done.countDown();
                })
                .start();
        try {
            if (!done.await(3, TimeUnit.MINUTES)) {
                log.warn("流式对话超时 scene={} conv={}", scene, conversationId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            closeMcpQuietly(params);
        }
    }

    /** MCP 客户端连接在每轮流式对话结束后关闭，避免连接泄漏 */
    private static void closeMcpQuietly(AIChatParams params) {
        try {
            if (params != null) {
                params.closeMcpConnections();
            }
        } catch (Exception ignore) {
        }
    }

    private void recordStreamUsage(String conversationId, String modelId, String scene, ChatResponse response) {
        if (conversationId == null || conversationId.isEmpty() || response == null) {
            return;
        }
        TokenUsage usage = response.tokenUsage();
        if (usage == null) {
            return;
        }
        try {
            JSONObject u = new JSONObject();
            u.put("scene", scene);
            u.put("inputTokens", usage.inputTokenCount() == null ? 0 : usage.inputTokenCount());
            u.put("outputTokens", usage.outputTokenCount() == null ? 0 : usage.outputTokenCount());
            if (modelId != null && !modelId.isEmpty()) {
                u.put("model", modelId);
            }
            usageTracker.record(conversationId, u);
        } catch (Exception e) {
            log.debug("流式用量统计失败：{}", e.getMessage());
        }
    }

    /** 旧链路命名 SSE 事件适配器 */
    private ReportEventSink legacySink(SseEmitter emitter, Object sseLock) {
        Runnable ping = () -> {
            synchronized (sseLock) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (Exception ignore) {
                }
            }
        };
        return new org.jeecg.modules.airag.shreport.component.SseReportEventSink(
                (event, data) -> sendEvent(emitter, sseLock, event, data), ping);
    }

    private void sendEvent(SseEmitter emitter, Object lock, String event, Object data) {
        LiveChat live = sourceIndex.get(emitter);
        String payload = data == null ? "" : String.valueOf(data);
        boolean recorded = live != null && !"usage".equals(event) && !"graph".equals(event);
        if (recorded) {
            // 对话轮事件：写入重放缓存并广播到所有接入端（原始连接 + 断线重连）
            synchronized (live.sinkLock) {
                if (!live.completed) {
                    live.history.add(new Object[]{event, payload});
                }
                for (SseEmitter sink : new ArrayList<>(live.sinks)) {
                    safeSend(sink, event, payload, live);
                }
            }
        } else {
            synchronized (lock) {
                try {
                    // 多行用多条 data: 行，前端按 \n 拼回；不能压成空格，否则 Markdown/流式 token 会丢换行
                    SseEmitter.SseEventBuilder builder = SseEmitter.event().name(event);
                    String[] lines = payload.split("\n", -1);
                    for (String line : lines) {
                        builder.data(line.replace("\r", ""));
                    }
                    emitter.send(builder);
                } catch (Exception e) {
                    log.warn("SSE 推送失败（客户端可能已断开）：{}", e.getMessage());
                }
            }
        }
        recordTurnEvent(emitter, event, data);
    }

    /** 向单个接入端推事件；发送失败（客户端已断开）时把它从接入端列表移除 */
    private void safeSend(SseEmitter sink, String event, String payload, LiveChat live) {
        try {
            // 多行用多条 data: 行，前端按 \n 拼回；不能压成空格，否则 Markdown/流式 token 会丢换行
            SseEmitter.SseEventBuilder builder = SseEmitter.event().name(event);
            String[] lines = payload.split("\n", -1);
            for (String line : lines) {
                builder.data(line.replace("\r", ""));
            }
            sink.send(builder);
        } catch (Exception e) {
            live.sinks.remove(sink);
        }
    }

    /** 对话轮结束（原始连接 complete）时关闭全部重连接入端；历史缓存保留供迟到的重连补拉 */
    private void finishSinks(LiveChat live) {
        synchronized (live.sinkLock) {
            live.completed = true;
            for (SseEmitter sink : new ArrayList<>(live.sinks)) {
                try {
                    sink.complete();
                } catch (Exception ignore) {
                }
            }
            live.sinks.clear();
        }
    }

    /** 断线重连：按 requestId 找回对话轮，按序补发缓存事件后继续实时推送；轮次不存在时发 done 让前端清理重连标记 */
    public SseEmitter reconnect(String requestId) {
        SseEmitter emitter = new SseEmitter(1800_000L);
        LiveChat live = requestId == null || requestId.isEmpty() ? null : liveByRequestId.get(requestId);
        if (live == null) {
            try {
                emitter.send(SseEmitter.event().name("done").data("gone"));
            } catch (Exception ignore) {
            }
            try {
                emitter.complete();
            } catch (Exception ignore) {
            }
            return emitter;
        }
        synchronized (live.sinkLock) {
            for (Object[] ev : live.history) {
                safeSend(emitter, (String) ev[0], (String) ev[1], live);
            }
            if (!live.completed) {
                live.sinks.add(emitter);
            }
        }
        emitter.onCompletion(() -> {
            synchronized (live.sinkLock) {
                live.sinks.remove(emitter);
            }
        });
        emitter.onTimeout(() -> {
            synchronized (live.sinkLock) {
                live.sinks.remove(emitter);
            }
        });
        return emitter;
    }

    /** 对话内容服务端落库（对齐通用 AI 助手：后端是消息的唯一写入方，客户端推送仅作补充） */
    private void recordTurnEvent(SseEmitter emitter, String event, Object data) {
        TurnRecorder rec;
        synchronized (turnRecorders) {
            rec = turnRecorders.get(emitter);
        }
        if (rec == null) {
            return;
        }
        if ("text".equals(event) || "delta".equals(event) || "choose".equals(event)) {
            rec.append(event, data == null ? "" : String.valueOf(data));
        }
        if ("done".equals(event)) {
            turnRecorders.remove(emitter);
            saveTurn(rec);
        }
    }

    /** 把本轮「用户消息 + 助手回复」并集写入服务端会话；失败只记日志，不影响对话 */
    private void saveTurn(TurnRecorder rec) {
        try {
            if (rec.userKey == null || rec.userKey.isEmpty()) {
                return;
            }
            // 用户在生成过程中删掉了会话（或直接在库里删了）：这一轮不能再把会话写回去
            if (sessionStore.isSessionDeleted(rec.userKey, rec.conversationId)) {
                log.info("会话已删除，跳过本轮落库 conv={}", rec.conversationId);
                return;
            }
            JSONArray msgs = new JSONArray();
            long now = System.currentTimeMillis();
            if (rec.userMessage != null && !rec.userMessage.isEmpty()) {
                JSONObject u = new JSONObject(true);
                u.put("role", "user");
                u.put("content", rec.userMessage);
                u.put("time", rec.startTs);
                msgs.add(u);
            }
            for (StringBuilder seg : rec.segments) {
                String text = seg.toString();
                if (!text.trim().isEmpty()) {
                    JSONObject a = new JSONObject(true);
                    a.put("role", "assistant");
                    a.put("content", text);
                    a.put("time", now);
                    msgs.add(a);
                }
            }
            if (msgs.isEmpty()) {
                return;
            }
            JSONObject session = new JSONObject(true);
            session.put("conversationId", rec.conversationId);
            session.put("messages", msgs);
            session.put("updateTime", now);
            agentSessionDao.save(rec.userKey, session);
        } catch (Exception e) {
            log.warn("对话消息服务端落库失败 conv={}: {}", rec.conversationId, e.getMessage());
        }
    }

    /** 与 ShReportAgentController.currentUserKey 同一用户维度：登录名，取不到降级 sessionId */
    private String requestUserKey() {
        try {
            String username = JwtUtil.getUserNameByToken(SpringContextUtils.getHttpServletRequest());
            if (username != null && !username.isEmpty()) {
                return username;
            }
            return SpringContextUtils.getHttpServletRequest().getSession().getId();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean empty(String s) {
        return s == null || s.isEmpty();
    }

    private static String firstNonEmpty(String a, String b) {
        return empty(a) ? b : a;
    }

    private static String firstNonEmpty(String a, String b, String c) {
        return firstNonEmpty(firstNonEmpty(a, b), c);
    }
}
