package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.config.AiRagConfigBean;
import org.jeecg.modules.airag.common.handler.McpToolProviderWrapper;
import org.jeecg.modules.airag.llm.consts.FlowPluginContent;
import org.jeecg.modules.airag.llm.entity.AiragMcp;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.llm.handler.JeecgToolsProvider;
import org.jeecg.modules.airag.llm.mapper.AiragMcpMapper;
import org.jeecg.modules.airag.llm.service.IAiragFlowPluginService;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.model.ToolScope;
import org.jeecg.modules.airag.shreport.agent.GeneralAgentToolSupport;
import org.jeecg.modules.airag.shreport.service.ShReportDataMcpService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * 路由目标工具执行器：复用平台已有工具（JeecgBizToolsProvider / MCP / 工作流），不重复实现工具逻辑。
 * 工具自身的安全校验（如调查数据 MCP 的只读 SQL 校验）仍然完整保留。
 */
@Slf4j
@Service
public class RouteToolExecutor {

    @Autowired(required = false)
    private JeecgToolsProvider jeecgToolsProvider;

    @Autowired(required = false)
    private ShReportDataMcpService shReportDataMcpService;

    @Autowired(required = false)
    private AiragMcpMapper airagMcpMapper;

    @Autowired(required = false)
    private AIChatHandler aiChatHandler;

    @Autowired(required = false)
    private IAiragFlowPluginService airagFlowPluginService;

    @Autowired(required = false)
    private AiRagConfigBean aiRagConfigBean;

    @Data
    @AllArgsConstructor
    public static class Outcome {
        private String toolName;
        private String argsJson;
        private String resultText;
        private boolean ok;
        private String errorMessage;

        public static Outcome success(String toolName, String argsJson, String resultText) {
            return new Outcome(toolName, argsJson, resultText, true, null);
        }

        public static Outcome failure(String toolName, String argsJson, String errorMessage) {
            return new Outcome(toolName, argsJson, null, false, errorMessage);
        }
    }

    /**
     * 执行 TOOL / MCP_TOOL / SUB_AGENT(actionToolMap) / WORKFLOW 目标。
     *
     * @param targetType TOOL / MCP_TOOL / SUB_AGENT / WORKFLOW
     * @param targetId   工具名 / MCP 工具名 / 流程 id
     * @param scope      路由工具收窄配置（用于定位 MCP 插件 id）
     * @param args       已校验参数
     * @param memoryId   会话 id（供工具/流程上下文使用）
     */
    public Outcome execute(String targetType, String targetId, ToolScope scope, Map<String, Object> args, String memoryId) {
        String argsJson = JSON.toJSONString(args == null ? Map.of() : args);
        if (StringUtils.isBlank(targetId)) {
            return Outcome.failure(targetId, argsJson, "route target id is empty");
        }
        try {
            if (RouteConstants.TARGET_TOOL.equalsIgnoreCase(targetType)
                    || RouteConstants.TARGET_SUB_AGENT.equalsIgnoreCase(targetType)) {
                return executeJavaTool(targetId, argsJson, memoryId);
            }
            if (RouteConstants.TARGET_MCP_TOOL.equalsIgnoreCase(targetType)) {
                return executeMcpTool(targetId, scope, args, argsJson);
            }
            if (RouteConstants.TARGET_WORKFLOW.equalsIgnoreCase(targetType)) {
                return executeWorkflow(targetId, args, argsJson, memoryId);
            }
            return Outcome.failure(targetId, argsJson, "unsupported route target type: " + targetType);
        } catch (Exception e) {
            log.warn("[AgentRouter]执行路由目标失败 type={} target={}: {}", targetType, targetId, e.getMessage());
            return Outcome.failure(targetId, argsJson, e.getMessage());
        }
    }

    private Outcome executeJavaTool(String toolName, String argsJson, String memoryId) {
        if (jeecgToolsProvider == null) {
            return Outcome.failure(toolName, argsJson, "tool provider unavailable");
        }
        Map<ToolSpecification, ToolExecutor> tools = jeecgToolsProvider.getDefaultTools();
        if (tools == null || tools.isEmpty()) {
            return Outcome.failure(toolName, argsJson, "no tools available");
        }
        for (Map.Entry<ToolSpecification, ToolExecutor> entry : tools.entrySet()) {
            ToolSpecification spec = entry.getKey();
            if (spec != null && toolName.equals(spec.name())) {
                ToolExecutionRequest request = ToolExecutionRequest.builder()
                        .id(UUID.randomUUID().toString().replace("-", ""))
                        .name(toolName)
                        .arguments(argsJson)
                        .build();
                String result = entry.getValue().execute(request, memoryId);
                return Outcome.success(toolName, argsJson, result);
            }
        }
        return Outcome.failure(toolName, argsJson, "tool not available or unauthorized: " + toolName);
    }

    private Outcome executeMcpTool(String toolName, ToolScope scope, Map<String, Object> args, String argsJson) {
        // 调查数据 MCP 工具直接复用内置只读服务（同一套只读校验与结果格式，避免本机 HTTP 自调用）
        if (GeneralAgentToolSupport.TOOL_QUERY_DATA.equals(toolName) && shReportDataMcpService != null) {
            String sql = args == null ? null : String.valueOf(args.getOrDefault("sql", ""));
            String result = shReportDataMcpService.queryData(sql);
            JSONObject parsed = parseObject(result);
            if (parsed != null && parsed.containsKey("ok") && !parsed.getBooleanValue("ok")) {
                return new Outcome(toolName, argsJson, result, false,
                        StringUtils.defaultIfBlank(parsed.getString("error"), parsed.getString("message")));
            }
            return Outcome.success(toolName, argsJson, result);
        }
        if (airagMcpMapper == null || aiChatHandler == null) {
            return Outcome.failure(toolName, argsJson, "mcp client unavailable");
        }
        String pluginId = null;
        if (scope != null) {
            pluginId = scope.getMcpPluginId();
            if (StringUtils.isBlank(pluginId) && !scope.getMcpPluginIds().isEmpty()) {
                pluginId = scope.getMcpPluginIds().get(0);
            }
        }
        if (StringUtils.isBlank(pluginId)) {
            return Outcome.failure(toolName, argsJson, "mcp plugin id not configured in route tool_scope");
        }
        AiragMcp mcp = airagMcpMapper.selectById(pluginId);
        if (mcp == null) {
            return Outcome.failure(toolName, argsJson, "mcp plugin not found: " + pluginId);
        }
        McpToolProviderWrapper wrapper = null;
        try {
            String allowSensitive = aiRagConfigBean == null ? null : aiRagConfigBean.getAllowSensitiveNodes();
            wrapper = aiChatHandler.buildMcpToolProviderWrapper(mcp.getName(), mcp.getType(), mcp.getEndpoint(), mcp.getHeaders(), allowSensitive);
            if (wrapper == null || wrapper.getMcpClient() == null) {
                return Outcome.failure(toolName, argsJson, "mcp client init failed");
            }
            ToolExecutionRequest request = ToolExecutionRequest.builder()
                    .id(UUID.randomUUID().toString().replace("-", ""))
                    .name(toolName)
                    .arguments(argsJson)
                    .build();
            ToolExecutionResult result = wrapper.getMcpClient().executeTool(request);
            String text = result == null ? "" : StringUtils.defaultString(result.resultText(), String.valueOf(result.result()));
            return new Outcome(toolName, argsJson, text, result == null || !result.isError(), result != null && result.isError() ? text : null);
        } finally {
            if (wrapper != null) {
                try {
                    wrapper.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Outcome executeWorkflow(String flowId, Map<String, Object> args, String argsJson, String memoryId) {
        if (airagFlowPluginService == null) {
            return Outcome.failure(flowId, argsJson, "flow plugin service unavailable");
        }
        Map<String, Object> result = airagFlowPluginService.getFlowsToPlugin(flowId, null, memoryId);
        if (result == null) {
            return Outcome.failure(flowId, argsJson, "flow not enabled: " + flowId);
        }
        Map<ToolSpecification, ToolExecutor> tools = (Map<ToolSpecification, ToolExecutor>) result.get("pluginTool");
        if (tools == null || tools.isEmpty()) {
            return Outcome.failure(flowId, argsJson, "flow tool not built: " + flowId);
        }
        String expected = FlowPluginContent.FLOW_TOOL_NAME_PREFIX + flowId;
        for (Map.Entry<ToolSpecification, ToolExecutor> entry : tools.entrySet()) {
            ToolSpecification spec = entry.getKey();
            if (spec != null && (expected.equals(spec.name()) || spec.name().contains(flowId))) {
                ToolExecutionRequest request = ToolExecutionRequest.builder()
                        .id(UUID.randomUUID().toString().replace("-", ""))
                        .name(spec.name())
                        .arguments(argsJson)
                        .build();
                String text = entry.getValue().execute(request, memoryId);
                JSONObject parsed = parseObject(text);
                if (parsed != null && parsed.containsKey("success") && !parsed.getBooleanValue("success")) {
                    return new Outcome(spec.name(), argsJson, text, false,
                            StringUtils.defaultIfBlank(parsed.getString("message"), "flow execution failed"));
                }
                return Outcome.success(spec.name(), argsJson, text);
            }
        }
        return Outcome.failure(flowId, argsJson, "flow tool not found: " + flowId);
    }

    private static JSONObject parseObject(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        try {
            return JSON.parseObject(text.trim());
        } catch (Exception e) {
            return null;
        }
    }
}