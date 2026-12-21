package org.jeecg.modules.airag.app.service.impl;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.service.tool.ToolExecutor;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.tika.parser.AutoDetectParser;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.constant.SymbolConstant;
import org.jeecg.common.exception.JeecgBootBizTipException;
import org.jeecg.common.exception.JeecgBootException;
import java.nio.file.Paths;
import org.jeecg.common.system.api.ISysBaseAPI;
import org.jeecg.common.system.util.JwtUtil;
import org.jeecg.common.util.*;
import org.jeecg.common.util.filter.SsrfFileTypeFilter;
import org.jeecg.config.AiChatConfig;
import org.jeecg.config.AiRagConfigBean;
import org.jeecg.config.JeecgBaseConfig;
import org.jeecg.config.vo.Path;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.consts.Prompts;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.enums.ImageSizeEnum;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.app.service.GeneralAgentAppService;
import org.jeecg.modules.airag.app.service.IAiragChatService;
import org.jeecg.modules.airag.app.service.IAiragVariableService;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionCodec;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionStore;
import org.jeecg.modules.airag.app.vo.*;
import org.jeecg.modules.airag.common.consts.AiragConsts;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.jeecg.modules.airag.common.utils.AiragLocalCache;
import org.jeecg.modules.airag.common.vo.LlmPlugin;
import org.jeecg.modules.airag.common.vo.MessageHistory;
import org.jeecg.modules.airag.common.vo.event.EventData;
import org.jeecg.modules.airag.common.vo.event.EventFlowData;
import org.jeecg.modules.airag.common.vo.event.EventMessageData;
import org.jeecg.modules.airag.flow.context.JeecgFlowContext;
import org.jeecg.modules.airag.flow.consts.FlowConsts;
import org.jeecg.modules.airag.flow.entity.AiragFlow;
import org.jeecg.modules.airag.flow.helper.JeecgTagHelper;
import org.jeecg.modules.airag.flow.service.IAiragFlowService;
import org.jeecg.modules.airag.flow.vo.api.FlowRunParams;
import org.jeecg.modules.airag.flow.vo.tool.ToolExecutionVo;
import org.jeecg.modules.airag.llm.consts.FlowPluginContent;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.document.TikaDocumentParser;
import org.jeecg.modules.airag.llm.entity.AiragKnowledgeDoc;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.flow.handler.BraveSearchToolBuilder;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.llm.handler.JeecgToolsProvider;
import org.jeecg.modules.airag.llm.mapper.AiragModelMapper;
import org.jeecg.modules.airag.llm.service.IAiragFlowPluginService;
import org.jeecg.modules.airag.llm.service.IAiragKnowledgeDocService;
import org.jeecg.modules.airag.llm.service.IAiragKnowledgeService;
import org.jeecg.modules.airag.shreport.agent.GeneralAgentToolSupport;
import org.jeecg.modules.airag.shreport.service.ShReportKnowledgeService;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.router.service.AgentRouterService;
import org.jeecg.modules.airag.router.service.ClarifyService;
import org.jeecg.modules.airag.router.service.RouteLogService;
import org.jeecg.modules.airag.router.service.RouteToolExecutor;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.BoundValueOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import com.baomidou.mybatisplus.core.toolkit.CollectionUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;


/**
 * AI助手聊天Service
 *
 * @author chenrui
 * @date 2024/1/26 20:07
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AiragChatServiceImpl implements IAiragChatService {

    private final ImageGenerationToolBuilder imageGenerationToolBuilder;
    private final ImageGenerationContentAssembler imageGenerationContentAssembler;

    @Autowired
    IAIChatHandler aiChatHandler;

    @Autowired
    RedisTemplate redisTemplate;

    @Autowired
    AiragAppMapper airagAppMapper;

    @Autowired
    IAiragFlowService airagFlowService;

    @Autowired
    private ISysBaseAPI sysBaseApi;
    @Autowired
    private RedisUtil redisUtil;

    @Autowired
    JeecgToolsProvider jeecgToolsProvider;

    //update-begin---author:zcode---date:20261219---for:【通用智能体】系统默认助手使用被标记为“通用智能体”的AI应用-----------
    @Autowired
    GeneralAgentAppService generalAgentAppService;
    //update-end---author:zcode---date:20261219---for:【通用智能体】系统默认助手使用被标记为“通用智能体”的AI应用-----------

    //update-begin---author:zcode---date:20261219---for:【通用智能体】分层意图路由接入-----------
    @Autowired(required = false)
    private AgentRouterService agentRouterService;

    @Autowired(required = false)
    private AgentRouterProperties agentRouterProperties;

    @Autowired(required = false)
    private ClarifyService clarifyService;

    @Autowired(required = false)
    private RouteToolExecutor routeToolExecutor;
    //update-end---author:zcode---date:20261219---for:【通用智能体】分层意图路由接入-----------

    @Autowired
    AiragModelMapper airagModelMapper;
    
    @Autowired
    IAiragFlowPluginService airagFlowPluginService;
    
    @Autowired
    IAiragKnowledgeService airagKnowledgeService;
    
    @Autowired
    IAiragVariableService airagVariableService;
    
    @Autowired
    JeecgBaseConfig jeecgBaseConfig;
    
    @Autowired
    AiChatConfig aiChatConfig;

    @Autowired
    AiRagConfigBean aiRagConfigBean;

    @Autowired(required = false)
    private ShReportKnowledgeService shReportKnowledgeService;

    //update-begin---author:zcode---date:20261219---for:【对话融合】统一 Redis 会话存储与报告路由执行器-----------
    @Autowired
    private UnifiedChatSessionStore unifiedChatSessionStore;

    @Autowired(required = false)
    private org.jeecg.modules.airag.app.service.UnifiedChatSessionMigrationService chatSessionMigrationService;

    @Autowired(required = false)
    private org.jeecg.modules.airag.router.service.ShReportRouteExecutor shReportRouteExecutor;

    @Value("${airag.chat.deep-think-prompt-id:2099990000000000109}")
    private String deepThinkPromptAppId;
    //update-end---author:zcode---date:20261219---for:【对话融合】统一 Redis 会话存储与报告路由执行器-----------

    @Value("${airag.chat.session-ttl-days:7}")
    private long chatSessionTtlDays;

    //update-begin---author:zcode---date:20261004---for:【图像识别】会话双写PG持久化（Redis丢失后可恢复）-----------
    @Autowired
    private ImgRecChatSessionPgStore imgRecChatSessionPgStore;
    //update-end---author:zcode---date:20261004---for:【图像识别】会话双写PG持久化（Redis丢失后可恢复）-----------

    /**
     * 重新接收消息
     */
    private static final ExecutorService SSE_THREAD_POOL = Executors.newFixedThreadPool(10); // 最大10个线程

    @Override
    public SseEmitter send(ChatSendParams chatSendParams) {
        AssertUtils.assertNotEmpty("参数异常", chatSendParams);
        String userMessage = chatSendParams.getContent();
        AssertUtils.assertNotEmpty("至少发送一条消息", userMessage);

        // 获取会话信息
        String conversationId = chatSendParams.getConversationId();
        String topicId = oConvertUtils.getString(chatSendParams.getTopicId(), UUIDGenerator.generate());
        // 获取app信息
        AiragApp app = null;
        if (oConvertUtils.isNotEmpty(chatSendParams.getAppId())) {
            app = airagAppMapper.getByIdIgnoreTenant(chatSendParams.getAppId());
        }
        //update-begin---author:zcode---date:20261219---for:【通用智能体】系统默认助手使用被标记为“通用智能体”的AI应用-----------
        // 未指定应用、或指定的是内置默认助手时，改用通用智能体应用（提示词、模型在应用里配置）；没有配置则维持原来的默认助手
        if (isDefaultAssistantRequest(chatSendParams)) {
            AiragApp generalAgent = generalAgentAppService.resolve();
            if (generalAgent != null) {
                app = generalAgent;
            }
        }
        //update-end---author:zcode---date:20261219---for:【通用智能体】系统默认助手使用被标记为“通用智能体”的AI应用-----------
        //update-begin---author:scott ---date:20260721  for：【issues/9787】AI聊天匿名接口安全加固：匿名必须指定已发布应用+分享令牌，禁止回退默认应用-----------
        // 匿名访问校验：必须指定已发布的应用并携带分享令牌，禁止回退默认应用（issues/9787）
        checkAnonymousShareAccess(app, oConvertUtils.isNotEmpty(chatSendParams.getAppId()), chatSendParams.getShareToken());
        //update-end---author:scott ---date:20260721  for：【issues/9787】AI聊天匿名接口安全加固：匿名必须指定已发布应用+分享令牌，禁止回退默认应用-----------
        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        ChatConversation chatConversation = getOrCreateChatConversation(app, conversationId, chatSendParams.getSessionType());
        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        // 更新标题
        if (oConvertUtils.isEmpty(chatConversation.getTitle())) {
            int maxLength = AiAppConsts.CONVERSATION_MAX_TITLE_LENGTH;
            chatConversation.setTitle(userMessage.length() > maxLength ? userMessage.substring(0, maxLength) : userMessage);
        }
        //update-begin---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        // 保存工作流入参配置（如果有）
        if (oConvertUtils.isObjectNotEmpty(chatSendParams.getFlowInputs())) {
            chatConversation.setFlowInputs(chatSendParams.getFlowInputs());
        }
        //update-end---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        //是否保存会话
        if(null != chatSendParams.getIzSaveSession()){
            chatConversation.setIzSaveSession(chatSendParams.getIzSaveSession());
        }
        //update-begin---author:zcode---date:20261219---for:【对话融合】思考模式/模型选择写入统一会话-----------
        JSONObject sessionJson = chatConversation.getSessionJson();
        if (sessionJson != null) {
            // 新一轮对话：runId+1 并清除上一轮停止标记（报告长任务取消后重新发起不被误判为已取消）
            long nextRunId = sessionJson.getLongValue("runId") + 1;
            sessionJson.put("runId", nextRunId);
            sessionJson.put("cancelled", false);
            // 继续已归档会话：自动恢复到主会话列表（与原报告助手行为一致）
            if (Boolean.TRUE.equals(sessionJson.getBoolean("archived"))) {
                sessionJson.put("archived", false);
                chatConversation.setArchived(false);
            }
            JSONObject rc = sessionJson.getJSONObject("reportContext");
            if (rc != null) {
                rc.put("runId", nextRunId);
                rc.put("cancelled", false);
            }
            String thought = resolveThoughtLevel(chatSendParams, sessionJson);
            chatConversation.setThoughtLevel(thought);
            sessionJson.put("thoughtLevel", thought);
            if (chatSendParams.getModelId() != null) {
                String modelId = chatSendParams.getModelId().trim();
                sessionJson.put("modelId", modelId);
                chatConversation.setModelId(modelId);
                if (oConvertUtils.isNotEmpty(modelId)) {
                    try {
                        AiragModel model = airagModelMapper.getByIdIgnoreTenant(modelId);
                        String label = model == null ? null : model.getName();
                        sessionJson.put("modelLabel", oConvertUtils.getString(label, ""));
                        chatConversation.setModelLabel(label);
                    } catch (Exception ignore) {
                    }
                } else {
                    sessionJson.put("modelLabel", "");
                }
            }
        }
        //update-end---author:zcode---date:20261219---for:【对话融合】思考模式/模型选择写入统一会话-----------
        // 保存变量
        saveVariables(app);
        // 发送消息
        return doChat(chatConversation, topicId, chatSendParams);
    }

    @Override
    public SseEmitter debugApp(AppDebugParams appDebugParams) {
        AssertUtils.assertNotEmpty("参数异常", appDebugParams);
        String userMessage = appDebugParams.getContent();
        AssertUtils.assertNotEmpty("至少发送一条消息", userMessage);
        AssertUtils.assertNotEmpty("应用信息不能为空", appDebugParams.getApp());
        // 获取会话信息
        String topicId = oConvertUtils.getString(appDebugParams.getTopicId(), UUIDGenerator.generate());
        AiragApp app = appDebugParams.getApp();
		//update-begin---author:scott ---date:20260811  for：【LHZP-1619】应用预览与流程调试共用真实应用变量-----------
		app.setId(resolveDebugAppId(app.getId()));
		saveVariables(app);
		//update-end---author:scott ---date:20260811  for：【LHZP-1619】应用预览与流程调试共用真实应用变量-----------
        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        ChatConversation chatConversation = getOrCreateChatConversation(app, topicId, "");
        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        //update-begin---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        // 保存工作流入参配置（如果有）
        if (oConvertUtils.isObjectNotEmpty(appDebugParams.getFlowInputs())) {
            chatConversation.setFlowInputs(appDebugParams.getFlowInputs());
        }
        //update-end---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        // 发送消息
        SseEmitter emitter = doChat(chatConversation, topicId, appDebugParams);
        //保存会话
        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        saveChatConversation(chatConversation, true, null, "");
        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        return emitter;
    }

	/**
	 * 已保存应用调试时保留真实应用id，未保存应用使用调试应用id。
	 *
	 * @author scott
	 * @since 2026-08-11 【LHZP-1619】应用预览与流程调试共用真实应用变量
	 */
	static String resolveDebugAppId(String appId) {
		return oConvertUtils.isEmpty(appId) ? AiAppConsts.DEBUG_APP_ID : appId;
	}

    @Override
    public Result<?> stop(String requestId) {
        AssertUtils.assertNotEmpty("requestId不能为空", requestId);
        // 报告长任务停止：联动取消报告生成（并发/章节状态/会话 cancelled）
        if (shReportRouteExecutor != null) {
            try {
                shReportRouteExecutor.cancelByRequestId(requestId);
            } catch (Exception e) {
                log.warn("[AI-CHAT]停止报告任务失败 requestId={}: {}", requestId, e.getMessage());
            }
        }
        // 设置流程上下文的停止标志，通知正在执行的LLM节点停止输出
        JeecgFlowContext flowContext = AiragLocalCache.get(AiragConsts.CACHE_TYPE_FLOW_CONTEXT, requestId);
        if (flowContext != null) {
            flowContext.setStopped(true);
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_FLOW_CONTEXT, requestId);
            log.info("[AI-CHAT]已设置流程停止标志, requestId:{}", requestId);
        }
        // 从缓存中获取对应的SseEmitter
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        if (emitter != null) {
            closeSSE(emitter, new EventData(requestId, null, EventData.EVENT_MESSAGE_END));
            return Result.ok("会话已成功终止");
        } else {
            return Result.error("未找到对应的会话");
        }
    }

    /**
     * 关闭sse
     *
     * @param emitter
     * @param eventData
     * @throws IOException
     * @author chenrui
     * @date 2025/2/27 15:56
     */
    private static void closeSSE(SseEmitter emitter, EventData eventData) {
        AssertUtils.assertNotEmpty("请求id不能为空", eventData);
        if (null == emitter) {
            log.warn("会话已关闭");
            return;
        }
        try {
            // 发送完成事件
            emitter.send(SseEmitter.event().data(eventData));
        } catch (Exception e) {
            if(!e.getMessage().contains("ResponseBodyEmitter has already completed")){
                log.error("终止会话时发生错误", e);
            }
            try {
                // 防止异常冒泡
                emitter.completeWithError(e);
            } catch (Exception ignore) {}
        } finally {
            // 从缓存中移除emitter
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE, eventData.getRequestId());
            // 关闭emitter
            try {
                emitter.complete();
            } catch (Exception ignore) {}
        }
    }

    @Override
    public Result<?> getConversations(String appId) {
        if (oConvertUtils.isEmpty(appId)) {
            appId = AiAppConsts.DEFAULT_APP_ID;
        }
        //update-begin---author:zcode---date:20261219---for:【通用智能体】通用智能体沿用原默认助手的历史会话-----------
        // 通用智能体由内置默认助手升级而来，历史会话里记录的应用 id 仍是 default，这里一并列出，原历史不丢
        boolean generalAgentRequested = false;
        if (oConvertUtils.isNotEmpty(appId) && !AiAppConsts.DEFAULT_APP_ID.equals(appId)) {
            AiragApp generalAgent = generalAgentAppService.resolve();
            generalAgentRequested = generalAgent != null && appId.equals(generalAgent.getId());
        }
        final boolean includeLegacyDefault = generalAgentRequested;
        final String filterAppId = appId;
        //update-end---author:zcode---date:20261219---for:【通用智能体】通用智能体沿用原默认助手的历史会话-----------
        String user = currentChatUserKey();
        if (chatSessionMigrationService != null && oConvertUtils.isNotEmpty(user)) {
            chatSessionMigrationService.migrateLegacyRedisForUser(user);
        }
        List<JSONObject> sessions = unifiedChatSessionStore.listByUser(user);
        log.info("[AI-CONV] getConversations appId={}, userId={}, sessions={}", filterAppId, user, sessions.size());
        List<ChatConversation> conversations = new ArrayList<>();
        for (JSONObject session : sessions) {
            if (session == null || unifiedChatSessionStore.isDeleted(user, session.getString("conversationId"))) {
                continue;
            }
            String conversationAppId = session.getString("appId");
            if (filterAppId.equals(conversationAppId)
                    || (includeLegacyDefault && AiAppConsts.DEFAULT_APP_ID.equals(conversationAppId))
                    || (generalAgentRequested && AiAppConsts.DEFAULT_APP_ID.equals(conversationAppId))
                    || (oConvertUtils.isEmpty(conversationAppId)
                        && (AiAppConsts.DEFAULT_APP_ID.equals(filterAppId) || generalAgentRequested))) {
                ChatConversation conversation = UnifiedChatSessionCodec.toConversation(session, false);
                if (conversation != null) {
                    conversation.setApp(null);
                    conversation.setMessages(null);
                    conversations.add(conversation);
                }
            }
        }
        conversations.sort((o1, o2) -> {
            Date date1 = o1.getUpdateTime() != null ? o1.getUpdateTime() : o1.getCreateTime();
            Date date2 = o2.getUpdateTime() != null ? o2.getUpdateTime() : o2.getCreateTime();
            if (date1 == null && date2 == null) {
                return 0;
            }
            if (date1 == null) {
                return 1;
            }
            if (date2 == null) {
                return -1;
            }
            return date2.compareTo(date1);
        });
        return Result.ok(conversations);
    }

    @Override
    public Result<?> getMessages(String conversationId, String sessionType) {
        AssertUtils.assertNotEmpty("请先选择会话", conversationId);
        String user = currentChatUserKey();
        JSONObject session = loadUnifiedSession(user, conversationId, sessionType);
        if (oConvertUtils.isObjectEmpty(session)) {
            //update-begin---author:zcode---date:20261004---for:【图像识别】Redis丢失时从PG回灌会话-----------
            if (ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC.equals(sessionType)) {
                ChatConversation restored = restoreImgrecFromPg(user, conversationId, null);
                if (restored != null) {
                    session = restored.getSessionJson();
                }
            }
            //update-end---author:zcode---date:20261004---for:【图像识别】Redis丢失时从PG回灌会话-----------
        }
        if (oConvertUtils.isObjectEmpty(session)) {
            return Result.ok(Collections.emptyList());
        }
        ChatConversation chatConversation = UnifiedChatSessionCodec.toConversation(session, true);
        // 补全应用信息（showToolProcess 与门户 appData）
        AiragApp app = null;
        if (chatConversation.getApp() == null || oConvertUtils.isEmpty(chatConversation.getApp().getId())) {
            String appId = session.getString("appId");
            if (oConvertUtils.isNotEmpty(appId) && !AiAppConsts.DEFAULT_APP_ID.equals(appId)) {
                try {
                    app = airagAppMapper.getByIdIgnoreTenant(appId);
                } catch (Exception ignore) {
                }
            }
        } else {
            app = chatConversation.getApp();
        }
        Map<String, Object> result = new HashMap<>();
        boolean showToolProcess = true;
        if (app != null && oConvertUtils.isNotEmpty(app.getMetadata())) {
            try {
                JSONObject appMetadataJson = JSONObject.parseObject(app.getMetadata());
                if (appMetadataJson != null && "0".equals(appMetadataJson.getString("showToolProcess"))) {
                    showToolProcess = false;
                }
            } catch (Exception ignored) {
            }
        }
        List<MessageHistory> messages = chatConversation.getMessages();
        if (oConvertUtils.isObjectNotEmpty(messages)) {
            Map<String, String> toolDisplayNames = showToolProcess ? getFlowToolDisplayNames(app) : Collections.emptyMap();
            messages = mergeToolMessages(messages, showToolProcess, toolDisplayNames);
        }
        result.put("messages", messages);
        result.put("flowInputs", chatConversation.getFlowInputs());
        if (oConvertUtils.isNotEmpty(sessionType)) {
            result.put("appData", app != null ? app : chatConversation.getApp());
        }
        // 统一会话扩展字段：会话级思考强度/模型/报告上下文/用量（旧前端忽略即可）
        result.put("thoughtLevel", normalizeThoughtLevel(session.getString("thoughtLevel")));
        result.put("modelId", oConvertUtils.getString(session.getString("modelId"), ""));
        result.put("modelLabel", oConvertUtils.getString(session.getString("modelLabel"), ""));
        result.put("usage", session.getJSONObject("usage"));
        JSONObject rc = session.getJSONObject("reportContext");
        if (rc != null && !rc.isEmpty()) {
            result.put("reportContext", rc);
        }
        JSONObject flags = session.getJSONObject("reportFlags");
        if (flags != null) {
            result.put("hasReport", Boolean.TRUE.equals(flags.getBoolean("hasReport")));
            result.put("lastReportAction", flags.getString("lastReportAction"));
        }
        result.put("title", session.getString("title"));
        return Result.ok(result);
    }

    /**
     * 合并工具调用相关的历史记录，生成带有工具执行标签的AI消息
     *
     * @param histories 历史消息列表
     * @param showToolProcess 是否显示工具调用过程
     * @param toolDisplayNames 工具展示名称
     * @return 合并后的历史消息列表
     */
    private List<MessageHistory> mergeToolMessages(List<MessageHistory> histories, boolean showToolProcess, Map<String, String> toolDisplayNames) {
        List<MessageHistory> mergedMessages = new ArrayList<>();
        if (oConvertUtils.isObjectEmpty(histories)) {
            return mergedMessages;
        }
        // 缓存工具请求，便于后续快速匹配
        Map<String, MessageHistory.ToolExecutionRequestHistory> requestCache = new HashMap<>();
        // 当前正在合并的AI消息
        MessageHistory currentAiMsg = null;
        // 合并AI消息
        BiConsumer<MessageHistory, Object> mergeMsg = (cacheMsg, obj) -> {
            String currContent;
            if (obj instanceof MessageHistory) {
                MessageHistory currMsg = (MessageHistory) obj;
                currContent = currMsg.getContent();
                // 合并图片
                if (CollectionUtils.isNotEmpty(currMsg.getImages())) {
                    List<MessageHistory.ImageHistory> images = CollectionUtils.isEmpty(cacheMsg.getImages()) ? new ArrayList<>() : cacheMsg.getImages();
                    images.addAll(currMsg.getImages());
                    cacheMsg.setImages(images);
                }
                // 合并文件
                if (CollectionUtils.isNotEmpty(currMsg.getFiles())) {
                    List<MessageHistory.FileHistory> files = CollectionUtils.isEmpty(cacheMsg.getImages()) ? new ArrayList<>() : cacheMsg.getFiles();
                    files.addAll(currMsg.getFiles());
                    cacheMsg.setFiles(files);
                }
				if (currMsg.getOutputValues() != null) {
					cacheMsg.setOutputValues(currMsg.getOutputValues());
				}
				if (currMsg.getOutputTypes() != null) {
					cacheMsg.setOutputTypes(currMsg.getOutputTypes());
				}
            } else {
                currContent = obj.toString();
            }
            cacheMsg.setContent(cacheMsg.getContent() + currContent);
        };
        // 遍历所有消息，根据类型的不同做出不同处理
        for (MessageHistory message : histories) {
            // 用户消息原样保留，不参与合并
            if (AiragConsts.MESSAGE_ROLE_USER.equals(message.getRole())) {
                if (currentAiMsg != null) {
                    mergedMessages.add(currentAiMsg);
                    currentAiMsg = null;
                }
                mergedMessages.add(message);
                continue;
            }
            // 从当前AI消息开始向后合并工具调用与连续AI消息
            if (AiragConsts.MESSAGE_ROLE_AI.equals(message.getRole())) {
                if (currentAiMsg == null) {
                    currentAiMsg = MessageHistory.builder()
                            .conversationId(message.getConversationId())
                            .topicId(message.getTopicId())
                            .role(message.getRole())
                            .content("")
                            .images(message.getImages())
                            .files(message.getFiles())
                            .datetime(message.getDatetime())
                            .build();
                }
                mergeMsg.accept(currentAiMsg, message);
                List<MessageHistory.ToolExecutionRequestHistory> toolReqs = message.getToolExecutionRequests();
                if (CollectionUtils.isNotEmpty(toolReqs)) {
                    for (MessageHistory.ToolExecutionRequestHistory request : toolReqs) {
                        if (request != null) {
                            // 使用工具调用id作为唯一键，方便快速匹配结果
                            requestCache.put(request.getId(), request);
                        }
                    }
                }
                continue;
            }
            if (AiragConsts.MESSAGE_ROLE_TOOL.equals(message.getRole())) {
                if (currentAiMsg == null || !showToolProcess) {
                    continue;
                }
                String toolId = message.getContent();
                MessageHistory.ToolExecutionRequestHistory request = requestCache.get(toolId);
                if (request == null) {
                    continue;
                }
                String toolResult = message.getToolExecutionResult();
                ToolExecutionVo vo = ToolExecutionVo.build(toolId, request.getName(), request.getArguments(), toolResult);
                fillToolDisplayName(vo, toolDisplayNames);
                String execTag = JeecgTagHelper.createTag(JeecgTagHelper.TAG_JEECG_TOOL_EXEC, JSON.toJSONString(vo));
                mergeMsg.accept(currentAiMsg, execTag);
            }
        }
        // 避免最后一条消息没有放入列表
        if (currentAiMsg != null) {
            mergedMessages.add(currentAiMsg);
        }
        return mergedMessages;
    }

    /**
     * 获取应用流程工具的展示名称
     *
     * @param app AI应用
     * @return 工具名与流程名映射
     * @author scott
     * @since 2026-08-04 LHZP-1610
     */
    private Map<String, String> getFlowToolDisplayNames(AiragApp app) {
		if (app == null || oConvertUtils.isEmpty(app.getFlowId())) {
			return Collections.emptyMap();
		}
		List<String> flowIds = Arrays.asList(app.getFlowId().split(SymbolConstant.COMMA));
		List<AiragFlow> flows = airagFlowService.listByIds(flowIds);
		if (CollectionUtils.isEmpty(flows)) {
			return Collections.emptyMap();
		}
		return flows.stream().collect(Collectors.toMap(
				flow -> FlowPluginContent.FLOW_TOOL_NAME_PREFIX + flow.getId(),
				AiragFlow::getName,
				(first, _second) -> first
		));
	}

    /**
     * 补充工具展示名称
     *
     * @param vo 工具执行记录
     * @param toolDisplayNames 工具展示名称
     * @author scott
     * @since 2026-08-04 LHZP-1610
     */
    private void fillToolDisplayName(ToolExecutionVo vo, Map<String, String> toolDisplayNames) {
        if (vo == null) {
            return;
        }
        //update-begin---author:zcode---date:20261219---for:【通用智能体】Java工具（打开页面、统计查询、生成报告等）在工具卡片和思考过程里显示中文名-----------
        String displayName = toolDisplayNames == null ? null : toolDisplayNames.get(vo.getName());
        if (displayName == null) {
            displayName = GeneralAgentToolSupport.TOOL_DISPLAY_NAMES.get(vo.getName());
        }
        vo.setDisplayName(displayName);
        //update-end---author:zcode---date:20261219---for:【通用智能体】Java工具（打开页面、统计查询、生成报告等）在工具卡片和思考过程里显示中文名-----------
    }

    @Override
    public Result<?> clearMessage(String conversationId, String sessionType) {
        AssertUtils.assertNotEmpty("请先选择会话", conversationId);
        String user = currentChatUserKey();
        JSONObject session = loadUnifiedSession(user, conversationId, sessionType);
        if (session != null) {
            session.put("messages", new JSONArray());
            unifiedChatSessionStore.save(user, session, false);
        }
        return Result.ok();
    }

    @Override
    public Result<AiragAppShareInfoVO> initChat(String appId, String shareToken) {
        AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
        //update-begin---author:scott ---date:20260721  for：【issues/9787】init匿名访问校验：应用必须已发布且令牌匹配，同时防止app为空导致空指针-----------
        checkAnonymousShareAccess(app, true, shareToken);
        //update-end---author:scott ---date:20260721  for：【issues/9787】init匿名访问校验：应用必须已发布且令牌匹配，同时防止app为空导致空指针-----------
        //update-begin---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        if(AiAppConsts.APP_TYPE_CHAT_FLOW.equalsIgnoreCase(app.getType())) {
            AiragFlow flow = airagFlowService.getById(app.getFlowId());
            String flowMetadata = flow.getMetadata();
            if(oConvertUtils.isNotEmpty(flowMetadata)) {
                JSONObject flowMetadataJson = JSONObject.parseObject(flowMetadata);
                JSONArray flowMetadataInputs = flowMetadataJson.getJSONArray(FlowConsts.FLOW_METADATA_INPUTS);
                if(oConvertUtils.isObjectNotEmpty(flowMetadataInputs)) {
                    String appMetadataStr = app.getMetadata();
                    JSONObject appMetadataJson;
                    if(oConvertUtils.isEmpty(appMetadataStr)){
                        appMetadataJson = new JSONObject();
                    } else {
                        appMetadataJson = JSONObject.parseObject(appMetadataStr);
                    }
                    appMetadataJson.put(AiAppConsts.APP_METADATA_FLOW_INPUTS, flowMetadataInputs);
                    app.setMetadata(appMetadataJson.toJSONString());
                }
            }
        }
        //update-end---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        
        //update-begin---author:chenrui ---date:202501XX  for：在initChat接口中返回模型供应商信息，避免前端多次调用模型查询接口------------
        // 如果应用有模型ID，查询模型信息并将供应商、类型、名称等信息添加到metadata中
        if (oConvertUtils.isNotEmpty(app.getModelId())) {
            AiragModel model = airagModelMapper.getByIdIgnoreTenant(app.getModelId());
            if (model != null) {
                String appMetadataStr = app.getMetadata();
                JSONObject appMetadataJson;
                if(oConvertUtils.isEmpty(appMetadataStr)){
                    appMetadataJson = new JSONObject();
                } else {
                    appMetadataJson = JSONObject.parseObject(appMetadataStr);
                }
                // 将模型信息添加到metadata中
                JSONObject modelInfo = new JSONObject();
                modelInfo.put("provider", model.getProvider());
                modelInfo.put("modelType", model.getModelType());
                modelInfo.put("modelName", model.getModelName());
                appMetadataJson.put("modelInfo", modelInfo);
                app.setMetadata(appMetadataJson.toJSONString());
            }
        }
        //update-end---author:chenrui ---date:202501XX  for：在initChat接口中返回模型供应商信息，避免前端多次调用模型查询接口------------
        
        return Result.ok(buildShareInfoVO(app));
    }

    //update-begin---author:zcode---date:20261219---for:【通用智能体】通用智能体应用信息（与 initChat 同一结构，不含提示词）-----------
    @Override
    public Result<AiragAppShareInfoVO> initGeneralAgent() {
        AiragApp app = generalAgentAppService.resolve();
        if (app == null) {
            return Result.ok();
        }
        return initChat(app.getId(), null);
    }

    /**
     * 是否为“系统默认助手”的请求：未指定应用（或指定的是内置的 default）、不是图像识别/门户这类带会话类型的专用聊天、且用户已登录。
     * 只有这类请求才会改用通用智能体应用。
     *
     * @param chatSendParams
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    private boolean isDefaultAssistantRequest(ChatSendParams chatSendParams) {
        boolean defaultApp = oConvertUtils.isEmpty(chatSendParams.getAppId())
                || AiAppConsts.DEFAULT_APP_ID.equals(chatSendParams.getAppId());
        return defaultApp
                && oConvertUtils.isEmpty(chatSendParams.getSessionType())
                && oConvertUtils.isNotEmpty(getUsername(null));
    }
    //update-end---author:zcode---date:20261219---for:【通用智能体】通用智能体应用信息（与 initChat 同一结构，不含提示词）-----------

    @Override
    public SseEmitter receiveByRequestId(String requestId) {
        AssertUtils.assertNotEmpty("请选择会话",requestId);
        if(AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId) == null){
            return null;
        }
        List<EventData> datas = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, requestId);
        if(null == datas){
            return null;
        }
        SseEmitter emitter = createSSE(requestId);
        // 120秒
        final long timeoutMillis = 30 * 60 * 1000L;
        // 使用线程池提交任务
        SSE_THREAD_POOL.submit(() -> {
            int lastIndex = 0;
            long lastActiveTime = System.currentTimeMillis();
            try {
                while (true) {
                    if(lastIndex < datas.size()) {
                        try {
                            EventData eventData = datas.get(lastIndex++);
                            String eventStr = JSONObject.toJSONString(eventData);
                            log.debug("[AI应用]继续接收-接收LLM返回消息:{}", eventStr);
                            emitter.send(SseEmitter.event().data(eventStr));
                            // 有新消息，重置计时
                            lastActiveTime = System.currentTimeMillis();
                        } catch (IOException e) {
                            log.error("[AI应用]继续接收-发送消息失败");
                        }
                    } else {
                        // 没有新消息了
                        if (AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId) == null) {
                            // 主线程sse已经被移除,退出线程.
                            log.info("[AI应用]继续接收-SSE消息推送完成: {}", requestId);
                            break;
                        } else if (System.currentTimeMillis() - lastActiveTime > timeoutMillis) {
                            // 主线程未结束,等待超时,
                            log.warn("[AI应用]继续接收-等待消息更新超时，释放线程: {}", requestId);
                            break;
                        } else {
                            // 主线程未结束, 未超时, 休眠一会再查
                            log.debug("[AI应用]继续接收-等待消息更新: {}", requestId);
                            Thread.sleep(500);
                        }
                    }
                }
            } catch (Exception e) {
                log.error("SSE消息推送异常", e);
            } finally {
                try {
                    // 发送完成事件
                    emitter.send(SseEmitter.event().data(new EventData(requestId, null, EventData.EVENT_MESSAGE_END)));
                } catch (Exception e) {
                    log.error("终止会话时发生错误", e);
                    try {
                        // 防止异常冒泡
                        emitter.completeWithError(e);
                    } catch (Exception ignore) {}
                } finally {
                    // 关闭emitter
                    try {
                        emitter.complete();
                    } catch (Exception ignore) {}
                }
            }
        });
        return emitter;
    }

    /**
     * 创建SSE
     * @param requestId
     * @return
     * @author chenrui
     * @date 2025/8/12 15:30
     */
    private static SseEmitter createSSE(String requestId) {
        SseEmitter emitter = new SseEmitter(-0L);
        emitter.onError(throwable -> {
            log.warn("SEE向客户端发送消息失败: {}", throwable.getMessage());
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE, requestId);
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
            try {
                emitter.complete();
            } catch (Exception ignore) {}
        });
        return emitter;
    }

    @Override
    public Result<?> deleteConversation(String conversationId, String sessionType) {
        AssertUtils.assertNotEmpty("请选择要删除会话", conversationId);
        String user = currentChatUserKey();
        //update-begin---author:zcode---date:20261004---for:【图像识别】同步删除PG持久化会话-----------
        if (ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC.equals(sessionType)) {
            imgRecChatSessionPgStore.delete(user, conversationId);
        }
        //update-end---author:zcode---date:20261004---for:【图像识别】同步删除PG持久化会话-----------
        unifiedChatSessionStore.delete(user, conversationId);
        // 清掉旧 key，避免旧格式会话被再次读取/迁移复活
        try {
            String legacyKey = getConversationCacheKey(conversationId, null, sessionType);
            if (oConvertUtils.isNotEmpty(legacyKey)) {
                redisTemplate.delete(legacyKey);
            }
            if (oConvertUtils.isNotEmpty(sessionType)) {
                String defaultKey = getConversationCacheKey(conversationId, null, "");
                if (oConvertUtils.isNotEmpty(defaultKey)) {
                    redisTemplate.delete(defaultKey);
                }
            }
        } catch (Exception e) {
            log.warn("[ai-chat]清理旧会话缓存失败: {}", e.getMessage());
        }
        return Result.ok();
    }

    @Override
    public Result<?> updateConversationSettings(JSONObject params) {
        if (params == null) {
            return Result.error("参数不能为空");
        }
        String conversationId = params.getString("conversationId");
        if (oConvertUtils.isEmpty(conversationId)) {
            return Result.ok();
        }
        String user = currentChatUserKey();
        JSONObject session = loadUnifiedSession(user, conversationId, params.getString("sessionType"));
        if (session == null) {
            return Result.ok();
        }
        if (params.containsKey("thoughtLevel")) {
            String thought = normalizeThoughtLevel(params.getString("thoughtLevel"));
            session.put("thoughtLevel", thought);
            JSONObject rc = session.getJSONObject("reportContext");
            if (rc != null && !rc.isEmpty()) {
                rc.put("thought", thought);
            }
        }
        if (params.containsKey("modelId")) {
            String modelId = oConvertUtils.getString(params.getString("modelId"), "").trim();
            session.put("modelId", modelId);
            String label = params.getString("modelLabel");
            if (oConvertUtils.isEmpty(label) && oConvertUtils.isNotEmpty(modelId)) {
                try {
                    AiragModel model = airagModelMapper.getByIdIgnoreTenant(modelId);
                    label = model == null ? "" : model.getName();
                } catch (Exception ignore) {
                    label = "";
                }
            }
            session.put("modelLabel", oConvertUtils.getString(label, ""));
            JSONObject rc = session.getJSONObject("reportContext");
            if (rc != null && !rc.isEmpty()) {
                rc.put("modelId", modelId);
                rc.put("modelLabel", oConvertUtils.getString(label, ""));
            }
        }
        unifiedChatSessionStore.save(user, session, false);
        return Result.ok();
    }

    @Override
    public Result<?> updateConversationArchive(String conversationId, Boolean archived) {
        AssertUtils.assertNotEmpty("请选择会话", conversationId);
        String user = currentChatUserKey();
        JSONObject session = loadUnifiedSession(user, conversationId, null);
        if (session == null) {
            return Result.error("会话不存在或已删除");
        }
        session.put("archived", Boolean.TRUE.equals(archived));
        unifiedChatSessionStore.save(user, session);
        return Result.ok();
    }

    @Override
    public Result<?> updateConversationTitle(ChatConversation updateTitleParams) {
        AssertUtils.assertNotEmpty("请先选择会话", updateTitleParams);
        AssertUtils.assertNotEmpty("请先选择会话", updateTitleParams.getId());
        AssertUtils.assertNotEmpty("请输入会话标题", updateTitleParams.getTitle());
        String user = currentChatUserKey();
        JSONObject session = loadUnifiedSession(user, updateTitleParams.getId(), updateTitleParams.getSessionType());
        if (session != null) {
            session.put("title", updateTitleParams.getTitle());
            unifiedChatSessionStore.save(user, session, false);
        } else {
            log.warn("[ai-chat]更新会话标题:未找到会话:{}", updateTitleParams.getId());
        }
        return Result.ok();
    }

    /**
     * 获取会话缓存key
     *
     * @param conversationId
     * @param httpRequest
     * @param sessionType 会话类型
     * @return
     * @author chenrui
     * @date 2025/2/25 19:27
     */
    private String getConversationCacheKey(String conversationId, HttpServletRequest httpRequest, String sessionType) {
        if (oConvertUtils.isEmpty(conversationId)) {
            return null;
        }
        String key = getConversationDirCacheKey(httpRequest);
        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        if(oConvertUtils.isNotEmpty(sessionType)){
            key = key + ":" + sessionType;
        }
        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        key = key + ":" + conversationId;
        return key;
    }

    /**
     * 获取当前用户会话的缓存目录
     *
     * @param httpRequest
     * @return
     * @author chenrui
     * @date 2025/2/26 15:09
     */
    private String getConversationDirCacheKey(HttpServletRequest httpRequest) {
        String username = getUsername(httpRequest);
        // 如果用户不存在,获取当前请求的sessionid
        if (oConvertUtils.isEmpty(username)) {
            try {
                if (null == httpRequest) {
                    httpRequest = SpringContextUtils.getHttpServletRequest();
                }
                username = httpRequest.getSession().getId();
            } catch (Exception e) {
                log.error("获取当前请求的sessionid失败", e);
            }
        }
        AssertUtils.assertNotEmpty("请先登录", username);
        return "airag:chat:" + username;
    }

    /**
     * 获取会话
     *
     * @param app
     * @param conversationId
     * @param sessionType
     * @return
     * @author chenrui
     * @date 2025/2/25 19:19
     */
    @NotNull
    private ChatConversation getOrCreateChatConversation(AiragApp app, String conversationId, String sessionType) {
        if (oConvertUtils.isObjectEmpty(app)) {
            app = new AiragApp();
            app.setId(AiAppConsts.DEFAULT_APP_ID);
        }
        String user = currentChatUserKey();
        String convId = oConvertUtils.getString(conversationId, UUIDGenerator.generate());
        JSONObject session = unifiedChatSessionStore.get(user, convId);
        if (session == null) {
            session = loadLegacyConversationSession(user, convId, sessionType);
        }
        if (session == null) {
            session = unifiedChatSessionStore.newSession(user, convId);
        }
        session.put("appId", app.getId());
        session.put("app", JSON.toJSON(app));
        if (oConvertUtils.isNotEmpty(sessionType)) {
            session.put("sessionType", sessionType);
        } else if (oConvertUtils.isEmpty(session.getString("sessionType"))) {
            session.put("sessionType", "");
        }
        // 先落一次，保证 owner/索引就绪（长任务执行器按 conversationId 反查用户）
        unifiedChatSessionStore.save(user, session);
        ChatConversation chatConversation = UnifiedChatSessionCodec.toConversation(session, true);
        chatConversation.setApp(app);
        chatConversation.setSessionJson(session);
        return chatConversation;
    }

    /**
     * 保存会话
     *
     * @param chatConversation
     * @author chenrui
     * @date 2025/2/25 19:27
     */
    private void saveChatConversation(ChatConversation chatConversation, String sessionType) {
        saveChatConversation(chatConversation, false, null, sessionType);
    }

    /**
     * 保存会话到统一 Redis 会话存储
     *
     * @param chatConversation
     * @param temp             是否临时会话
     * @author chenrui
     * @date 2025/2/25 19:27
     */
    private void saveChatConversation(ChatConversation chatConversation, boolean temp, HttpServletRequest httpRequest, String sessionType) {
        if (null == chatConversation) {
            return;
        }
        //如果是不保存会话直接返回
        if (null != chatConversation.getIzSaveSession() && !chatConversation.getIzSaveSession()) {
            return;
        }
        String conversationId = chatConversation.getId();
        if (oConvertUtils.isEmpty(conversationId)) {
            return;
        }
        String user = currentChatUserKey(httpRequest);
        JSONObject session = chatConversation.getSessionJson();
        if (session == null) {
            user = oConvertUtils.isNotEmpty(user) ? user : unifiedChatSessionStore.ownerOf(conversationId);
            if (oConvertUtils.isEmpty(user)) {
                log.warn("[ai-chat]保存会话失败：无法解析用户 conversationId={}", conversationId);
                return;
            }
            session = unifiedChatSessionStore.get(user, conversationId);
            if (session == null) {
                session = unifiedChatSessionStore.newSession(user, conversationId);
            }
            chatConversation.setSessionJson(session);
        }
        if (oConvertUtils.isEmpty(user)) {
            user = session.getString("userId");
        }
        if (oConvertUtils.isEmpty(user)) {
            user = unifiedChatSessionStore.ownerOf(conversationId);
        }
        if (oConvertUtils.isEmpty(user)) {
            log.warn("[ai-chat]保存会话失败：无法解析用户 conversationId={}", conversationId);
            return;
        }
        UnifiedChatSessionCodec.applyConversationToSession(chatConversation, session, null);
        if (oConvertUtils.isNotEmpty(sessionType)) {
            session.put("sessionType", sessionType);
        }
        unifiedChatSessionStore.save(user, session);
        //update-begin---author:zcode---date:20261004---for:【图像识别】会话异步双写PG持久化（base64图片转存文件，不落PG）-----------
        if (ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC.equals(sessionType) && !temp) {
            if (oConvertUtils.isNotEmpty(user)) {
                HttpServletRequest req = httpRequest != null ? httpRequest : SpringContextUtils.getHttpServletRequest();
                String baseUrl = req == null ? null
                        : req.getScheme() + "://" + req.getServerName() + ":" + req.getServerPort() + req.getContextPath();
                imgRecChatSessionPgStore.persistAsync(user, chatConversation.getId(), chatConversation.getTitle(),
                        chatConversation.getApp() == null ? null : chatConversation.getApp().getId(),
                        JSON.toJSONString(chatConversation), baseUrl);
            }
        }
        //update-end---author:zcode---date:20261004---for:【图像识别】会话异步双写PG持久化（base64图片转存文件，不落PG）-----------
    }

    //update-begin---author:zcode---date:20261219---for:【对话融合】统一会话读取/迁移辅助-----------
    private String currentChatUserKey() {
        return currentChatUserKey(null);
    }

    private String currentChatUserKey(HttpServletRequest httpRequest) {
        String username = getUsername(httpRequest);
        if (oConvertUtils.isNotEmpty(username)) {
            return username;
        }
        try {
            HttpServletRequest req = httpRequest != null ? httpRequest : SpringContextUtils.getHttpServletRequest();
            if (req != null) {
                String sessionId = req.getSession().getId();
                if (oConvertUtils.isNotEmpty(sessionId)) {
                    return sessionId;
                }
            }
        } catch (Exception e) {
            log.warn("[ai-chat]解析当前会话用户失败: {}", e.getMessage());
        }
        return null;
    }

    /** 读取当前用户的统一会话；不存在时尝试读取旧格式 Redis 会话并迁入统一存储 */
    private JSONObject loadUnifiedSession(String user, String conversationId, String sessionType) {
        if (oConvertUtils.isEmpty(user) || oConvertUtils.isEmpty(conversationId)) {
            return null;
        }
        JSONObject session = unifiedChatSessionStore.get(user, conversationId);
        if (session == null) {
            session = loadLegacyConversationSession(user, conversationId, sessionType);
        }
        return session;
    }

    /** 旧通用会话格式 airag:chat:{username}[:{sessionType}]:{conversationId} 兼容读取并迁移 */
    private JSONObject loadLegacyConversationSession(String user, String conversationId, String sessionType) {
        if (oConvertUtils.isEmpty(user) || oConvertUtils.isEmpty(conversationId) || redisTemplate == null) {
            return null;
        }
        try {
            String legacyKey = getConversationCacheKey(conversationId, null, sessionType);
            if (oConvertUtils.isEmpty(legacyKey)) {
                return null;
            }
            Object raw = redisTemplate.boundValueOps(legacyKey).get();
            if (raw == null && oConvertUtils.isNotEmpty(sessionType)) {
                String defaultKey = getConversationCacheKey(conversationId, null, "");
                if (oConvertUtils.isNotEmpty(defaultKey)) {
                    raw = redisTemplate.boundValueOps(defaultKey).get();
                }
            }
            if (raw == null) {
                return null;
            }
            ChatConversation legacy = null;
            if (raw instanceof ChatConversation c) {
                legacy = c;
            } else {
                JSONObject json = raw instanceof Map ? new JSONObject((Map<String, Object>) raw) : JSON.parseObject(String.valueOf(raw));
                if (json != null) {
                    json.remove("@class");
                    legacy = json.toJavaObject(ChatConversation.class);
                }
            }
            if (legacy == null) {
                return null;
            }
            if (oConvertUtils.isEmpty(legacy.getId())) {
                legacy.setId(conversationId);
            }
            if (oConvertUtils.isNotEmpty(sessionType) && oConvertUtils.isEmpty(legacy.getSessionType())) {
                legacy.setSessionType(sessionType);
            }
            AiragApp generalAgent = generalAgentAppService.resolve();
            String appIdFallback = generalAgent != null ? generalAgent.getId() : AiAppConsts.DEFAULT_APP_ID;
            JSONObject session = UnifiedChatSessionCodec.toUnifiedFromLegacyConversation(legacy, appIdFallback);
            if (session == null) {
                return null;
            }
            session.put("conversationId", conversationId);
            session.put("userId", user);
            unifiedChatSessionStore.save(user, session, false);
            return session;
        } catch (Exception e) {
            log.warn("[ai-chat]读取旧会话失败 conv={}: {}", conversationId, e.getMessage());
            return null;
        }
    }
    //update-end---author:zcode---date:20261219---for:【对话融合】统一会话读取/迁移辅助-----------

    /**
     * 构造消息
     *
     * @param conversation
     * @param topicId
     * @return
     * @author chenrui
     * @date 2025/2/25 15:26
     */
    private List<ChatMessage> collateMessage(ChatConversation conversation, String topicId) {
        List<MessageHistory> messagesHistory = conversation.getMessages();
        if (oConvertUtils.isObjectEmpty(messagesHistory)) {
            return new LinkedList<>();
        }
        // 统一会话为单条消息流：不再按 topicId 过滤分叉历史
        LinkedList<ChatMessage> chatMessages = new LinkedList<>();
        for (MessageHistory history : messagesHistory) {
            ChatMessage chatMessage = null;
            String role = history.getRole();
            if (AiragConsts.MESSAGE_ROLE_USER.equals(role)) {
                List<Content> contents = new ArrayList<>();
                List<MessageHistory.ImageHistory> images = history.getImages();
                if (oConvertUtils.isObjectNotEmpty(images) && !images.isEmpty()) {
                    contents.addAll(images.stream().map(imageHistory -> {
                        if (oConvertUtils.isNotEmpty(imageHistory.getUrl())) {
                            return ImageContent.from(imageHistory.getUrl());
                        } else {
                            return ImageContent.from(imageHistory.getBase64Data(), imageHistory.getMimeType());
                        }
                    }).collect(Collectors.toList()));
                }
                contents.add(TextContent.from(history.getContent() == null ? "" : history.getContent()));
                chatMessage = UserMessage.from(contents);
            } else if (AiragConsts.MESSAGE_ROLE_AI.equals(role)) {
                String aiContent = oConvertUtils.getString(history.getContent(), "");
                if (oConvertUtils.isObjectNotEmpty(history.getToolExecutionRequests())) {
                    List<ToolExecutionRequest> toolRequests = history.getToolExecutionRequests().stream()
                            .map(toolReq -> ToolExecutionRequest.builder()
                                    .id(toolReq.getId())
                                    .name(toolReq.getName())
                                    .arguments(toolReq.getArguments())
                                    .build())
                            .collect(Collectors.toList());
                    chatMessage = AiMessage.from(aiContent, toolRequests);
                } else {
                    chatMessage = new AiMessage(aiContent);
                }
            } else if (AiragConsts.MESSAGE_ROLE_TOOL.equals(role)) {
                ToolExecutionRequest recreatedRequest = ToolExecutionRequest.builder()
                        .id(history.getContent())
                        .name("unknown")
                        .arguments("{}")
                        .build();
                String toolResult = history.getToolExecutionResult() != null ? history.getToolExecutionResult() : "";
                chatMessage = ToolExecutionResultMessage.from(recreatedRequest, toolResult);
            }
            if (null != chatMessage) {
                chatMessages.add(chatMessage);
            }
        }
        return chatMessages;
    }

    /**
     * 追加消息
     *
     * @param messages
     * @param message
     * @param chatConversation
     * @param topicId
     * @return
     * @author chenrui
     * @date 2025/2/25 19:05
     */
    private void appendMessage(List<ChatMessage> messages, ChatMessage message, ChatConversation chatConversation, String topicId) {
        appendMessage(messages, message, chatConversation, topicId, null, null);
    }

    /** 提取消息纯文本（用于token用量按字符估算）；多段内容（文本+图片）时 singleText 会抛异常，需遍历文本段 */
    private static String chatMessageText(ChatMessage m) {
        try {
            if (m instanceof SystemMessage sm) {
                return sm.text();
            }
            if (m instanceof UserMessage um) {
                StringBuilder sb = new StringBuilder();
                for (Content c : um.contents()) {
                    if (c instanceof TextContent tc) {
                        sb.append(tc.text());
                    }
                }
                return sb.toString();
            }
            if (m instanceof AiMessage am) {
                return am.text();
            }
        } catch (Exception ignore) {
        }
        return String.valueOf(m);
    }

    private void appendMessage(List<ChatMessage> messages, ChatMessage message, ChatConversation chatConversation, String topicId, List<String> files, String saveContent) {

        if (message instanceof SystemMessage) {
            // 系统消息,放到消息列表最前面,并且不记录历史
            messages.add(0, message);
            return;
        } else {
            messages.add(message);
        }
        List<MessageHistory> histories = chatConversation.getMessages();
        if (oConvertUtils.isObjectEmpty(histories)) {
            histories = new ArrayList<>();
        }
        // 消息记录
        MessageHistory historyMessage = MessageHistory.builder().conversationId(chatConversation.getId()).topicId(topicId).datetime(DateUtils.now()).build();
        if (message instanceof UserMessage) {
            historyMessage.setRole(AiragConsts.MESSAGE_ROLE_USER);
            StringBuilder textContent = new StringBuilder();
            List<MessageHistory.ImageHistory> images = new ArrayList<>();
            List<Content> contents = ((UserMessage) message).contents();
            contents.forEach(content -> {
                if (content instanceof ImageContent) {
                    ImageContent imageContent = (ImageContent) content;
                    Image image = imageContent.image();
                    MessageHistory.ImageHistory imageMessage = MessageHistory.ImageHistory.from(image.url(), image.base64Data(), image.mimeType());
                    images.add(imageMessage);
                } else if (content instanceof TextContent) {
                    textContent.append(((TextContent) content).text()).append("\n");
                }
            });
            //update-begin---author:wangshuai---date:2026-01-12---for:【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档---
            if (oConvertUtils.isNotEmpty(saveContent)) {
                historyMessage.setContent(saveContent);
            } else {
                historyMessage.setContent(textContent.toString());
            }
            historyMessage.setImages(images);
            // 保存文件信息
            if (oConvertUtils.isNotEmpty(files)) {
                List<MessageHistory.FileHistory> fileHistories = new ArrayList<>();
                for (String file : files) {
                    fileHistories.add(new MessageHistory.FileHistory(file));
                }
                historyMessage.setFiles(fileHistories);
            }
            //update-end---author:wangshuai---date:2026-01-12---for:【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档---
        } else if (message instanceof AiMessage) {
            historyMessage.setRole(AiragConsts.MESSAGE_ROLE_AI);
            AiMessage aiMessage = (AiMessage) message;
            //update-begin---author:scott ---date:20260416  for：【PR#9539】修复通义千问API不接受null消息内容-----------
            historyMessage.setContent(aiMessage.text() != null ? aiMessage.text() : "");
            //update-end---author:scott ---date:20260416  for：【PR#9539】修复通义千问API不接受null消息内容-----------
            // 处理工具执行请求
            if (oConvertUtils.isObjectNotEmpty(aiMessage.toolExecutionRequests())) {
                List<MessageHistory.ToolExecutionRequestHistory> toolRequests = new ArrayList<>();
                for (ToolExecutionRequest request : aiMessage.toolExecutionRequests()) {
                    toolRequests.add(MessageHistory.ToolExecutionRequestHistory.from(
                            request.id(),
                            request.name(),
                            request.arguments()
                    ));
                }
                historyMessage.setToolExecutionRequests(toolRequests);
            }
        } else if (message instanceof ToolExecutionResultMessage) {
            // 工具执行结果消息
            historyMessage.setRole(AiragConsts.MESSAGE_ROLE_TOOL);
            ToolExecutionResultMessage toolMessage = (ToolExecutionResultMessage) message;
            historyMessage.setContent(toolMessage.id());
            historyMessage.setToolExecutionResult(toolMessage.text());
        }
        histories.add(historyMessage);
        chatConversation.setMessages(histories);
    }

    /**
     * 将流程最终输出保存到刚追加的AI消息中
     */
    private void setFlowResult(ChatConversation chatConversation, EventFlowData data) {
        List<MessageHistory> histories = chatConversation.getMessages();
        if (oConvertUtils.isObjectEmpty(histories)) {
            return;
        }
        MessageHistory historyMessage = histories.get(histories.size() - 1);
        historyMessage.setOutputValues(data.getOutputValues());
        historyMessage.setOutputTypes(data.getOutputTypes());
    }

    /**
     * 发送聊天消息
     *
     * @param chatConversation
     * @param topicId
     * @param sendParams
     * @return
     * @author chenrui
     * @date 2025/2/28 11:04
     */
    @NotNull
    private SseEmitter doChat(ChatConversation chatConversation, String topicId, ChatSendParams sendParams) {
        // 从历史消息中组装本次的消息列表
        List<ChatMessage> messages = collateMessage(chatConversation, topicId);

        AiragApp aiApp = chatConversation.getApp();
        // 每次会话都生成一个新的,用来缓存emitter
        String requestId = UUIDGenerator.generate();
        SseEmitter emitter = createSSE(requestId);
        // 缓存emitter
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE, requestId, emitter);
        // 缓存开始发送时间
        log.info("[AI-CHAT]开始发送消息,requestId:{}", requestId);
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId, System.currentTimeMillis());
        // 初始化历史消息缓存
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, requestId, new CopyOnWriteArrayList<>());
        try {
            // 组装用户消息
            String content = sendParams.getContent();
            //将文件内容给提示词
            if(!CollectionUtils.isEmpty(sendParams.getFiles())){
                content = buildContentWithFiles(content, sendParams.getFiles());
            }
            UserMessage userMessage = aiChatHandler.buildUserMessage(content, sendParams.getImages());
            // 追加消息
            //update-begin---author:wangshuai---date:2026-01-09---for:【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档---
            appendMessage(messages, userMessage, chatConversation, topicId, sendParams.getFiles(), sendParams.getContent());
            //update-end---author:wangshuai---date:2026-01-09---for:【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档---
            //update-begin---author:zcode---date:20261219---for:【通用智能体】路由/澄清/工具直执行也需要先收到 INIT_REQUEST_ID，保证事件顺序一致-----------
            EventData eventRequestId = new EventData(requestId, null, EventData.EVENT_INIT_REQUEST_ID, chatConversation.getId(), topicId);
            eventRequestId.setData(EventMessageData.builder().message("").build());
            sendMessage2Client(emitter, eventRequestId);
            //update-end---author:zcode---date:20261219---for:【通用智能体】路由/澄清/工具直执行也需要先收到 INIT_REQUEST_ID，保证事件顺序一致-----------
            //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
            // 手动开启时强制纯生图；未开启时由应用聊天模型通过生图工具自动判断并支持图文混排
            if (Boolean.TRUE.equals(sendParams.getEnableDraw())) {
                return genImageChat(emitter,sendParams,requestId,messages,chatConversation,topicId);
            }
            //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
            /* 这里应该是有几种情况:
             * 1. 非ai应用:获取默认模型->开始聊天
             * 2. AI应用-聊天助手(ChatAssistant):从应用信息组装模型和提示词->开始聊天
             * 3. AI应用-聊天流程(ChatFlow):从应用信息获取模型,流程,组装入参->调用工作流
             */
            if (null != aiApp && !AiAppConsts.DEFAULT_APP_ID.equals(aiApp.getId())) {
                // ai应用:查询应用信息(ChatAssistant,chatflow),模型信息,组装模型-提示词,知识库等
                if (AiAppConsts.APP_TYPE_CHAT_FLOW.equals(aiApp.getType())) {
                    // ai应用:聊天流程(ChatFlow)
                    sendWithFlow(requestId, aiApp.getFlowId(), chatConversation, topicId, messages, sendParams);
                } else {
                    // AI应用-聊天助手(ChatAssistant):从应用信息组装模型和提示词
                    sendWithAppChat(requestId, messages, chatConversation, topicId, sendParams, aiApp.getFlowId(), aiApp.getMemoryId());
                }
            } else {
                // 发消息
                AIChatParams aiChatParams = new AIChatParams();
                if (oConvertUtils.isObjectNotEmpty(sendParams.getEnableSearch())) {
                    aiChatParams.setEnableSearch(sendParams.getEnableSearch());
                }
                // 思考模式（兼容无应用分支）
                applyThoughtToParams(chatConversation, sendParams, messages, topicId, aiChatParams);
                //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
                sendWithDefault(requestId, chatConversation, topicId, resolvePageModelId(sendParams), messages, aiChatParams, sendParams.getSessionType());
                //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
            }
        } catch (Throwable e) {
            log.error(e.getMessage(), e);
            EventData eventData = new EventData(requestId, null, EventData.EVENT_FLOW_ERROR, chatConversation.getId(), topicId);
            eventData.setData(EventFlowData.builder().success(false).message(e.getMessage()).build());
            closeSSE(emitter, eventData);
        }
        return emitter;
    }

    /**
     * 生成图片
     * 
     * @param emitter
     * @param sendParams
     * @param requestId
     * @param messages
     * @param chatConversation
     * @param topicId
     * @return
     */
    private SseEmitter genImageChat(SseEmitter emitter, ChatSendParams sendParams, String requestId, List<ChatMessage> messages, ChatConversation chatConversation, String topicId) {
        AIChatParams aiChatParams = new AIChatParams();
        //update-begin---author:wangshuai---date:2026-01-26---for: 【QQYUN-14615】应用门户加入新工具：取绘画id---
        String drawModelId = sendParams.getDrawModelId();
        if(oConvertUtils.isEmpty(sendParams.getDrawModelId())){
            AiragApp app = chatConversation.getApp();
            String metadata = app.getMetadata();
            if(oConvertUtils.isNotEmpty(metadata) && metadata.contains("drawModelId")){
                drawModelId = JSONObject.parseObject(metadata).getString("drawModelId");
            }
        }
        //AssertUtils.assertNotEmpty("请选择绘画模型", drawModelId);
        try {
            List<String> images = sendParams.getImages();
            List<Map<String, Object>> imageList;
            if(CollectionUtils.isEmpty(images)) {
                //生成图片
                imageList = aiChatHandler.imageGenerate(drawModelId, sendParams.getContent(), aiChatParams);
            } else {
                //图生图
                imageList = aiChatHandler.imageEdit(drawModelId, sendParams.getContent(), images, aiChatParams);
            }
            // 记录历史消息
            String imageMarkdown = imageList.stream().map(map -> {
                String newUrl = this.uploadImage(map);
                return "![](" + newUrl + ")";
            }).collect(Collectors.joining("\n"));
            //update-end---author:wangshuai---date:2026-01-26---for:【QQYUN-14615】应用门户加入新工具：取绘画id---
            AiMessage aiMessage = new AiMessage(imageMarkdown);
            appendMessage(messages, aiMessage, chatConversation, topicId);
            // 处理绘画结果并通过SSE返回给客户端
            EventData eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
            EventMessageData messageEventData = EventMessageData.builder().message(imageMarkdown).build();
            eventData.setData(messageEventData);
            eventData.setRequestId(requestId);
            sendMessage2Client(emitter, eventData);
            // 保存会话
            saveChatConversation(chatConversation, false, SpringContextUtils.getHttpServletRequest(), sendParams.getSessionType());
            eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
            eventData.setRequestId(requestId);
            sendMessage2Client(emitter, eventData);
        } catch (Exception e) {
            log.error("绘画AI调用异常", e);
            EventData errorEventData = new EventData(requestId, null, EventData.EVENT_FLOW_ERROR, chatConversation.getId(), topicId);
            EventMessageData messageEventData = EventMessageData.builder().message("绘画AI调用失败：" + e.getMessage()).build();
            errorEventData.setData(messageEventData);
            errorEventData.setRequestId(requestId);
            closeSSE(emitter, errorEventData);
        }
        return emitter;
    }

    /**
     * 运行流程
     *
     * @param requestId
     * @param flowId
     * @param chatConversation
     * @param topicId
     * @param messages
     * @param sendParams
     * @author chenrui
     * @date 2025/2/27 14:55
     */
    private void sendWithFlow(String requestId, String flowId, ChatConversation chatConversation, String topicId, List<ChatMessage> messages, ChatSendParams sendParams) {
        FlowRunParams flowRunParams = new FlowRunParams();
        flowRunParams.setRequestId(requestId);
        flowRunParams.setFlowId(flowId);
        flowRunParams.setConversationId(chatConversation.getId());
        flowRunParams.setTopicId(topicId);
        // 传入应用id（变量节点需要）
        if (chatConversation.getApp() != null) {
            flowRunParams.setAppId(chatConversation.getApp().getId());
        }
        // 传入记忆库id（记忆节点需要）
        if (chatConversation.getApp() != null) {
            flowRunParams.setMemoryId(chatConversation.getApp().getMemoryId());
        }
        // 支持流式
        flowRunParams.setResponseMode(FlowConsts.FLOW_RESPONSE_MODE_STREAMING);
        Map<String, Object> flowInputParams = new HashMap<>();
        List<MessageHistory> histories = new ArrayList<>();
        if (oConvertUtils.isObjectNotEmpty(chatConversation.getMessages())) {
            // 创建历史消息的副本(不直接操作原来的list)
            histories.addAll(chatConversation.getMessages());
            // 移除最后一条历史消息(最后一条是当前发出去的这一条消息)
            histories.remove(histories.size() - 1);
        }
        flowInputParams.put(FlowConsts.FLOW_INPUT_PARAM_HISTORY, histories);
        flowInputParams.put(FlowConsts.FLOW_INPUT_PARAM_QUESTION, sendParams.getContent());
        flowInputParams.put(FlowConsts.FLOW_INPUT_PARAM_IMAGES, sendParams.getImages());
        
        //update-begin---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        // 添加工作流的额外参数（从conversation的flowInputs中读取）
        if (oConvertUtils.isObjectNotEmpty(chatConversation.getFlowInputs())) {
            flowInputParams.putAll(chatConversation.getFlowInputs());
        }
        //update-end---author:chenrui ---date:20251106  for：[issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程------------
        
        flowRunParams.setInputParams(flowInputParams);
        HttpServletRequest httpRequest = SpringContextUtils.getHttpServletRequest();
        flowRunParams.setHttpRequest(httpRequest);
        // 流程结束后,记录ai返回并保存会话
        // sse
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        flowRunParams.setEventCallback(eventData -> {
            if (EventData.EVENT_FLOW_FINISHED.equals(eventData.getEvent())) {
                // 打印耗时日志
                printChatDuration(requestId, "流程执行完毕");
                // 已经执行完了,删除时间缓存
                AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
                EventFlowData data = (EventFlowData) eventData.getData();
                if(data.isSuccess()) {
                    Object outputs = data.getOutputs();
                    if (oConvertUtils.isObjectNotEmpty(outputs)) {
                        AiMessage aiMessage;
                        if (outputs instanceof String) {
                            // 兼容推理模型
                            String messageText = String.valueOf(outputs);
                            messageText = messageText.replaceAll("<think>([\\s\\S]*?)</think>", "> $1");
                            aiMessage = new AiMessage(messageText);
                        } else {
                            aiMessage = new AiMessage(JSONObject.toJSONString(outputs));
                        }
                        EventData msgEventData = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
                        EventMessageData messageEventData = EventMessageData.builder().message(aiMessage.text()).build();
                        msgEventData.setData(messageEventData);
                        msgEventData.setRequestId(requestId);
                        sendMessage2Client(emitter, msgEventData);
                        appendMessage(messages, aiMessage, chatConversation, topicId);
                        setFlowResult(chatConversation, data);
                        // 保存会话
                        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
                        saveChatConversation(chatConversation, false, httpRequest, sendParams.getSessionType());
                        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
                    }
                }else{
                    //update-begin---author:chenrui ---date:20250425  for：[QQYUN-12203]AI 聊天，超时或者服务器报错，给个友好提示------------
                    // 失败
                    String message = data.getMessage();
                    if (message != null && message.contains(FlowConsts.FLOW_ERROR_MSG_LLM_TIMEOUT)) {
                        message = "当前用户较多，排队中，请稍后再试！";
                        EventData errEventData = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
                        errEventData.setData(EventMessageData.builder().message("\n" + message).build());
                        sendMessage2Client(emitter, errEventData);
                        errEventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
                        // 如果是超时,主动关闭SSE,防止流程切面中返回异常消息导致前端不能正常展示上面的{普通消息}.
                        closeSSE(emitter, errEventData);
                    }
                    //update-end---author:chenrui ---date:20250425  for：[QQYUN-12203]AI 聊天，超时或者服务器报错，给个友好提示------------
                }
            }
        });
        // 打印流程耗时日志
        printChatDuration(requestId, "开始执行流程");
        airagFlowService.runFlow(flowRunParams);
    }


    /**
     * 发送app聊天
     *
     * @param requestId
     * @param messages
     * @param chatConversation
     * @param topicId
     * @param sendParams
     * @param flowId
     * @param memoryId
     * @return
     * @author chenrui
     * @date 2025/2/28 10:41
     */
    private void sendWithAppChat(String requestId, List<ChatMessage> messages, ChatConversation chatConversation, String topicId, ChatSendParams sendParams, String flowId, String memoryId) {
        AiragApp aiApp = chatConversation.getApp();
        String modelId = aiApp.getModelId();
        // chatSimple 应用与助手页一致：登录用户可在聊天框覆盖应用配置模型
        String pageModelId = resolvePageModelId(sendParams);
        if (oConvertUtils.isNotEmpty(pageModelId)) {
            modelId = pageModelId;
        }
        //update-begin---author:zcode---date:20261219---for:【通用智能体】通用智能体未配置模型时回退平台默认模型-----------
        // 其它应用必须配置模型；通用智能体留空时沿用平台默认模型（与原默认助手一致）
        if (oConvertUtils.isEmpty(modelId) && !GeneralAgentAppService.isGeneralAgent(aiApp)) {
            AssertUtils.assertNotEmpty("请先选择模型", modelId);
        }
        //update-end---author:zcode---date:20261219---for:【通用智能体】通用智能体未配置模型时回退平台默认模型-----------
        // AI应用提示词
        String prompt = aiApp.getPrompt();
        
        String username = "jeecg";
        try {
            HttpServletRequest req = SpringContextUtils.getHttpServletRequest();
            username = JwtUtil.getUserNameByToken(req);
        } catch (Exception e) {
            log.error(e.getMessage());
        }
        //将变量中的题试题替换并追加
        if(oConvertUtils.isObjectNotEmpty(aiApp.getVariables())) {
            prompt = airagVariableService.additionalPrompt(username, aiApp);
        }

        //update-begin---author:zcode---date:20261219---for:【通用智能体】分层意图路由接入与兜底-----------
        RouteDecision routeDecision = resolveRouteDecision(aiApp, chatConversation, topicId, messages, sendParams, username);
        if (routeDecision != null && routeDecision.isClarify()) {
            sendRouteClarify(requestId, chatConversation, topicId, messages, sendParams, routeDecision);
            return;
        }
        //update-begin---author:zcode---date:20261219---for:【对话融合】报告路由执行器接管统一 SSE-----------
        if (routeDecision != null && shReportRouteExecutor != null && shReportRouteExecutor.supports(routeDecision)) {
            // 先落盘用户消息与会话设置，执行器会按 conversationId 读取统一会话/报告上下文
            saveChatConversation(chatConversation, false, SpringContextUtils.getHttpServletRequest(), sendParams.getSessionType());
            String sessionUser = unifiedChatSessionStore.ownerOf(chatConversation.getId());
            if (oConvertUtils.isEmpty(sessionUser)) {
                sessionUser = username;
            }
            boolean handled = shReportRouteExecutor.execute(requestId, chatConversation.getId(), topicId,
                    sessionUser, sendParams, routeDecision);
            if (handled) {
                return;
            }
        }
        //update-end---author:zcode---date:20261219---for:【对话融合】报告路由执行器接管统一 SSE-----------
        RouteChatScope routeScope = buildRouteScope(routeDecision);
        //update-end---author:zcode---date:20261219---for:【通用智能体】分层意图路由接入与兜底-----------
        
        if (oConvertUtils.isNotEmpty(prompt)) {
            appendMessage(messages, new SystemMessage(prompt), chatConversation, topicId);
        }
        boolean surveyKbHandled = injectSurveyKbContext(aiApp, messages, chatConversation, topicId);
        if (routeDecision != null && !routeDecision.isFallback() && StringUtils.isNotBlank(routeDecision.getExecutionPrompt())) {
            appendMessage(messages, new SystemMessage(routeDecision.getExecutionPrompt()), chatConversation, topicId);
        }
        if (routeDecision != null && !routeDecision.isFallback() && !routeDecision.isClarify()
                && !shouldExecuteDirect(routeDecision)
                && routeDecision.getArgs() != null && !routeDecision.getArgs().isEmpty()) {
            appendRouteArgsContext(messages, chatConversation, topicId, routeDecision);
        }

        AIChatParams aiChatParams = new AIChatParams();
        if (surveyKbHandled) {
            // 已按 0.45+关键词/未命中引导注入，避免平台默认 0.75 再检索一次导致空命中覆盖引导
            aiChatParams.setKnowIds(new ArrayList<>());
            aiChatParams.setTopNumber(4);
            aiChatParams.setSimilarity(0.45);
        }
        // AI应用自定义的模型参数
        String metadataStr = aiApp.getMetadata();
        if (oConvertUtils.isNotEmpty(metadataStr)) {
            JSONObject metadata = JSONObject.parseObject(metadataStr);
            if (oConvertUtils.isNotEmpty(metadata)) {
                if (metadata.containsKey("temperature")) {
                    aiChatParams.setTemperature(metadata.getDouble("temperature"));
                }
                if (metadata.containsKey("topP")) {
                    aiChatParams.setTopP(metadata.getDouble("topP"));
                }
                if (metadata.containsKey("presencePenalty")) {
                    aiChatParams.setPresencePenalty(metadata.getDouble("presencePenalty"));
                }
                if (metadata.containsKey("frequencyPenalty")) {
                    aiChatParams.setFrequencyPenalty(metadata.getDouble("frequencyPenalty"));
                }
                if (metadata.containsKey("maxTokens")) {
                    aiChatParams.setMaxTokens(metadata.getInteger("maxTokens"));
                }
                //update-begin---wangshuai---date:20260401  for：【issues/9455】AI应用中设定的RAG参数未生效------------
                if (metadata.containsKey("topNumber")) {
                    aiChatParams.setTopNumber(metadata.getInteger("topNumber"));
                }
                if (metadata.containsKey("similarity")) {
                    aiChatParams.setSimilarity(metadata.getDouble("similarity"));
                }
                //update-end---author:wangshuai ---date:20260401  for：【issues/9455】AI应用中设定的RAG参数未生效------------
                if (metadata.containsKey(FlowConsts.FLOW_NODE_OPTION_TIME_OUT)) {
                    aiChatParams.setTimeout(oConvertUtils.getInt(metadata.getInteger(FlowConsts.FLOW_NODE_OPTION_TIME_OUT), 300));
                }
            }
        }

        // AI应用插件（支持MCP和自定义插件）
        String plugins = aiApp.getPlugins();
        if (oConvertUtils.isNotEmpty(plugins)) {
            List<String> pluginIds = new ArrayList<>();
            JSONArray pluginArray = JSONArray.parseArray(plugins);
            pluginArray.stream().filter(Objects::nonNull)
                    .map(o -> JSONObject.parseObject(o.toString(), LlmPlugin.class))
                    .forEach(plugin -> {
                        // 支持MCP和插件类型
                        if (plugin.getCategory().equals(AiragConsts.PLUGIN_CATEGORY_MCP) 
                                || plugin.getCategory().equals(AiragConsts.PLUGIN_CATEGORY_PLUGIN)) {
                            pluginIds.add(plugin.getPluginId());
                        }
                    });
            if (oConvertUtils.isNotEmpty(pluginIds)) {
                aiChatParams.setPluginIds(pluginIds);
            }
        }
        
        //流程不为空，构建插件（携带应用上下文参数，供变量/记忆节点使用）
        if(oConvertUtils.isNotEmpty(flowId)){
            // update-begin--author:wangshuai---date:20261012---for：【issues/9872】智能体中，涉及图片输入的流程无法关联对话中上传的图片
            // 把当前消息上传的图片带给关联流程，流程开始节点的 images 入参由服务端注入（例如「示例_OCR」流程）
            Map<String, Object> result = airagFlowPluginService.getFlowsToPlugin(flowId, aiApp.getId(), memoryId, sendParams.getImages());
            // update-end--author:wangshuai---date:20261012---for：【issues/9872】智能体中，涉及图片输入的流程无法关联对话中上传的图片
            this.addPluginToParams(aiChatParams, result);
        }

        // 设置网络搜索参数（如果前端传递了）
        if (sendParams != null && oConvertUtils.isObjectNotEmpty(sendParams.getEnableSearch())) {
            aiChatParams.setEnableSearch(sendParams.getEnableSearch());
        }

        // 思考模式：off 关闭 / standard 标准 / deep 深度（会话级保存，报告生成共用）
        applyThoughtToParams(chatConversation, sendParams, messages, topicId, aiChatParams);
        
        // 设置记忆库的插件
        if(sendParams != null && oConvertUtils.isNotEmpty(memoryId)){
            //开启记忆
            if(null == aiApp.getIzOpenMemory() || AiAppConsts.IZ_OPEN_MEMORY.equals(aiApp.getIzOpenMemory())){
                Map<String, Object> pluginMemory = airagKnowledgeService.getPluginMemory(memoryId);
                this.addPluginToParams(aiChatParams, pluginMemory);
            }
        }
        
        //设置变量的插件
        // 添加系统级工具：变量更新
        if (oConvertUtils.isNotEmpty(aiApp.getId())) {
            airagVariableService.addUpdateVariableTool(aiApp,username,aiChatParams);
        }

        //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
        Function<String, List<String>> generatedImageGenerator = null;
		//update-begin---author:scott ---date:20260810  for：图片类插件与应用内置绘画能力互斥---
		boolean imageRelatedPluginEnabled = imageGenerationToolBuilder.hasImageRelatedPlugin(aiChatParams);
		if (imageRelatedPluginEnabled) {
			log.info("[AI-CHAT]应用已启用图片类插件，跳过内置绘画模型注册, appId:{}", aiApp.getId());
		} else if (imageGenerationToolBuilder.hasExplicitImageRequest(aiApp, sendParams.getContent())) {
		//update-end---author:scott ---date:20260810  for：图片类插件与应用内置绘画能力互斥---
            appendMessage(messages, SystemMessage.from(imageGenerationToolBuilder.buildPlacementInstruction(sendParams.getContent())), chatConversation, topicId);
            generatedImageGenerator = articleContent -> imageGenerationToolBuilder.generateForRequest(
                    aiApp, sendParams.getContent(), articleContent, this::uploadImage);
        } else {
            Map<ToolSpecification, ToolExecutor> imageTools = imageGenerationToolBuilder.buildTools(aiApp, this::uploadImage);
            if (!imageTools.isEmpty()) {
                if (aiChatParams.getTools() == null) {
                    aiChatParams.setTools(new HashMap<>());
                }
                aiChatParams.getTools().putAll(imageTools);
            }
        }
        //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------

        //update-begin---author:wangshuai---date:2026-03-18---for:【QQYUN-14935】Langchain4j 新版支持 Agent Skills，重新定义 Java AI 应用的能力边界---
        // 封装skills及上下文信息
        fillSkillsParams(aiChatParams);
        //update-end---author:wangshuai---date:2026-03-18---for:【QQYUN-14935】Langchain4j 新版支持 Agent Skills，重新定义 Java AI 应用的能力边界---

        //update-begin---author:zcode---date:20261219---for:【通用智能体】路由目标直执行（TOOL/MCP_TOOL/SUB_AGENT action/WORKFLOW）-----------
        if (routeDecision != null && !routeDecision.isFallback() && !routeDecision.isClarify()
                && shouldExecuteDirect(routeDecision)) {
            boolean continueToLlm = executeDirectRoute(requestId, chatConversation, topicId, messages, sendParams, routeDecision);
            if (!continueToLlm) {
                return;
            }
            routeScope = RouteChatScope.suppress(routeDecision);
        }
        applyRoutePluginScope(aiChatParams, routeScope);
        //update-end---author:zcode---date:20261219---for:【通用智能体】路由目标直执行（TOOL/MCP_TOOL/SUB_AGENT action/WORKFLOW）-----------
        // 打印流程耗时日志
        printChatDuration(requestId, "构造应用自定义参数完成");
        // 发消息
        //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
        //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
        sendWithDefault(requestId, chatConversation, topicId, modelId, messages, aiChatParams, sendParams.getSessionType(), generatedImageGenerator, routeScope);
        //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
        //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
    }

    /**
     * 山洪调查成果问答：向量 0.45 + 点名流域时关键词兜底；仍无命中则注入可查流域和示例问法。
     * @return true 表示已接管检索，调用方应跳过平台默认 0.75 RAG
     */
    private boolean injectSurveyKbContext(AiragApp aiApp, List<ChatMessage> messages, ChatConversation chatConversation, String topicId) {
        if (shReportKnowledgeService == null || aiApp == null) {
            return false;
        }
        if (!shReportKnowledgeService.boundToApp(aiApp.getId(), aiApp.getName(), aiApp.getKnowledgeIds())) {
            return false;
        }
        try {
            String augment = shReportKnowledgeService.chatAugment(lastUserText(messages), recentUserTexts(messages));
            if (oConvertUtils.isNotEmpty(augment)) {
                appendMessage(messages, new SystemMessage(augment), chatConversation, topicId);
            }
        } catch (Exception e) {
            log.warn("山洪调查成果检索增强失败，回退未命中引导：{}", e.getMessage());
            appendMessage(messages, new SystemMessage(ShReportKnowledgeService.buildMissHint(List.of(), true)), chatConversation, topicId);
        }
        return true;
    }

    private static String lastUserText(List<ChatMessage> messages) {
        if (messages == null) {
            return "";
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage msg = messages.get(i);
            if (msg instanceof UserMessage userMessage) {
                return userMessageText(userMessage);
            }
        }
        return "";
    }

    private static List<String> recentUserTexts(List<ChatMessage> messages) {
        List<String> out = new ArrayList<>();
        if (messages == null) {
            return out;
        }
        for (ChatMessage msg : messages) {
            if (msg instanceof UserMessage userMessage) {
                String text = userMessageText(userMessage);
                if (!text.isBlank()) {
                    out.add(text);
                }
            }
        }
        int from = Math.max(0, out.size() - 3);
        return new ArrayList<>(out.subList(from, out.size()));
    }

    private static String userMessageText(UserMessage userMessage) {
        if (userMessage == null || userMessage.contents() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Content content : userMessage.contents()) {
            if (content instanceof TextContent textContent) {
                sb.append(textContent.text());
            }
        }
        return sb.toString().trim();
    }

    /**
     * 添加插件到参数中
     *
     * @param aiChatParams
     * @param result
     */
    private void addPluginToParams(AIChatParams aiChatParams, Map<String, Object> result) {
        if (result == null) {
            return;
        }
        Map<ToolSpecification, ToolExecutor> flowsToPlugin = (Map<ToolSpecification, ToolExecutor>) result.get("pluginTool");
        String pluginId = (String) result.get("pluginId");
        if (aiChatParams.getTools() == null) {
            aiChatParams.setTools(new HashMap<>());
        }
        if (flowsToPlugin != null) {
            aiChatParams.getTools().putAll(flowsToPlugin);
        }
        if (aiChatParams.getPluginIds() == null) {
            aiChatParams.setPluginIds(new ArrayList<>());
        }
        if (oConvertUtils.isNotEmpty(pluginId)) {
            aiChatParams.getPluginIds().add(pluginId);
        }
    }

    /**
     * 封装skills参数及上下文信息
     * 当配置了skillsPath时，将skills路径设置到参数中，并将Token、后台地址、租户ID拼接到用户消息后面
     *
     * @param aiChatParams AI聊天参数
     */
    private void fillSkillsParams(AIChatParams aiChatParams) {
        if (oConvertUtils.isEmpty(aiChatConfig.getSkillsDir()) && oConvertUtils.isEmpty(aiChatConfig.getSkillsShellDir())) {
            log.info("[Skills] skillsPath OR shellSkillsDir is empty, skip skills loading");
            return;
        }
        if (oConvertUtils.isNotEmpty(aiChatConfig.getSkillsDir())){
            aiChatParams.setSkillsDir(aiChatConfig.getSkillsDir());
            log.info("[Skills] skillsDir set to: {}", aiChatParams.getSkillsDir());
        }
        if (oConvertUtils.isNotEmpty((aiChatConfig.getSkillsShellDir()))){
            aiChatParams.setSkillsShellDir(aiChatConfig.getSkillsShellDir());
            log.info("[Skills] shellSkillsDir set to: {}", aiChatParams.getSkillsShellDir());
        }

        // 注入运行时上下文：Token、后台API地址、租户ID，供Skills使用
        try {
            HttpServletRequest request = SpringContextUtils.getHttpServletRequest();
            String token = TokenUtils.getTokenByRequest(request);
            String tenantId = request.getHeader("X-Tenant-Id");
            // 从当前请求构造后台API地址
            String apiBase = CommonUtils.getBaseUrl(request);
            StringBuilder context = new StringBuilder();
            context.append("以下信息由系统自动注入，Skill执行时可直接使用：\n");
            context.append("- **API_BASE**: `").append(apiBase).append("`\n");
            if (oConvertUtils.isNotEmpty(token)) {
                context.append("- **X-Access-Token**: `").append(token).append("`\n");
            }
            if (oConvertUtils.isNotEmpty(tenantId)) {
                context.append("- **X-Tenant-Id**: `").append(tenantId).append("`\n");
            }
            aiChatParams.setSkillsContext(context.toString());
            log.info("[Skills] context injected, apiBase: {}", apiBase);
        } catch (Exception e) {
            log.warn("[Skills] Failed to inject context: {}", e.getMessage());
        }
    }

    /**
     * 处理聊天
     * 向大模型发送消息并接受响应
     *
     * @param chatConversation
     * @param topicId
     * @param modelId
     * @param messages
     * @param sessionType
     * @return
     * @author chenrui
     * @date 2025/2/25 19:24
     */
    private void sendWithDefault(String requestId, ChatConversation chatConversation, String topicId, String modelId, List<ChatMessage> messages, AIChatParams aiChatParams, String sessionType) {
        //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
        sendWithDefault(requestId, chatConversation, topicId, modelId, messages, aiChatParams, sessionType, null, null);
        //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
    }

    /**
     * 处理可延迟合并图片的流式聊天响应。
     *
     * @author scott
     * @since 2026-08-10 AI应用支持智能识别和图文混合生成
     */
    private void sendWithDefault(String requestId, ChatConversation chatConversation, String topicId, String modelId, List<ChatMessage> messages, AIChatParams aiChatParams, String sessionType, Function<String, List<String>> generatedImageGenerator) {
        sendWithDefault(requestId, chatConversation, topicId, modelId, messages, aiChatParams, sessionType, generatedImageGenerator, null);
    }

    /**
     * 带路由工具收窄范围的流式聊天响应。
     *
     * @param routeScope 路由工具收窄范围；为空表示保持原行为（默认/通用智能体加载全部工具）
     */
    private void sendWithDefault(String requestId, ChatConversation chatConversation, String topicId, String modelId, List<ChatMessage> messages, AIChatParams aiChatParams, String sessionType, Function<String, List<String>> generatedImageGenerator, RouteChatScope routeScope) {
        // 调用ai聊天
        if (null == aiChatParams) {
            aiChatParams = new AIChatParams();
        }
        HttpServletRequest httpRequest = SpringContextUtils.getHttpServletRequest();
        // 如果是默认app,加载系统默认工具
        //update-begin---author:zcode---date:20261219---for:【通用智能体】通用智能体应用同样加载系统默认工具（打开页面、统计查询、生成报告等）-----------
        if(chatConversation.getApp().getId().equals(AiAppConsts.DEFAULT_APP_ID) || GeneralAgentAppService.isGeneralAgent(chatConversation.getApp())){
        //update-end---author:zcode---date:20261219---for:【通用智能体】通用智能体应用同样加载系统默认工具（打开页面、统计查询、生成报告等）-----------
            // Security fix: 仅已登录用户可加载敏感业务工具(add_user,grant_user_roles等),匿名用户仍可正常使用AI聊天
            if (routeScope != null && !routeScope.fallbackAllTools) {
                if (routeScope.suppressTools) {
                    aiChatParams.setTools(new HashMap<>());
                } else {
                    String currentUser = getUsername(httpRequest);
                    if (oConvertUtils.isNotEmpty(currentUser)) {
                        aiChatParams.setTools(filterToolsByName(jeecgToolsProvider.getDefaultTools(), routeScope.allowedTools));
                    } else {
                        aiChatParams.setTools(new HashMap<>());
                    }
                }
            } else {
                String currentUser = getUsername(httpRequest);
                if (oConvertUtils.isNotEmpty(currentUser)) {
                    aiChatParams.setTools(jeecgToolsProvider.getDefaultTools());
                }
            }
        }
        //update-begin---author:wangshuai ---date:2026-04-15  for：Brave Search配置迁移到AiRagConfigBean，仅在联网搜索开启时注入工具-----------
        // Brave Search 联网检索工具：前端 enableSearch=true 且 apiKey 已配置时才注入
        if (Boolean.TRUE.equals(aiChatParams.getEnableSearch())) {
            Map<ToolSpecification, ToolExecutor> braveTools = BraveSearchToolBuilder.buildTools(aiRagConfigBean.getBraveSearch());
            if (!braveTools.isEmpty()) {
                Map<ToolSpecification, ToolExecutor> existing = aiChatParams.getTools();
                if (existing == null) {
                    existing = new HashMap<>();
                }
                existing.putAll(braveTools);
                aiChatParams.setTools(existing);
            }
        }
        //update-end---author:wangshuai ---date:2026-04-15  for：Brave Search配置迁移到AiRagConfigBean，仅在联网搜索开启时注入工具-----------
        if (aiChatParams.getKnowIds() == null) {
            aiChatParams.setKnowIds(chatConversation.getApp().getKnowIds());
        } else if (!aiChatParams.getKnowIds().isEmpty()) {
            List<String> merged = new ArrayList<>(aiChatParams.getKnowIds());
            List<String> appKnowIds = chatConversation.getApp().getKnowIds();
            if (appKnowIds != null) {
                merged.addAll(appKnowIds);
            }
            aiChatParams.setKnowIds(merged);
        }
        aiChatParams.setMaxMsgNumber(oConvertUtils.getInt(chatConversation.getApp().getMsgNum(), 5));
        aiChatParams.setCurrentHttpRequest(httpRequest);
        // for [QQYUN-9234] MCP服务连接关闭 - 保存参数引用用于在回调中关闭MCP连接
        final AIChatParams finalAiChatParams = aiChatParams;
        TokenStream chatStream;
        try {
            aiChatParams.setTimeout(5*30*1000);
            // 打印流程耗时日志
            printChatDuration(requestId, "开始向LLM发送消息");
            if (oConvertUtils.isNotEmpty(modelId)) {
                chatStream = aiChatHandler.chat(modelId, messages, aiChatParams);
            } else {
                chatStream = aiChatHandler.chatByDefaultModel(messages, aiChatParams);
            }
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            // for [QQYUN-9234] MCP服务连接关闭 - 异常时关闭MCP连接
            finalAiChatParams.closeMcpConnections();
            // sse
            SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
            if (null == emitter) {
                log.warn("[AI应用]接收LLM返回会话已关闭{}", requestId);
                return;
            }
            String errMsg = "调用大模型接口失败，详情请查看后台日志。";
            if(e instanceof JeecgBootException || e instanceof JeecgBootBizTipException){
                errMsg = e.getMessage();
            }
            EventData eventData = new EventData(requestId, null, EventData.EVENT_FLOW_ERROR, chatConversation.getId(), topicId);
            eventData.setData(EventFlowData.builder().success(false).message(errMsg).build());
            closeSSE(emitter, eventData);
            throw new JeecgBootBizTipException("调用大模型接口失败:" + e.getMessage());
        }

        // 发送消息给前端
        BiConsumer<String, String> send2Client = (resMessage, eventType) -> {
            eventType = oConvertUtils.isNotEmpty(eventType) ? eventType : EventData.EVENT_MESSAGE;

            EventData eventData = new EventData(requestId, null, eventType, chatConversation.getId(), topicId);
            EventMessageData messageEventData = EventMessageData.builder().message(resMessage).build();
            eventData.setData(messageEventData);
            eventData.setRequestId(requestId);
            // sse
            SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
            if (null == emitter) {
                log.warn("[AI应用]接收LLM返回会话已关闭");
                return;
            }
            sendMessage2Client(emitter, eventData);
        };

        // 解析是否显示工具调用过程（默认为true）
        boolean showToolProcess = true;
        String appMetadataStr = chatConversation.getApp().getMetadata();
        if (oConvertUtils.isNotEmpty(appMetadataStr)) {
            try {
                JSONObject appMetadataJson = JSONObject.parseObject(appMetadataStr);
                if (appMetadataJson != null && "0".equals(appMetadataJson.getString("showToolProcess"))) {
                    showToolProcess = false;
                }
            } catch (Exception ignored) {
            }
        }
        final boolean finalShowToolProcess = showToolProcess;
        //update-begin---author:wangshuai ---date:20260827  for：【LHZP-1614】【AI】工具调用名称翻译为流程名-----------
        final Map<String, String> toolDisplayNames = finalShowToolProcess ? getFlowToolDisplayNames(chatConversation.getApp()) : Collections.emptyMap();
        //update-end---author:wangshuai ---date:20260827  for：【LHZP-1614】【AI】工具调用名称翻译为流程名-----------

        //update-begin---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------
        Set<String> executedToolNames = ConcurrentHashMap.newKeySet();
        //update-end---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------

        /**
         * 是否正在思考
         */
        AtomicBoolean isThinking = new AtomicBoolean(false);
        boolean deferTextResponse = generatedImageGenerator != null;
        // ai聊天响应逻辑
        chatStream.onPartialResponse((String resMessage) -> {
            //update-begin---author:wangshuai---date:2025-11-07---for:[issues/8506]/[issues/8260]/[issues/8166]新增推理模型的支持---
            if(isThinking.get()){
                //思考过程结束
                this.sendThinkEnd(requestId, chatConversation, topicId);
                isThinking.set(false);
            }
            //update-end---author:wangshuai---date:2025-11-07---for:[issues/8506]/[issues/8260]/[issues/8166]新增推理模型的支持---
            //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
            if (!deferTextResponse) {
                send2Client.accept(resMessage, EventData.EVENT_MESSAGE);
            }
            //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
        }).beforeToolExecution(beforeToolExecution -> {
            // 监听工具执行请求（根据配置决定是否发送给前端）
            if (finalShowToolProcess) {
                ToolExecutionVo vo = ToolExecutionVo.build(beforeToolExecution);
                fillToolDisplayName(vo, toolDisplayNames);
                String execTag = JeecgTagHelper.createTag(JeecgTagHelper.TAG_JEECG_TOOL_EXEC, JSON.toJSONString(vo));
                send2Client.accept(execTag, EventData.EVENT_TOOL_EXEC_BEFORE);
            }
        }).onToolExecuted((toolExecution) -> {
            //update-begin---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------
            executedToolNames.add(toolExecution.request().name());
            //update-end---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------
            // 打印工具执行结果
            log.debug("[AI应用]工具执行结果: toolName={}, toolId={}, result={}",
                    toolExecution.request().name(),
                    toolExecution.request().id(),
                    toolExecution.result());
            // 将工具执行结果存储到消息历史中
            ToolExecutionResultMessage toolResultMessage = ToolExecutionResultMessage.from(
                    toolExecution.request(),
                    toolExecution.result()
            );
            appendMessage(messages, toolResultMessage, chatConversation, topicId);
            // 根据配置决定是否将工具调用过程发送给前端
            if (finalShowToolProcess) {
                ToolExecutionVo vo = ToolExecutionVo.build(toolExecution);
                fillToolDisplayName(vo, toolDisplayNames);
                String execTag = JeecgTagHelper.createTag(JeecgTagHelper.TAG_JEECG_TOOL_EXEC, JSON.toJSONString(vo));
                send2Client.accept(execTag, EventData.EVENT_TOOL_EXEC_DONE);
                //update-begin---author:scott ---date:20260810  for：AI应用思考过程隐藏工具执行原始数据-----------
                if (!isThinking.get()) {
                    send2Client.accept(execTag, EventData.EVENT_MESSAGE);
                }
                //update-end---author:scott ---date:20260810  for：AI应用思考过程隐藏工具执行原始数据-----------
            }
        }).onIntermediateResponse((chatResponse) -> {
            // 中间响应：包含tool_calls的AI消息
            AiMessage aiMessage = chatResponse.aiMessage();
            if (aiMessage != null && oConvertUtils.isObjectNotEmpty(aiMessage.toolExecutionRequests())) {
                // 保存包含工具调用请求的AI消息
                log.debug("[AI应用]保存包含工具调用的AI消息: toolCallsCount={}", aiMessage.toolExecutionRequests().size());
                appendMessage(messages, aiMessage, chatConversation, topicId);
            }
        }).onPartialThinking((partialThinking) -> {
            try {
                if (!Boolean.TRUE.equals(finalAiChatParams.getReturnThinking())) {
                    return;
                }
                if (oConvertUtils.isEmpty(partialThinking)) {
                    return;
                }
                isThinking.set(true);
                String text = partialThinking.text();
                // 构造事件数据（EVENT_THINKING 以便前端统一处理）
                EventData thinkingEvent = new EventData(requestId, null, EventData.EVENT_THINKING, chatConversation.getId(), topicId);
                thinkingEvent.setData(EventMessageData.builder().message(text).build());
                thinkingEvent.setRequestId(requestId);
                // 获取当前缓存的 emitter
                SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
                if (null == emitter) {
                    log.warn("[AI应用]思考过程发送失败，SSE 已关闭: {}", requestId);
                    return;
                }
                // 发送给客户端并缓存历史
                sendMessage2Client(emitter, thinkingEvent);
            } catch (Exception e) {
                log.error("发送思考过程异常", e);
            }
        }).onCompleteResponse((responseMessage) -> {
            // 打印流程耗时日志
            printChatDuration(requestId, "LLM输出消息完成");
            //update-begin---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------
            saveMemoryAfterVariableUpdate(chatConversation.getApp(), messages, executedToolNames);
            //update-end---author:wangshuai ---date:20260804  for：【LHZP-1591】智普模型单轮只调用变量工具时兜底写入记忆库-----------
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
            // for [QQYUN-9234] MCP服务连接关闭 - 聊天完成时关闭MCP连接
            finalAiChatParams.closeMcpConnections();
            // 记录ai的回复
            AiMessage aiMessage = responseMessage.aiMessage();
            FinishReason finishReason = responseMessage.finishReason();
            String respText = aiMessage.text();
            // sse
            SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
            if (null == emitter) {
                log.warn("[AI应用]接收LLM返回会话已关闭");
                return;
            }
            if (FinishReason.STOP.equals(finishReason) || null == finishReason) {
                // 正常结束
                EventData eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
                //update-begin---author:scott ---date:20260919  for：AI助手页前端展示token消耗，MESSAGE_END携带本轮用量-----------
                // 本轮 token 用量：模型返回真实用量优先，未返回时按字符数估算（约2字符/1token）
                TokenUsage tokenUsage = responseMessage.tokenUsage();
                JSONObject usage = new JSONObject();
                if (tokenUsage != null && tokenUsage.totalTokenCount() != null && tokenUsage.totalTokenCount() > 0) {
                    usage.put("inputTokens", tokenUsage.inputTokenCount() == null ? 0 : tokenUsage.inputTokenCount());
                    usage.put("outputTokens", tokenUsage.outputTokenCount() == null ? 0 : tokenUsage.outputTokenCount());
                    usage.put("totalTokens", tokenUsage.totalTokenCount());
                } else {
                    int inChars = 0;
                    for (ChatMessage m : messages) {
                        inChars += chatMessageText(m).length();
                    }
                    int outChars = respText == null ? 0 : respText.length();
                    usage.put("inputTokens", Math.round(inChars / 2.0));
                    usage.put("outputTokens", Math.round(outChars / 2.0));
                    usage.put("totalTokens", Math.round((inChars + outChars) / 2.0));
                    usage.put("estimated", true);
                }
                accumulateSessionUsage(chatConversation, usage);
                eventData.setData(usage);
                //update-end---author:scott ---date:20260919  for：AI助手页前端展示token消耗，MESSAGE_END携带本轮用量-----------
                //update-begin---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
                if (deferTextResponse) {
                    String sanitizedText = imageGenerationContentAssembler.removeGeneratedImageMarkdown(aiMessage == null ? null : aiMessage.text());
                    String mixedContent = imageGenerationContentAssembler.mergeGeneratedImages(sanitizedText, generatedImageGenerator.apply(sanitizedText));
                    send2Client.accept(mixedContent, EventData.EVENT_MESSAGE);
                    aiMessage = imageGenerationContentAssembler.replaceAiMessageContent(aiMessage, mixedContent);
                }
                //update-end---author:scott ---date:20260810  for：AI应用支持智能识别和图文混合生成-----------
                appendMessage(messages, aiMessage, chatConversation, topicId);
                // 保存会话
                //update-begin---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
                saveChatConversation(chatConversation, false, httpRequest, sessionType);
                //update-end---author:wangshuai---date:2025-12-10---for:【QQYUN-14127】【AI】AI应用门户---
                closeSSE(emitter, eventData);
            } else if (FinishReason.LENGTH.equals(finishReason)) {
                // 上下文长度超过限制
                log.error("调用模型异常:上下文长度超过限制:{}", responseMessage.tokenUsage());
                EventData eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
                eventData.setData(EventMessageData.builder().message("\n上下文长度超过限制，请调整模型最大Tokens").build());
                sendMessage2Client(emitter, eventData);
                eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
                closeSSE(emitter, eventData);
            } else {
                // 异常结束
                log.error("调用模型异常:" + respText);
                if (respText.contains("insufficient Balance")) {
                    respText = "大语言模型账号余额不足!";
                }
                EventData eventData = new EventData(requestId, null, EventData.EVENT_FLOW_ERROR, chatConversation.getId(), topicId);
                eventData.setData(EventFlowData.builder().success(false).message(respText).build());
                closeSSE(emitter, eventData);
            }
        }).onError((Throwable error) -> {
            // 打印流程耗时日志
            printChatDuration(requestId, "LLM输出消息异常");
            AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
            // for [QQYUN-9234] MCP服务连接关闭 - 聊天异常时关闭MCP连接
            finalAiChatParams.closeMcpConnections();
            // sse
            SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
            if (null == emitter) {
                log.warn("[AI应用]接收LLM返回会话已关闭{}", requestId);
                return;
            }
            log.error(error.getMessage(), error);
            String errMsg = error.getMessage();
            if (errMsg != null && errMsg.contains("timeout")) {
                //update-begin---author:chenrui ---date:20250425  for：[QQYUN-12203]AI 聊天，超时或者服务器报错，给个友好提示------------
                errMsg = "当前用户较多，排队中，请稍后再试！";
                EventData eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
                eventData.setData(EventMessageData.builder().message("\n" + errMsg).build());
                sendMessage2Client(emitter, eventData);
                eventData = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
                closeSSE(emitter, eventData);
                //update-end---author:chenrui ---date:20250425  for：[QQYUN-12203]AI 聊天，超时或者服务器报错，给个友好提示------------
            } else {
                errMsg = "调用大模型接口失败，详情请查看后台日志。";
                boolean isFindErrorMsg = false;
                // 根据常见异常关键字做细致翻译
                for (Map.Entry<String, String> entry : AIChatHandler.MODEL_ERROR_MAP.entrySet()) {
                    String key = entry.getKey();
                    String value = entry.getValue();
                    if (error.getMessage().contains(key)) {
                        errMsg = value;
                        isFindErrorMsg = true;
                    }
                }
                String message = error.getMessage();
                if(!isFindErrorMsg && message.contains("error")) {
                    errMsg = JSONObject.parseObject(message).get("error").toString();
                }
                EventData eventData = new EventData(requestId, null, EventData.EVENT_FLOW_ERROR, chatConversation.getId(), topicId);
                eventData.setData(EventFlowData.builder().success(false).message(errMsg).build());
                closeSSE(emitter, eventData);
            }
        }).start();
    }

    /**
     * 发送思考过程结束
     * 
     * @param requestId
     * @param chatConversation
     * @param topicId
     */
    private void sendThinkEnd(String requestId, ChatConversation chatConversation, String topicId) {
        EventData eventData = new EventData(requestId, null, EventData.EVENT_THINKING_END, chatConversation.getId(), topicId);
        EventMessageData messageEventData = EventMessageData.builder().message("").build();
        eventData.setData(messageEventData);
        eventData.setRequestId(requestId);
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        if (null == emitter) {
            log.warn("[AI应用]接收LLM返回会话已关闭");
            return;
        }
        sendMessage2Client(emitter, eventData);
    }

    /**
     * 发送消息到客户端
     *
     * @param emitter
     * @param eventData
     * @author chenrui
     * @date 2025/4/22 19:58
     */
    private static void sendMessage2Client(SseEmitter emitter, EventData eventData) {
        try {
            log.debug("发送消息:{}", eventData.getRequestId());
            String eventStr = JSONObject.toJSONString(eventData);
            log.debug("[AI应用]接收LLM返回消息:{}", eventStr);
            emitter.send(SseEmitter.event().data(eventStr));
            List<EventData> historyMsg = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, eventData.getRequestId());
            if (null == historyMsg) {
                historyMsg = new CopyOnWriteArrayList<>();
                AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, eventData.getRequestId(), historyMsg);
            }
            historyMsg.add(eventData);
        } catch (IOException e) {
            log.error("发送消息失败", e);
        }
    }

    /**
     * 发送聊天返回结果
     *
     * @author chenrui
     * @date 2025/2/28 11:05
     */
    private static class ChatResult {
        public final SseEmitter emitter;
        public final AiragModel chatModel;

        public ChatResult(SseEmitter emitter, AiragModel chatModel) {
            this.emitter = emitter;
            this.chatModel = chatModel;
        }
    }


    /**
     * 总结会话标题
     * 几个问题: <br/>
     * 1. 如果在发消息时同步总结会话标题,会导致接口很慢甚至超时.
     * 2. 但如果异步更新会话标题会导致消息记录丢失(不全)或者标题丢失,需要写很多逻辑去保证最终一致
     * so 暂时先不用AI更新会话标题. 后期如果需要单独再增加一个接口,由前端调用或者在第一次消息接收完成后再异步更新
     *
     * @param chatConversation
     * @param question
     * @param modelId
     * @return
     * @author chenrui
     * @date 2025/2/25 17:12
     */
    protected void summaryConversationTitle(ChatConversation chatConversation, String question, String modelId) {
        if (oConvertUtils.isEmpty(chatConversation.getId())) {
            return;
        }
        final String summaryUser = currentChatUserKey();
        final String summaryConvId = chatConversation.getId();
        if (oConvertUtils.isEmpty(summaryUser)) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            List<ChatMessage> messages = new LinkedList<>();
            String systemMsgStr = "根据用户的问题,总结会话标题.\n" + "要求如下:\n" + "1. 使用中文回答.\n" + "2. 标题长度控制在5个汉字10个英文字符以内\n" + "3. 直接回复会话标题,不要有其他任何无关描述\n" + "4. 如果无法总结,回复不知道\n";
            messages.add(new SystemMessage(systemMsgStr));
            messages.add(new UserMessage(question));
            String summaryTitle;
            try {
                summaryTitle = aiChatHandler.completions(modelId, messages, null);
                log.info("总结会话完成{}", summaryTitle);
                if (summaryTitle.equalsIgnoreCase("不知道")) {
                    summaryTitle = "";
                }
            } catch (Exception e) {
                log.warn("AI总结会话失败" + e.getMessage(), e);
                summaryTitle = "";
            }
            // 更新会话标题（统一会话存储）
            final String finalSummaryTitle = summaryTitle;
            unifiedChatSessionStore.update(summaryUser, summaryConvId, session -> {
                if (oConvertUtils.isEmpty(session.getString("title"))) {
                    if (oConvertUtils.isNotEmpty(finalSummaryTitle)) {
                        session.put("title", finalSummaryTitle);
                    } else {
                        int maxLength = AiAppConsts.CONVERSATION_MAX_TITLE_LENGTH;
                        session.put("title", question.length() > maxLength ? question.substring(0, maxLength) : question);
                    }
                }
            });
        });
    }

    /**
     * 智普模型仅调用变量工具时，将本轮用户信息兜底写入记忆库。
     *
     * @param aiApp            AI应用
     * @param messages         本轮消息
     * @param executedToolNames 已执行工具名称
     * @author wangshuai
     * @since 2026-08-04 LHZP-1591
     */
    private void saveMemoryAfterVariableUpdate(AiragApp aiApp, List<ChatMessage> messages, Set<String> executedToolNames) {
        if (aiApp == null || oConvertUtils.isEmpty(aiApp.getMemoryId())
                || (!AiAppConsts.IZ_OPEN_MEMORY.equals(aiApp.getIzOpenMemory()) && aiApp.getIzOpenMemory() != null)
                || !executedToolNames.contains("update_variable") || executedToolNames.contains("add_memory")) {
            return;
        }
        String userContent = messages.stream()
                .filter(UserMessage.class::isInstance)
                .map(UserMessage.class::cast)
                .reduce((first, second) -> second)
                .map(userMessage -> userMessage.contents().stream()
                        .filter(TextContent.class::isInstance)
                        .map(TextContent.class::cast)
                        .map(TextContent::text)
                        .collect(Collectors.joining("\n")))
                .orElse("");
        if (oConvertUtils.isEmpty(userContent)) {
            return;
        }
        try {
            AiragKnowledgeDoc memoryDoc = new AiragKnowledgeDoc();
            memoryDoc.setKnowledgeId(aiApp.getMemoryId());
            memoryDoc.setTitle(userContent.length() > 20 ? userContent.substring(0, 20) : userContent);
            memoryDoc.setContent(userContent);
            memoryDoc.setType(LLMConsts.KNOWLEDGE_DOC_TYPE_TEXT);
            IAiragKnowledgeDocService knowledgeDocService = SpringContextUtils.getBean(IAiragKnowledgeDocService.class);
            knowledgeDocService.editDocument(memoryDoc);
            log.info("[AI应用][LHZP-1591] 变量更新后兜底写入记忆库成功, memoryId={}", aiApp.getMemoryId());
        } catch (Exception e) {
            log.error("[AI应用][LHZP-1591] 变量更新后兜底写入记忆库失败, memoryId={}", aiApp.getMemoryId(), e);
        }
    }

    /**
     * 匿名访问安全校验（issues/9787）
     * 匿名用户必须指定一个"已发布"的AI应用并携带正确的分享令牌，禁止回退默认应用、禁止访问未发布/不存在的应用；
     * 登录用户不受任何影响。
     *
     * @param app        按appId查询到的应用（可能为空）
     * @param hasAppId   请求是否携带了appId
     * @param shareToken 分享令牌
     * @author scott
     * @since 2026-07-21 【issues/9787】AI聊天匿名接口安全加固
     */
    private void checkAnonymousShareAccess(AiragApp app, boolean hasAppId, String shareToken) {
        // 登录用户走原有逻辑，直接放行
        if (oConvertUtils.isNotEmpty(getUsername(null))) {
            return;
        }
        // 匿名：必须携带appId，禁止回退默认应用刷默认模型额度
        if (!hasAppId) {
            throw new JeecgBootException("请通过分享链接访问");
        }
        // 匿名：必须携带分享令牌
        if (oConvertUtils.isEmpty(shareToken)) {
            throw new JeecgBootException("请通过分享链接访问");
        }
        // 匿名：应用必须存在、已发布且令牌匹配（统一文案，不区分具体原因，防止探测）
        if (app == null
                || !AiAppConsts.STATUS_RELEASE.equals(app.getStatus())
                || !shareToken.equals(app.getShareToken())) {
            throw new JeecgBootException("分享链接无效或已取消发布");
        }
    }

    @Override
    public void validateAnonymousShareAccess(String appId, String shareToken) {
        AiragApp app = null;
        if (oConvertUtils.isNotEmpty(appId)) {
            app = airagAppMapper.getByIdIgnoreTenant(appId);
        }
        checkAnonymousShareAccess(app, oConvertUtils.isNotEmpty(appId), shareToken);
    }

    /**
     * 元数据白名单key：聊天页仅需这些配置（issues/9787）
     */
    private static final Set<String> SHARE_METADATA_KEYS = new HashSet<>(Arrays.asList(
            AiAppConsts.APP_METADATA_FLOW_INPUTS, "multiSession", "izDraw", "defaultSelect", "drawModelId", "modelInfo"));

    /**
     * 构建分享视图对象：只保留前端聊天页必需字段（issues/9787）
     *
     * @param app 应用实体
     * @return 分享视图对象
     * @author scott
     * @since 2026-07-21 【issues/9787】init接口返回最小化VO
     */
    private AiragAppShareInfoVO buildShareInfoVO(AiragApp app) {
        AiragAppShareInfoVO vo = new AiragAppShareInfoVO();
        vo.setId(app.getId());
        vo.setShareToken(app.getShareToken());
        vo.setName(app.getName());
        vo.setDescr(app.getDescr());
        vo.setIcon(app.getIcon());
        vo.setType(app.getType());
        vo.setPrologue(app.getPrologue());
        vo.setPresetQuestion(app.getPresetQuestion());
        vo.setQuickCommand(app.getQuickCommand());
        vo.setMetadata(filterShareMetadata(app.getMetadata()));
        return vo;
    }

    /**
     * 元数据按白名单key过滤重组，不原样透传（issues/9787）
     *
     * @param metadata 原元数据JSON串
     * @return 过滤后的元数据JSON串
     * @author scott
     * @since 2026-07-21 【issues/9787】init接口返回最小化VO
     */
    private String filterShareMetadata(String metadata) {
        if (oConvertUtils.isEmpty(metadata)) {
            return null;
        }
        JSONObject source = JSONObject.parseObject(metadata);
        JSONObject target = new JSONObject();
        for (String key : SHARE_METADATA_KEYS) {
            if (source.containsKey(key)) {
                target.put(key, source.get(key));
            }
        }
        return target.toJSONString();
    }

    /**
     * 获取用户名
     *
     * @param httpRequest
     * @return
     * @author chenrui
     * @date 2025/3/27 15:05
     */
    /**
     * 登录用户页面选择的模型。匿名忽略，防止未登录分享页刷模型额度。
     */
    private String resolvePageModelId(ChatSendParams sendParams) {
        if (sendParams == null || oConvertUtils.isEmpty(sendParams.getModelId())) {
            return null;
        }
        if (oConvertUtils.isEmpty(getUsername(SpringContextUtils.getHttpServletRequest()))) {
            return null;
        }
        return sendParams.getModelId();
    }

    // ============================================================ 【对话融合】思考模式 / 统一会话用量 ============================================================

    /** 思考强度：off 关闭 / low 低 / medium 中 / high 高（兼容旧值 standard→medium、deep→high） */
    static String normalizeThoughtLevel(String raw) {
        if (raw == null) {
            return "off";
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if ("standard".equals(t)) {
            return "medium";
        }
        if ("deep".equals(t)) {
            return "high";
        }
        if ("off".equals(t) || "low".equals(t) || "medium".equals(t) || "high".equals(t)) {
            return t;
        }
        return "off";
    }

    private String resolveThoughtLevel(ChatSendParams sendParams, JSONObject session) {
        if (sendParams != null && sendParams.getThoughtLevel() != null) {
            return normalizeThoughtLevel(sendParams.getThoughtLevel());
        }
        if (sendParams != null && sendParams.getEnableThink() != null) {
            return Boolean.TRUE.equals(sendParams.getEnableThink()) ? "medium" : "off";
        }
        if (session != null && session.getString("thoughtLevel") != null) {
            return normalizeThoughtLevel(session.getString("thoughtLevel"));
        }
        return "off";
    }

    private String resolveSessionThought(ChatConversation conversation, ChatSendParams sendParams) {
        JSONObject session = conversation == null ? null : conversation.getSessionJson();
        return resolveThoughtLevel(sendParams, session);
    }

    /** 应用思考强度：off 关闭；low/medium/high 透传 returnThinking / noThinking，high 额外注入可配置的深度思考提示词 */
    private void applyThoughtToParams(ChatConversation conversation, ChatSendParams sendParams,
                                      List<ChatMessage> messages, String topicId, AIChatParams aiChatParams) {
        String thought = resolveSessionThought(conversation, sendParams);
        boolean showThinking = !"off".equals(thought);
        aiChatParams.setReturnThinking(showThinking);
        aiChatParams.setNoThinking(!showThinking);
        if ("high".equals(thought)) {
            String deepPrompt = loadDeepThinkPrompt();
            if (oConvertUtils.isNotEmpty(deepPrompt)) {
                appendMessage(messages, SystemMessage.from(deepPrompt), conversation, topicId);
            }
        }
    }

    private String loadDeepThinkPrompt() {
        if (oConvertUtils.isEmpty(deepThinkPromptAppId) || airagAppMapper == null) {
            return null;
        }
        try {
            AiragApp app = airagAppMapper.getByIdIgnoreTenant(deepThinkPromptAppId);
            return app == null ? null : app.getPrompt();
        } catch (Exception e) {
            log.warn("[对话融合]读取深度思考提示词失败 id={}: {}", deepThinkPromptAppId, e.getMessage());
            return null;
        }
    }

    /** 把本轮 LLM 用量累计到统一会话 usage 节点 */
    private void accumulateSessionUsage(ChatConversation conversation, JSONObject roundUsage) {
        if (conversation == null || roundUsage == null || conversation.getSessionJson() == null) {
            return;
        }
        JSONObject session = conversation.getSessionJson();
        JSONObject usage = session.getJSONObject("usage");
        if (usage == null) {
            usage = new JSONObject(true);
            usage.put("calls", 0);
            usage.put("inputTokens", 0L);
            usage.put("outputTokens", 0L);
            usage.put("totalTokens", 0L);
        }
        long in = roundUsage.getLongValue("inputTokens");
        long out = roundUsage.getLongValue("outputTokens");
        long total = roundUsage.getLongValue("totalTokens");
        if (total <= 0) {
            total = in + out;
        }
        usage.put("calls", usage.getIntValue("calls") + 1);
        usage.put("inputTokens", usage.getLongValue("inputTokens") + in);
        usage.put("outputTokens", usage.getLongValue("outputTokens") + out);
        usage.put("totalTokens", usage.getLongValue("inputTokens") + usage.getLongValue("outputTokens"));
        if (roundUsage.getBooleanValue("estimated")) {
            usage.put("estimated", true);
        }
        usage.put("updateTime", System.currentTimeMillis());
        session.put("usage", usage);
    }

    // ============================================================ 【通用智能体】分层意图路由接入 ============================================================

    /** 路由工具收窄范围；null 表示保持原行为（加载全部工具） */
    private static class RouteChatScope {
        boolean fallbackAllTools;
        boolean suppressTools;
        List<String> allowedTools = Collections.emptyList();
        List<String> allowedPluginIds = Collections.emptyList();

        static RouteChatScope suppress(RouteDecision decision) {
            RouteChatScope scope = new RouteChatScope();
            ToolScope toolScope = decision == null ? null : decision.getToolScope();
            if (toolScope != null) {
                scope.allowedTools = toolScope.getTools() == null ? Collections.emptyList() : toolScope.getTools();
                scope.allowedPluginIds = toolScope.getMcpPluginIds() == null ? Collections.emptyList() : toolScope.getMcpPluginIds();
            }
            scope.suppressTools = true;
            return scope;
        }
    }

    private boolean isRoutingEnabled(AiragApp aiApp) {
        if (agentRouterService == null || agentRouterProperties == null || !agentRouterProperties.isEnabled() || aiApp == null) {
            return false;
        }
        if (oConvertUtils.isEmpty(aiApp.getMetadata())) {
            return false;
        }
        try {
            JSONObject metadata = JSONObject.parseObject(aiApp.getMetadata());
            return metadata != null && "1".equals(metadata.getString(RouteConstants.APP_METADATA_AGENT_ROUTER));
        } catch (Exception e) {
            return false;
        }
    }

    private RouteDecision resolveRouteDecision(AiragApp aiApp, ChatConversation chatConversation, String topicId,
                                               List<ChatMessage> messages, ChatSendParams sendParams, String username) {
        if (!isRoutingEnabled(aiApp)) {
            return null;
        }
        try {
            RouteContext ctx = new RouteContext();
            ctx.setConversationId(chatConversation.getId());
            ctx.setUserId(username);
            ctx.setUserMessage(sendParams.getContent());
            ctx.setPagePath(sendParams.getPagePath());
            if (sendParams.getPageContext() != null) {
                ctx.setPageContext(new LinkedHashMap<>(sendParams.getPageContext()));
            }
            ctx.setSessionType(sendParams.getSessionType());
            ctx.setDirectRouteCode(sendParams.getRouteCode());
            ctx.setDirectRouteArgs(sendParams.getRouteArgs());
            ctx.setModelId(resolvePageModelId(sendParams));
            ctx.setRecentTurns(buildRecentTurns(messages));
            // 报告上下文（统一会话 reportContext）：用于「那大崖沟呢」「改一下第 5 章」等指代消解
            String owner = unifiedChatSessionStore.ownerOf(chatConversation.getId());
            JSONObject reportCtx = unifiedChatSessionStore.getReportContext(
                    oConvertUtils.isNotEmpty(owner) ? owner : username, chatConversation.getId());
            if (reportCtx != null && !reportCtx.isEmpty()) {
                ctx.setReportContext(new LinkedHashMap<>(reportCtx));
                Map<String, Object> pageCtx = ctx.safePageContext();
                if (!pageCtx.containsKey("boundWatershed") && oConvertUtils.isNotEmpty(reportCtx.getString("lymc"))) {
                    pageCtx.put("boundWatershed", reportCtx.getString("lymc"));
                }
                if (!pageCtx.containsKey("boundLybm") && oConvertUtils.isNotEmpty(reportCtx.getString("lybm"))) {
                    pageCtx.put("boundLybm", reportCtx.getString("lybm"));
                }
                if (!pageCtx.containsKey("batchNo") && oConvertUtils.isNotEmpty(reportCtx.getString("batchNo"))) {
                    pageCtx.put("batchNo", reportCtx.getString("batchNo"));
                }
                ctx.setPageContext(pageCtx);
            }
            return agentRouterService.route(ctx);
        } catch (Exception e) {
            log.warn("[通用智能体]意图路由异常，回退现有 LLM+工具循环: {}", e.getMessage(), e);
            return null;
        }
    }

    private List<String> buildRecentTurns(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return Collections.emptyList();
        }
        int limit = 0;
        try {
            Integer configured = agentRouterService.loadSnapshot().getSettings()
                    .getInt(RouteConstants.CFG_RECENT_TURNS_LIMIT);
            if (configured != null) {
                limit = configured;
            }
        } catch (Exception ignored) {
        }
        if (limit <= 0) {
            return Collections.emptyList();
        }
        List<String> turns = new ArrayList<>();
        int lastUserIndex = -1;
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i) instanceof UserMessage) {
                lastUserIndex = i;
            }
        }
        for (int i = 0; i < messages.size(); i++) {
            ChatMessage message = messages.get(i);
            if (message instanceof SystemMessage || message instanceof ToolExecutionResultMessage) {
                continue;
            }
            if (message instanceof UserMessage && i == lastUserIndex) {
                continue;
            }
            String text;
            if (message instanceof UserMessage userMessage) {
                text = userMessageText(userMessage);
            } else if (message instanceof AiMessage aiMessage) {
                text = StringUtils.defaultString(aiMessage.text());
            } else {
                continue;
            }
            if (StringUtils.isBlank(text)) {
                continue;
            }
            String trimmed = text.trim();
            if (trimmed.length() > 500) {
                trimmed = trimmed.substring(0, 500) + "...";
            }
            turns.add(message instanceof UserMessage ? "user: " + trimmed : "assistant: " + trimmed);
        }
        if (turns.size() > limit) {
            return new ArrayList<>(turns.subList(turns.size() - limit, turns.size()));
        }
        return turns;
    }

    private RouteChatScope buildRouteScope(RouteDecision decision) {
        if (decision == null || decision.isFallback()) {
            return null;
        }
        RouteChatScope scope = new RouteChatScope();
        ToolScope toolScope = decision.getToolScope();
        if (toolScope != null) {
            scope.allowedTools = toolScope.getTools() == null ? Collections.emptyList() : toolScope.getTools();
            scope.allowedPluginIds = toolScope.getMcpPluginIds() == null ? Collections.emptyList() : toolScope.getMcpPluginIds();
        }
        return scope;
    }

    private void applyRoutePluginScope(AIChatParams aiChatParams, RouteChatScope routeScope) {
        if (aiChatParams == null || routeScope == null || routeScope.fallbackAllTools) {
            return;
        }
        if (routeScope.suppressTools) {
            aiChatParams.setPluginIds(null);
            return;
        }
        List<String> current = aiChatParams.getPluginIds();
        if (current == null || current.isEmpty()) {
            return;
        }
        List<String> filtered = new ArrayList<>();
        for (String pluginId : current) {
            if (routeScope.allowedPluginIds.contains(pluginId)) {
                filtered.add(pluginId);
            }
        }
        aiChatParams.setPluginIds(filtered.isEmpty() ? null : filtered);
    }

    private void appendRouteArgsContext(List<ChatMessage> messages, ChatConversation chatConversation, String topicId, RouteDecision decision) {
        try {
            String template = agentRouterService.loadSnapshot().getSettings()
                    .getString(RouteConstants.CFG_ROUTE_ARGS_TEMPLATE);
            if (StringUtils.isBlank(template)) {
                return;
            }
            String prompt = template.replace("{routeCode}", StringUtils.defaultString(decision.getRouteCode()))
                    .replace("{args}", JSON.toJSONString(decision.getArgs()));
            appendMessage(messages, new SystemMessage(prompt), chatConversation, topicId);
        } catch (Exception e) {
            log.warn("[通用智能体]追加路由参数上下文失败: {}", e.getMessage());
        }
    }

    private Map<ToolSpecification, ToolExecutor> filterToolsByName(Map<ToolSpecification, ToolExecutor> all, List<String> allowedNames) {
        Map<ToolSpecification, ToolExecutor> filtered = new LinkedHashMap<>();
        if (all == null || all.isEmpty() || allowedNames == null || allowedNames.isEmpty()) {
            return filtered;
        }
        for (Map.Entry<ToolSpecification, ToolExecutor> entry : all.entrySet()) {
            ToolSpecification spec = entry.getKey();
            if (spec != null && allowedNames.contains(spec.name())) {
                filtered.put(spec, entry.getValue());
            }
        }
        return filtered;
    }

    private boolean shouldExecuteDirect(RouteDecision decision) {
        if (decision == null || decision.isFallback() || decision.isClarify()) {
            return false;
        }
        String targetType = decision.getTargetType();
        if (RouteConstants.TARGET_TOOL.equalsIgnoreCase(targetType)
                || RouteConstants.TARGET_MCP_TOOL.equalsIgnoreCase(targetType)
                || RouteConstants.TARGET_WORKFLOW.equalsIgnoreCase(targetType)) {
            return true;
        }
        if (RouteConstants.TARGET_SUB_AGENT.equalsIgnoreCase(targetType)) {
            ToolScope scope = decision.getToolScope();
            if (scope == null) {
                return false;
            }
            String action = decision.getArgs() == null || decision.getArgs().get("action") == null
                    ? null : String.valueOf(decision.getArgs().get("action"));
            return action != null && (scope.getActionToolMap().containsKey(action)
                    || scope.getDirectNoToolActions().contains(action));
        }
        return false;
    }

    /**
     * 执行路由直通目标并发送工具事件；返回 false 表示本轮已直接结束（错误或已发送提示）。
     */
    private boolean executeDirectRoute(String requestId, ChatConversation chatConversation, String topicId,
                                       List<ChatMessage> messages, ChatSendParams sendParams, RouteDecision decision) {
        String targetType = decision.getTargetType();
        String action = decision.getArgs() == null || decision.getArgs().get("action") == null
                ? null : String.valueOf(decision.getArgs().get("action"));
        ToolScope scope = decision.getToolScope();
        String toolName = decision.getTargetId();
        String execType = targetType;
        if (RouteConstants.TARGET_SUB_AGENT.equalsIgnoreCase(targetType)) {
            if (scope != null && action != null && scope.getDirectNoToolActions().contains(action)) {
                // 不需要工具的动作（如绑定流域回执）：由对话模型按 execution_prompt 回复，工具收窄为空
                return true;
            }
            if (scope != null && action != null && scope.getActionToolMap().containsKey(action)) {
                toolName = scope.getActionToolMap().get(action);
                execType = RouteConstants.TARGET_TOOL;
            }
        }
        Map<String, Object> args = decision.getArgs() == null ? new LinkedHashMap<>() : decision.getArgs();
        String argsJson = JSON.toJSONString(args);
        if (routeToolExecutor == null) {
            sendDirectAssistantText(requestId, chatConversation, topicId, messages, sendParams,
                    toolUnavailableText(decision, null));
            return false;
        }
        String toolCallId = UUIDGenerator.generate();
        boolean showProcess = showToolProcess(chatConversation.getApp());
        Map<String, String> displayNames = showProcess ? getFlowToolDisplayNames(chatConversation.getApp()) : Collections.emptyMap();
        if (showProcess) {
            ToolExecutionVo before = ToolExecutionVo.build(toolCallId, toolName, argsJson, null);
            before.setLoading(true);
            fillToolDisplayName(before, displayNames);
            emitToolExecEvent(requestId, chatConversation, topicId, EventData.EVENT_TOOL_EXEC_BEFORE, before);
        }
        RouteToolExecutor.Outcome outcome = routeToolExecutor.execute(execType, toolName, scope, args, chatConversation.getId());
        if (showProcess) {
            ToolExecutionVo done = ToolExecutionVo.build(toolCallId, toolName, argsJson, outcome.getResultText());
            done.setLoading(false);
            done.setHasError(!outcome.isOk());
            fillToolDisplayName(done, displayNames);
            emitToolExecEvent(requestId, chatConversation, topicId, EventData.EVENT_TOOL_EXEC_DONE, done);
        }
        if (!outcome.isOk()) {
            String errorText = RouteConstants.TARGET_MCP_TOOL.equalsIgnoreCase(targetType)
                    && StringUtils.isNotBlank(outcome.getErrorMessage())
                    ? outcome.getErrorMessage()
                    : toolUnavailableText(decision, outcome.getErrorMessage());
            sendDirectAssistantText(requestId, chatConversation, topicId, messages, sendParams, errorText);
            return false;
        }
        // 将工具结果作为最后一条用户消息交给对话模型组织最终回复（工具结果消息不能作为初始输入的最后一条消息，且不写入会话历史）
        JSONObject toolPayload = new JSONObject(true);
        toolPayload.put("tool", outcome.getToolName());
        toolPayload.put("input", args);
        toolPayload.put("result", StringUtils.defaultString(outcome.getResultText()));
        messages.add(UserMessage.from(toolPayload.toJSONString()));
        return true;
    }

    private void emitToolExecEvent(String requestId, ChatConversation chatConversation, String topicId, String event, ToolExecutionVo vo) {
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        if (emitter == null) {
            return;
        }
        String execTag = JeecgTagHelper.createTag(JeecgTagHelper.TAG_JEECG_TOOL_EXEC, JSON.toJSONString(vo));
        EventData eventData = new EventData(requestId, null, event, chatConversation.getId(), topicId);
        eventData.setData(EventMessageData.builder().message(execTag).build());
        eventData.setRequestId(requestId);
        sendMessage2Client(emitter, eventData);
    }

    private boolean showToolProcess(AiragApp app) {
        if (app == null || oConvertUtils.isEmpty(app.getMetadata())) {
            return true;
        }
        try {
            JSONObject metadata = JSONObject.parseObject(app.getMetadata());
            return metadata == null || !"0".equals(metadata.getString("showToolProcess"));
        } catch (Exception e) {
            return true;
        }
    }

    private String toolUnavailableText(RouteDecision decision, String fallback) {
        try {
            String template = agentRouterService.loadSnapshot().getSettings()
                    .getString(RouteConstants.CFG_TOOL_UNAVAILABLE_TEMPLATE);
            if (StringUtils.isNotBlank(template)) {
                return template.replace("{route}", StringUtils.defaultString(decision.getRouteCode()));
            }
        } catch (Exception ignored) {
        }
        return StringUtils.defaultIfBlank(fallback, StringUtils.defaultString(decision.getRouteCode()));
    }

    private void sendRouteClarify(String requestId, ChatConversation chatConversation, String topicId,
                                  List<ChatMessage> messages, ChatSendParams sendParams, RouteDecision decision) {
        String question = decision.getClarify() == null ? "" : StringUtils.defaultString(decision.getClarify().getQuestion());
        appendMessage(messages, AiMessage.from(question), chatConversation, topicId);
        saveChatConversation(chatConversation, false, SpringContextUtils.getHttpServletRequest(), sendParams.getSessionType());
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        if (emitter == null) {
            log.warn("[通用智能体]澄清事件发送失败，SSE 已关闭: {}", requestId);
            return;
        }
        EventData messageEvent = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
        messageEvent.setData(EventMessageData.builder().message(question).build());
        messageEvent.setRequestId(requestId);
        sendMessage2Client(emitter, messageEvent);

        JSONObject clarifyData = new JSONObject(true);
        clarifyData.put("question", question);
        JSONArray optionArray = new JSONArray();
        if (decision.getClarify() != null && decision.getClarify().getOptions() != null) {
            for (ClarifyOption option : decision.getClarify().getOptions()) {
                JSONObject item = new JSONObject(true);
                item.put("code", option.getCode());
                item.put("label", option.getLabel());
                item.put("routeCode", option.getRouteCode());
                item.put("args", option.getArgs());
                optionArray.add(item);
            }
        }
        clarifyData.put("options", optionArray);
        EventData clarifyEvent = new EventData(requestId, null, RouteConstants.EVENT_CLARIFY, chatConversation.getId(), topicId);
        clarifyEvent.setData(clarifyData);
        clarifyEvent.setRequestId(requestId);
        sendMessage2Client(emitter, clarifyEvent);

        EventData endEvent = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
        endEvent.setData(new JSONObject());
        closeSSE(emitter, endEvent);
    }

    private void sendDirectAssistantText(String requestId, ChatConversation chatConversation, String topicId,
                                         List<ChatMessage> messages, ChatSendParams sendParams, String text) {
        String content = StringUtils.defaultString(text);
        appendMessage(messages, AiMessage.from(content), chatConversation, topicId);
        saveChatConversation(chatConversation, false, SpringContextUtils.getHttpServletRequest(), sendParams.getSessionType());
        SseEmitter emitter = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
        if (emitter == null) {
            log.warn("[通用智能体]直通回复发送失败，SSE 已关闭: {}", requestId);
            return;
        }
        EventData messageEvent = new EventData(requestId, null, EventData.EVENT_MESSAGE, chatConversation.getId(), topicId);
        messageEvent.setData(EventMessageData.builder().message(content).build());
        messageEvent.setRequestId(requestId);
        sendMessage2Client(emitter, messageEvent);
        EventData endEvent = new EventData(requestId, null, EventData.EVENT_MESSAGE_END, chatConversation.getId(), topicId);
        endEvent.setData(new JSONObject());
        closeSSE(emitter, endEvent);
    }

    private String getUsername(HttpServletRequest httpRequest) {
        try {
            TokenUtils.getTokenByRequest();
            String token;
            if (null != httpRequest) {
                token = TokenUtils.getTokenByRequest(httpRequest);
            } else {
                token = TokenUtils.getTokenByRequest();
            }
            if (TokenUtils.verifyToken(token, sysBaseApi, redisUtil)) {
                return JwtUtil.getUsername(token);
            }
            log.warn("[AI-USERNAME] verifyToken返回false, token前12位={}, uri={}",
                    token == null ? "null" : token.substring(0, Math.min(12, token.length())),
                    SpringContextUtils.getHttpServletRequest() == null ? "-" : SpringContextUtils.getHttpServletRequest().getRequestURI());
        } catch (Exception e) {
            log.warn("[AI-USERNAME] 校验token异常: {}", e.getMessage());
        }
        return null;
    }


    /**
     * 打印耗时
     * @param requestId
     * @param message
     * @author chenrui
     * @date 2025/4/28 15:15
     */
    private static void printChatDuration(String requestId,String message) {
        Long beginTime = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
        if (null != beginTime) {
            log.info("[AI-CHAT]{},requestId:{},耗时:{}s", message, requestId, (System.currentTimeMillis() - beginTime) / 1000);
        }
    }


    /**
     * 根据会话类型获取会话信息
     * 
     * @param sessionType
     * @return
     */
    @Override
    public Result<?> getConversationsByType(String sessionType) {
        String user = currentChatUserKey();
        if (chatSessionMigrationService != null && oConvertUtils.isNotEmpty(user)) {
            chatSessionMigrationService.migrateLegacyRedisForUser(user);
        }
        List<JSONObject> sessions = unifiedChatSessionStore.listByUser(user);
        List<ChatConversation> conversations = new ArrayList<>();
        for (JSONObject session : sessions) {
            if (session == null) {
                continue;
            }
            if (oConvertUtils.isNotEmpty(sessionType) && !sessionType.equals(session.getString("sessionType"))) {
                continue;
            }
            ChatConversation conversation = UnifiedChatSessionCodec.toConversation(session, false);
            if (conversation != null) {
                conversation.setApp(null);
                conversation.setMessages(null);
                conversations.add(conversation);
            }
        }
        //update-begin---author:zcode---date:20261004---for:【图像识别】Redis丢失时从PG兜底会话列表-----------
        if (ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC.equals(sessionType)) {
            mergeImgrecFromPg(user, conversations);
        }
        //update-end---author:zcode---date:20261004---for:【图像识别】Redis丢失时从PG兜底会话列表-----------
        conversations.sort((o1, o2) -> {
            Date date1 = o1.getUpdateTime() != null ? o1.getUpdateTime() : o1.getCreateTime();
            Date date2 = o2.getUpdateTime() != null ? o2.getUpdateTime() : o2.getCreateTime();
            if (date1 == null && date2 == null) {
                return 0;
            }
            if (date1 == null) {
                return 1;
            }
            if (date2 == null) {
                return -1;
            }
            return date2.compareTo(date1);
        });
        return Result.ok(conversations);
    }

    //================================================= begin 【图像识别】会话PG持久化（zcode, 20261004） ========================================

    /**
     * 图像识别会话：Redis 丢失（重启/被清）时从 PG 回灌，并重新写入 Redis
     *
     * @param username       当前登录用户名
     * @param conversationId 会话id
     * @param redisKey       会话在 Redis 中的完整 key
     * @return 回灌的会话；PG 无记录或异常时返回 null（退化为 Redis 行为）
     */
    private ChatConversation restoreImgrecFromPg(String username, String conversationId, String redisKey) {
        try {
            if (oConvertUtils.isEmpty(username)) {
                return null;
            }
            String json = imgRecChatSessionPgStore.loadConversation(username, conversationId);
            if (oConvertUtils.isEmpty(json)) {
                return null;
            }
            ChatConversation chatConversation = JSON.parseObject(json, ChatConversation.class);
            if (chatConversation == null || oConvertUtils.isEmpty(chatConversation.getId())) {
                return null;
            }
            chatConversation.setSessionType(ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC);
            JSONObject session = UnifiedChatSessionCodec.toUnifiedFromLegacyConversation(chatConversation, AiAppConsts.DEFAULT_APP_ID);
            if (session != null) {
                session.put("conversationId", conversationId);
                session.put("userId", username);
                unifiedChatSessionStore.save(username, session, false);
                chatConversation.setSessionJson(session);
            }
            log.info("[imgrec]会话已从PG回灌统一会话: conversationId={}, 消息数={}",
                    conversationId, chatConversation.getMessages() == null ? 0 : chatConversation.getMessages().size());
            return chatConversation;
        } catch (Exception e) {
            log.error("[imgrec]从PG回灌会话失败: conversationId={}", conversationId, e);
            return null;
        }
    }

    /**
     * 图像识别会话列表兜底：Redis 中不存在的会话用 PG 持久化记录补齐
     *
     * @param username      当前登录用户名
     * @param conversations 已收集的会话列表（原地追加）
     */
    private void mergeImgrecFromPg(String username, List<ChatConversation> conversations) {
        try {
            if (oConvertUtils.isEmpty(username)) {
                return;
            }
            Set<String> existingIds = conversations.stream()
                    .map(ChatConversation::getId).collect(Collectors.toSet());
            for (Map<String, Object> row : imgRecChatSessionPgStore.listSummaries(username)) {
                Object conversationIdObj = row.get("conversation_id");
                if (conversationIdObj == null) {
                    continue;
                }
                String conversationId = String.valueOf(conversationIdObj);
                if (existingIds.contains(conversationId)) {
                    continue;
                }
                ChatConversation conversation = new ChatConversation();
                conversation.setId(conversationId);
                conversation.setTitle(row.get("title") == null ? "" : String.valueOf(row.get("title")));
                conversation.setSessionType(ImgRecChatSessionPgStore.SESSION_TYPE_IMGREC);
                Object createMs = row.get("create_ms");
                if (createMs instanceof Number) {
                    conversation.setCreateTime(new Date(((Number) createMs).longValue()));
                }
                conversations.add(conversation);
            }
        } catch (Exception e) {
            log.error("[imgrec]从PG兜底会话列表失败", e);
        }
    }

    //================================================= end 【图像识别】会话PG持久化（zcode, 20261004） ========================================

    //================================================= begin 【QQYUN-14269】【AI】支持变量 ========================================
    /**
     *  初始化变量（仅不存在时设置）
     */
    private void saveVariables(AiragApp app) {
        if(null == app){
            return;
        }
        if(!AiAppConsts.IZ_OPEN_MEMORY.equals(app.getIzOpenMemory())){
            return;
        }
        if (oConvertUtils.isObjectNotEmpty(app.getVariables())) {
            // 变量替换
            String username = "jeecg";
            try {
                HttpServletRequest req = SpringContextUtils.getHttpServletRequest();
                username = JwtUtil.getUserNameByToken(req);
            } catch (Exception e) {
                log.error(e.getMessage());
            }
            if (oConvertUtils.isNotEmpty(username) && oConvertUtils.isNotEmpty(app.getId())) {
                String variables = app.getVariables();
                JSONArray objects = JSONArray.parseArray(variables);
                for (int i = 0; i < objects.size(); i++) {
                    JSONObject jsonObject = objects.getJSONObject(i);
                    String name = jsonObject.getString("name");
                    String defaultValue = jsonObject.getString("defaultValue");
                    if (oConvertUtils.isNotEmpty(name)) {
                        airagVariableService.initVariable(username, app.getId(), name, defaultValue);
                    }
                }
            }
        }
    }
    //================================================= end 【QQYUN-14269】【AI】支持变量 ========================================

    /**
     * ai海报生成
     * 
     * @param aiDrawGenerateVo
     * @return
     */
    @Override
    public String genAiPoster(AiDrawGenerateVo aiDrawGenerateVo) {
        AssertUtils.assertNotEmpty("请选择绘画模型", aiDrawGenerateVo.getDrawModelId());
        AssertUtils.assertNotEmpty("请填写提示词", aiDrawGenerateVo.getContent());
        AIChatParams aiChatParams = new AIChatParams();
        //update-begin---author:wangshuai---date:2026-02-05---for:【QQYUN-14568】AI绘画功能---
        if(oConvertUtils.isNotEmpty(aiDrawGenerateVo.getImageSize())){
            aiChatParams.setImageSize(aiDrawGenerateVo.getImageSize());
        }
        //aiChatParams.setNegativePrompt("面部扭曲，特征丢失，边缘模糊，比例失调，模糊，多余的手指");
        //绘图
        if(AiAppConsts.AI_DRAW_TYPE_DRAW.equals(aiDrawGenerateVo.getType())){
            String format = StrUtil.format(Prompts.AI_DRAW_PROMPT, aiDrawGenerateVo.getStyle(), aiDrawGenerateVo.getVisualAngle(), aiDrawGenerateVo.getCharacterShot(), aiDrawGenerateVo.getLighting(), ImageSizeEnum.getRatioBySize(aiDrawGenerateVo.getImageSize()));
            aiDrawGenerateVo.setContent(format + aiDrawGenerateVo.getContent());
        }
        if((AiAppConsts.AI_DRAW_TYPE_FACE.equals(aiDrawGenerateVo.getType()) || AiAppConsts.AI_DRAW_TYPE_MIX.equals(aiDrawGenerateVo.getType())) && oConvertUtils.isNotEmpty(aiDrawGenerateVo.getImageSize())){
            aiDrawGenerateVo.setContent(aiDrawGenerateVo.getContent() + "比例：" + ImageSizeEnum.getRatioBySize(aiDrawGenerateVo.getImageSize())); 
        }
        String image= aiDrawGenerateVo.getImageUrl();
        //update-end---author:wangshuai---date:2026-02-05---for:【QQYUN-14568】AI绘画功能---
        List<Map<String, Object>> imageList = new ArrayList<>();
        if(oConvertUtils.isEmpty(image)) {
            //生成图片
            imageList = aiChatHandler.imageGenerate(aiDrawGenerateVo.getDrawModelId(), aiDrawGenerateVo.getContent(), aiChatParams);
        } else {
            //图生图
            imageList = aiChatHandler.imageEdit(aiDrawGenerateVo.getDrawModelId(), aiDrawGenerateVo.getContent(), Arrays.asList(image.split(SymbolConstant.COMMA)), aiChatParams);
        }
        return imageList.stream().map(this::uploadImage).collect(Collectors.joining("\n"));
    }

    //update-begin---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】AI海报生成改为异步，支持切换菜单后重新获取结果-----------

    @Override
    public String genAiPosterAsync(AiDrawGenerateVo aiDrawGenerateVo) {
        AssertUtils.assertNotEmpty("请选择绘画模型", aiDrawGenerateVo.getDrawModelId());
        AssertUtils.assertNotEmpty("请填写提示词", aiDrawGenerateVo.getContent());
        String taskId = java.util.UUID.randomUUID().toString().replace("-", "");
        // 写入 pending 状态
        JSONObject task = new JSONObject();
        task.put("status", "pending");
        redisUtil.set(AiAppConsts.POSTER_TASK_PREFIX + taskId, task.toJSONString(), AiAppConsts.POSTER_TASK_TTL);
        // 异步执行生成
        SSE_THREAD_POOL.execute(() -> {
            JSONObject result = new JSONObject();
            try {
                String imageUrl = genAiPoster(aiDrawGenerateVo);
                result.put("status", "success");
                result.put("imageUrl", imageUrl);
            } catch (Exception e) {
                log.error("[AI海报]异步生成失败 taskId={}", taskId, e);
                result.put("status", "failed");
                result.put("message", e.getMessage());
            }
            redisUtil.set(AiAppConsts.POSTER_TASK_PREFIX + taskId, result.toJSONString(), AiAppConsts.POSTER_TASK_TTL);
        });
        return taskId;
    }

    @Override
    public Result<?> getAiPosterResult(String taskId) {
        Object val = redisUtil.get(AiAppConsts.POSTER_TASK_PREFIX + taskId);
        if (val == null) {
            return Result.error("任务不存在或已过期");
        }
        JSONObject task = JSONObject.parseObject(val.toString());
        String status = task.getString("status");
        if ("success".equals(status)) {
            return Result.OK(task.getString("imageUrl"));
        }
        if ("failed".equals(status)) {
            return Result.error(task.getString("message"));
        }
        // pending
        return Result.OK("pending", null);
    }
    //update-end---author:wangshuai ---date:2026-04-15  for：【QQYUN-14568】AI海报生成改为异步，支持切换菜单后重新获取结果-----------

    /**
     * 上传图片
     *
     * @param map
     * @return
     */
    private String uploadImage(Map<String, Object> map) {
        if (null == map || map.isEmpty()) {
            return "";
        }
        try {
            String type = String.valueOf(map.get("type"));
            String value = String.valueOf(map.get("value"));
            byte[] data = new byte[1024];
            // 判断是否是base64
            if ("base64".equals(type)) {
                if(value.startsWith("data:image")){
                    value = value.substring(value.indexOf(",") + 1);
                }
                data = Base64.getDecoder().decode(value);
            } else {
                //下载网络图片
                //update-begin---author:zhangdaihao ---date:20260427  for：[issues/9579]AI海报图片下载 SSRF 校验，拒绝 loopback/link-local------------
                // genAiPoster -> uploadImage -> getDownInputStream，攻击者可通过 imageUrl 触发服务端访问 localhost / 云元数据等敏感目标；
                // 沿用与 #9553 一致的基础 SSRF 校验（拒绝 loopback / link-local），保留对企业内网 MinIO/OSS 的兼容。
                if (oConvertUtils.isNotEmpty(value) && value.toLowerCase().startsWith("http")) {
                    SsrfFileTypeFilter.checkSsrfHttpUrl(value);
                }
                //update-end-----author:zhangdaihao ---date:20260427  for：[issues/9579]AI海报图片下载 SSRF 校验，拒绝 loopback/link-local------------
                InputStream inputStream = FileDownloadUtils.getDownInputStream(value, "");
                if (inputStream != null) {
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    byte[] inpByte = new byte[1024]; // 1KB缓冲区
                    int nRead;
                    while ((nRead = inputStream.read(inpByte, 0, data.length)) != -1) {
                        buffer.write(inpByte, 0, nRead);
                    }
                    data = buffer.toByteArray();
                }
            }
            if (data != null) {
                Path path = jeecgBaseConfig.getPath();
                String bizPath = "chat";
                String url = CommonUtils.uploadOnlineImage(data, path.getUpload(), bizPath, jeecgBaseConfig.getUploadType());
                if("local".equals(jeecgBaseConfig.getUploadType())){
                    url = "#{domainURL}/" + url;
                }
                return url;
            }
        } catch (Exception e) {
            log.error("上传图片失败", e);
        }
        return "";
    }

    //================================================= begin【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档========================================
    /**
     * 构建文件内容
     *
     * @param content
     * @param files
     * @return
     */
    private String buildContentWithFiles(String content, List<String> files) {
        String filesText = parseFilesToText(files);
        if (oConvertUtils.isEmpty(content)) {
            content = "请基于我提供的附件内容回答问题。";
        }else{
            content = content + "\n\n请基于我提供的附件内容回答问题。";
        }
        if (oConvertUtils.isNotEmpty(filesText)) {
            if (oConvertUtils.isNotEmpty(content)) {
                content = content + "\n\n" + filesText;
            } else {
                content = filesText;
            }
        }
        return content;
    }

    /**
     * 将文件转换成text
     *
     * @param files
     * @return
     */
    private String parseFilesToText(List<String> files) {
        if (CollectionUtils.isEmpty(files)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        TikaDocumentParser parser = new TikaDocumentParser(AutoDetectParser::new, null, null, null);
        int parsedCount = 0;
        for (String fileRef : files) {
            if (parsedCount >= LLMConsts.CHAT_FILE_MAX_COUNT) {
                break;
            }
            if (oConvertUtils.isEmpty(fileRef)) {
                continue;
            }

            String fileRefWithoutQuery = fileRef;
            if (fileRefWithoutQuery.contains("?")) {
                fileRefWithoutQuery = fileRefWithoutQuery.substring(0, fileRefWithoutQuery.indexOf("?"));
            }
            String fileName = FilenameUtils.getName(fileRefWithoutQuery);
            String ext = FilenameUtils.getExtension(fileName);
            if (oConvertUtils.isEmpty(ext) || !LLMConsts.CHAT_FILE_EXT_WHITELIST.contains(ext.toLowerCase())) {
                continue;
            }
            try {
                File file = ensureLocalFile(fileRef, fileName);
                if (file == null || !file.exists() || !file.isFile()) {
                    continue;
                }
                Document document = parser.parse(file);
                if (document == null || oConvertUtils.isEmpty(document.text())) {
                    continue;
                }
                String text = document.text().trim();
                if (text.length() > LLMConsts.CHAT_FILE_TEXT_MAX_LENGTH) {
                    text = text.substring(0, LLMConsts.CHAT_FILE_TEXT_MAX_LENGTH);
                }
                sb.append("附件[").append(fileName).append("]内容:\n").append(text).append("\n\n");
                parsedCount++;
                if (sb.length() > LLMConsts.CHAT_FILE_TEXT_MAX_LENGTH) {
                    break;
                }
            } catch (Exception e) {
                log.warn("附件解析失败: {}, {}", fileRef, e.getMessage());
            }
        }
        return sb.toString().trim();
    }

    /**
     * 获取本地文件
     *
     * @param fileRef
     * @param fileName
     * @return
     * @throws IOException
     */
    private File ensureLocalFile(String fileRef, String fileName) {
        String uploadpath = jeecgBaseConfig.getPath().getUpload();
        if (LLMConsts.WEB_PATTERN.matcher(fileRef).matches()) {
            //update-begin---author:wangshuai ---date:2026-06-16  for：【issues/9672】匿名请求禁止远程URL文件引用，防止SSRF攻击-----------
            String currentUser = null;
            try {
                HttpServletRequest req = SpringContextUtils.getHttpServletRequest();
                currentUser = JwtUtil.getUserNameByToken(req);
            } catch (Exception ignored) {
            }
            if (currentUser == null) {
                checkAnonymousFileRef(fileRef);
            }
            //update-end---author:wangshuai ---date:2026-06-16  for：【issues/9672】匿名请求禁止远程URL文件引用，防止SSRF攻击-----------
            //update-begin---author:wangshuai ---date:2026-04-13  for：【issues/9519】AI附件处理路径遍历漏洞：下载文件名做安全过滤，临时目录隔离---
            // 远程下载：使用 FilenameUtils.getName 剥离任何路径分隔符，再次校验防止 ..
            String safeFileName = FilenameUtils.getName(fileName);
            SsrfFileTypeFilter.checkPathTraversal(safeFileName);
            //update-end---author:wangshuai ---date:2026-04-13  for：【issues/9519】AI附件处理路径遍历漏洞：下载文件名做安全过滤，临时目录隔离---
            String tempDir = uploadpath + File.separator + "chat" + File.separator + UUID.randomUUID() + File.separator;
            File dir = new File(tempDir);
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            String tempFilePath = tempDir + safeFileName;
            //update-begin---author:zhangdaihao ---date:20260427  for：[issues/9578]AI附件下载 SSRF 校验，拒绝 loopback/link-local------------
            // /airag/chat/send 端点为 @IgnoreAuth 无认证，AI 聊天解析附件存在 SSRF 风险；
            // 沿用与 #9553 一致的基础 SSRF 校验（拒绝 loopback / link-local），保留对企业内网 MinIO/OSS 的兼容。
            SsrfFileTypeFilter.checkSsrfHttpUrl(fileRef);
            //update-end-----author:zhangdaihao ---date:20260427  for：[issues/9578]AI附件下载 SSRF 校验，拒绝 loopback/link-local------------
            FileDownloadUtils.download2DiskFromNet(fileRef, tempFilePath);
            return new File(tempFilePath);
        }
        //update-begin---author:wangshuai ---date:2026-04-13  for：【issues/9519】AI附件处理路径遍历漏洞：规范化路径并强制校验沙箱范围---
        // 本地附件：1) 先做字符级路径遍历检查；2) 规范化路径后必须仍在 uploadpath 下，阻止 ../ 逃逸
        java.nio.file.Path root = Paths.get(uploadpath).toAbsolutePath().normalize();
        SsrfFileTypeFilter.checkPathTraversal(fileRef);
        String relativePath = fileRef.replaceAll("^[\\\\/]+", "");
        java.nio.file.Path target = root.resolve(relativePath).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            log.error("检测到路径遍历攻击! fileRef: {}, 解析后: {}", relativePath, target);
            throw new JeecgBootException("文件路径包含非法字符");
        }
        return target.toFile();
        //update-end---author:wangshuai ---date:2026-04-13  for：【issues/9519】AI附件处理路径遍历漏洞：规范化路径并强制校验沙箱范围---
    }
    //================================================= end【QQYUN-14261】【AI】AI助手，支持多模态能力- 文档========================================


    /**
     * ai创作
     *
     * @param aiWriteGenerateVo
     * @return
     */
    @Override
    public SseEmitter genAiWriter(AiWriteGenerateVo aiWriteGenerateVo) {
        String activeMode = "compose";
        String reply = "reply";
        ChatSendParams sendParams = new ChatSendParams();
        sendParams.setAppId(AiAppConsts.ARTICLE_WRITER_FLOW_ID);
        String content = "";
        //写作
        if (activeMode.equals(aiWriteGenerateVo.getActiveMode())) {
            content = StrUtil.format(Prompts.AI_WRITER_PROMPT, aiWriteGenerateVo.getPrompt(), aiWriteGenerateVo.getFormat(), aiWriteGenerateVo.getTone(), aiWriteGenerateVo.getLanguage(), aiWriteGenerateVo.getLength());
        } else if(reply.equals(aiWriteGenerateVo.getActiveMode())){
            //回复
            //update-begin---author:wangshuai ---date:2026-04-20  for：【QQYUN-15179】ai写作 生成的内容不对，应该是以回复来生成，而不是内容-----------
            content = StrUtil.format(Prompts.AI_REPLY_PROMPT, aiWriteGenerateVo.getOriginalContent(), aiWriteGenerateVo.getPrompt(), aiWriteGenerateVo.getFormat(), aiWriteGenerateVo.getTone(), aiWriteGenerateVo.getLanguage(), aiWriteGenerateVo.getLength());
            //update-end---author:wangshuai ---date:2026-04-20  for：【QQYUN-15179】ai写作 生成的内容不对，应该是以回复来生成，而不是内容-----------
        } else {
            content = StrUtil.format(Prompts.AI_TOUCHE_PROMPT, aiWriteGenerateVo.getPrompt(), aiWriteGenerateVo.getFormat(), aiWriteGenerateVo.getTone(), aiWriteGenerateVo.getLanguage(), aiWriteGenerateVo.getLength());
        }
        sendParams.setContent(content);
        //组装会话
        String requestId = UUIDGenerator.generate();
        String topicId = UUIDGenerator.generate();
        String conversationId = UUIDGenerator.generate();
        ChatConversation chatConversation = new ChatConversation();
        chatConversation.setId(conversationId);
        chatConversation.setMessages(new ArrayList<>());
        Map<String,Object> flowInputs = new HashMap<>();
        flowInputs.put("type", aiWriteGenerateVo.getActiveMode());
        flowInputs.put("version", "V1");
        chatConversation.setFlowInputs(flowInputs);
        SseEmitter emitter = createSSE(requestId);
        // 缓存emitter
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE, requestId, emitter);
        // 缓存开始发送时间
        log.info("[AI-CHAT]开始发送消息,requestId:{}", requestId);
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId, System.currentTimeMillis());
        // 初始化历史消息缓存
        AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, requestId, new CopyOnWriteArrayList<>());
        
        // 发送就绪消息
        EventData eventRequestId = new EventData(requestId, null, EventData.EVENT_INIT_REQUEST_ID, chatConversation.getId(), topicId);
        eventRequestId.setData(EventMessageData.builder().message("").build());
        sendMessage2Client(emitter, eventRequestId);
        
        sendWithFlow(requestId, AiAppConsts.ARTICLE_WRITER_FLOW_ID, chatConversation, topicId, new ArrayList<>(), sendParams);
        return emitter;
    }

    //update-begin---author:wangshuai ---date:2026-06-16  for：【issues/9672】匿名请求文件引用安全校验-----------
    /**
     * 匿名请求文件引用校验：只允许访问已配置存储中 airag/ 目录下的文件
     */
    private void checkAnonymousFileRef(String fileRef) {
        String airag = "airag/";
        //update-begin---author:scott ---date:20261027  for：【GHSA-hw5p-65q6-qcxr】存储地址识别逻辑下沉到 CommonUtils.extractStorageRelativePath（按主机名+端口精确比对），删除本类私有方法-----------
        String relativePath = CommonUtils.extractStorageRelativePath(fileRef);
        //update-end---author:scott ---date:20261027  for：【GHSA-hw5p-65q6-qcxr】存储地址识别逻辑下沉到 CommonUtils.extractStorageRelativePath（按主机名+端口精确比对），删除本类私有方法-----------
        if (relativePath == null || !relativePath.startsWith(airag)) {
            log.warn("匿名请求文件路径不在允许范围内: {}", fileRef);
            throw new JeecgBootException("匿名聊天不支持远程文件引用，请直接上传文件");
        }
    }

    //update-end---author:wangshuai ---date:2026-06-16  for：【issues/9672】匿名请求文件引用安全校验-----------
}
