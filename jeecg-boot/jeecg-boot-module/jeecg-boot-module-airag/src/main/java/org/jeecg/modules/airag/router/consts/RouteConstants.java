package org.jeecg.modules.airag.router.consts;

/**
 * 路由协议/枚举常量（不包含意图规则、阈值或提示词）。
 */
public final class RouteConstants {

    private RouteConstants() {
    }

    public static final String TARGET_TOOL = "TOOL";
    public static final String TARGET_MCP_TOOL = "MCP_TOOL";
    public static final String TARGET_SUB_AGENT = "SUB_AGENT";
    public static final String TARGET_WORKFLOW = "WORKFLOW";
    public static final String TARGET_LLM_CHAT = "LLM_CHAT";
    public static final String TARGET_CLARIFY = "CLARIFY";

    public static final String LAYER_RULE = "RULE";
    public static final String LAYER_SEMANTIC = "SEMANTIC";
    public static final String LAYER_DECISION = "DECISION";
    public static final String LAYER_LLM = "LLM";
    public static final String LAYER_CLARIFY = "CLARIFY";
    public static final String LAYER_FALLBACK = "FALLBACK";

    public static final String RESULT_ROUTED = "ROUTED";
    public static final String RESULT_CLARIFY = "CLARIFY";
    public static final String RESULT_DENIED = "DENIED";
    public static final String RESULT_FALLBACK = "FALLBACK";
    public static final String RESULT_ERROR = "ERROR";

    public static final String STATUS_ENABLE = "enable";

    public static final String EVENT_CLARIFY = "CLARIFY";
    public static final String EVENT_ROUTE = "ROUTE";

    /** AI应用 metadata 中开启路由的标记键 */
    public static final String APP_METADATA_AGENT_ROUTER = "agentRouter";

    public static final String MATCH_EXACT = "exact";
    public static final String MATCH_PREFIX = "prefix";
    public static final String MATCH_REGEX = "regex";
    public static final String MATCH_EVENT = "event";

    /** 全局配置键（值存在 ai_agent_route_config） */
    public static final String CFG_RECEIPT_PREFIX = "clarify_receipt_prefix";
    public static final String CFG_DEFAULT_QUESTION = "clarify_default_question";
    public static final String CFG_MISSING_ARG_TEMPLATE = "clarify_missing_arg_template";
    public static final String CFG_NO_PERMISSION_TEMPLATE = "clarify_no_permission_template";
    public static final String CFG_TOOL_UNAVAILABLE_TEMPLATE = "route_tool_unavailable_template";
    public static final String CFG_SEMANTIC_REASON_TEMPLATE = "semantic_reason_template";
    public static final String CFG_LLM_RETRY_TEMPLATE = "llm_retry_template";
    public static final String CFG_PENDING_TTL = "pending_ttl_seconds";
    public static final String CFG_MAX_CLARIFY_OPTIONS = "max_clarify_options";
    public static final String CFG_FILL_MAX_CHARS = "clarify_fill_max_chars";
    public static final String CFG_RECENT_TURNS_LIMIT = "recent_turns_limit";
    public static final String CFG_LOG_MESSAGE_MAX_CHARS = "route_log_message_max_chars";
    public static final String CFG_FALLBACK_ALL_TOOLS = "fallback_all_tools";
    public static final String CFG_SEMANTIC_HIGH = "semantic_high_threshold";
    public static final String CFG_SEMANTIC_MID = "semantic_mid_threshold";
    public static final String CFG_SEMANTIC_MARGIN = "semantic_margin_threshold";
    public static final String CFG_SEMANTIC_MIN_CANDIDATES = "semantic_min_candidates";
    public static final String CFG_SEMANTIC_MAX_CANDIDATES = "semantic_max_candidates";
    public static final String CFG_SEMANTIC_AGGREGATE = "semantic_aggregate";
    public static final String CFG_SEMANTIC_DIRECT_ENABLED = "semantic_direct_enabled";
    public static final String CFG_SEMANTIC_SHADOW_ONLY = "semantic_shadow_only";
    public static final String CFG_DECISION_THRESHOLD = "decision_threshold";
    public static final String CFG_DECISION_MAX_OPTIONS = "decision_max_options";
    public static final String CFG_LLM_THRESHOLD = "llm_threshold";
    public static final String CFG_LLM_MAX_RETRIES = "llm_max_retries";
    public static final String CFG_ROUTE_ARGS_TEMPLATE = "route_args_system_template";

    /** 通用智能体新建对话导航配置键（值存在 ai_agent_route_config） */
    public static final String CFG_GUIDE_ENABLED = "agent_guide_enabled";
    public static final String CFG_GUIDE_TITLE = "agent_guide_title";
    public static final String CFG_GUIDE_SUBTITLE = "agent_guide_subtitle";
    public static final String CFG_GUIDE_TIPS = "agent_guide_tips";
}