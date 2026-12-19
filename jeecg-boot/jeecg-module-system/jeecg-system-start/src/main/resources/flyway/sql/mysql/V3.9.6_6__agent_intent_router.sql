-- 通用智能体分层意图路由（Agent 分诊器）配置表、路由目录、规则、全局阈值与提示词配置。
-- 说明：
-- 1) 路由目录、规则、示例、阈值、澄清文案均存数据库，可在后台维护；Java 代码不写死意图规则/示例/阈值/提示词。
-- 2) 决策层/LLM 路由层提示词放到 airag_app（id 2099990000000000107 / 108），在「AI应用管理」修改保存后下一次路由生效。
--    application-dev.yml 中 airag.router.decision-prompt-id / llm-prompt-id 指向这两条记录。
-- 3) 通用智能体应用（2099990000000000103）通过 metadata.agentRouter="1" 开启路由。
-- 所有语句均可重复执行。

CREATE TABLE IF NOT EXISTS `ai_agent_route` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `code` varchar(64) NOT NULL COMMENT '路由编码',
  `name` varchar(100) NOT NULL COMMENT '显示名称',
  `target_type` varchar(20) NOT NULL COMMENT 'TOOL/MCP_TOOL/SUB_AGENT/WORKFLOW/LLM_CHAT/CLARIFY',
  `target_id` varchar(100) DEFAULT NULL COMMENT '工具名/MCP工具名/子智能体编码/流程id',
  `description` varchar(500) DEFAULT NULL COMMENT '路由说明',
  `when_to_use` varchar(1000) DEFAULT NULL COMMENT '使用时机说明',
  `examples` text COMMENT '示例问法 JSON 数组',
  `param_schema` text COMMENT '参数定义 JSON',
  `required_permission` varchar(200) DEFAULT NULL COMMENT '权限码或菜单 url，可空',
  `thresholds` text COMMENT '路由级阈值覆盖 JSON',
  `tool_scope` text COMMENT '工具收窄配置 JSON：tools/mcpPluginIds/actionToolMap',
  `execution_prompt` text COMMENT '路由执行补充提示词（可空，配置化）',
  `decision_prompt` text COMMENT '路由级决策提示词覆盖（可空）',
  `llm_prompt` text COMMENT '路由级 LLM 提示词覆盖（可空）',
  `status` varchar(20) DEFAULT 'enable' COMMENT 'enable/disable',
  `sort_no` int DEFAULT 0 COMMENT '顺序',
  `create_by` varchar(50) DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `update_by` varchar(50) DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_route_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='智能体意图路由目录';

CREATE TABLE IF NOT EXISTS `ai_agent_route_rule` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `route_code` varchar(64) NOT NULL COMMENT '关联路由编码',
  `match_type` varchar(20) NOT NULL COMMENT 'exact/prefix/regex/event',
  `pattern` varchar(1000) NOT NULL COMMENT '匹配表达式',
  `arg_extract` text COMMENT '参数抽取 JSON：值为 $1 分组引用、$0 全文或字面量',
  `context_condition` text COMMENT '上下文条件 JSON',
  `priority` int DEFAULT 100 COMMENT '优先级，数值越大越优先',
  `status` varchar(20) DEFAULT 'enable' COMMENT 'enable/disable',
  `create_by` varchar(50) DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `update_by` varchar(50) DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_agent_route_rule_route` (`route_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='智能体意图路由规则';

CREATE TABLE IF NOT EXISTS `ai_agent_route_embedding` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `route_code` varchar(64) NOT NULL COMMENT '路由编码',
  `example_hash` varchar(64) NOT NULL COMMENT '示例文本 hash 或 __desc__',
  `example_text` text COMMENT '示例原文',
  `model_id` varchar(64) NOT NULL COMMENT 'embedding 模型id',
  `embedding` longtext COMMENT '向量 JSON 数组',
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_agent_route_embedding` (`route_code`, `example_hash`, `model_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='智能体意图路由示例向量缓存';

CREATE TABLE IF NOT EXISTS `ai_agent_route_log` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `trace_id` varchar(64) DEFAULT NULL COMMENT '链路id',
  `conversation_id` varchar(64) DEFAULT NULL,
  `user_id` varchar(64) DEFAULT NULL,
  `message` text COMMENT '用户原话（截断/脱敏）',
  `context` text COMMENT '上下文快照 JSON',
  `layer` varchar(20) DEFAULT NULL COMMENT '最终命中层',
  `candidates` text COMMENT '各层候选与得分 JSON',
  `decision` text COMMENT '最终 RouteDecision JSON',
  `latency_ms` int DEFAULT NULL COMMENT '路由耗时毫秒',
  `token_usage` text COMMENT '各模型调用 token JSON',
  `final_result` varchar(50) DEFAULT NULL COMMENT 'ROUTED/CLARIFY/DENIED/FALLBACK/ERROR',
  `feedback` varchar(20) DEFAULT NULL COMMENT '用户反馈（可选）',
  `create_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_agent_route_log_trace` (`trace_id`),
  KEY `idx_ai_agent_route_log_conv` (`conversation_id`),
  KEY `idx_ai_agent_route_log_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='智能体意图路由日志';

CREATE TABLE IF NOT EXISTS `ai_agent_route_config` (
  `config_key` varchar(64) NOT NULL COMMENT '配置键',
  `config_value` varchar(2000) NOT NULL COMMENT '配置值',
  `description` varchar(500) DEFAULT NULL COMMENT '说明',
  `update_by` varchar(50) DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='智能体意图路由全局配置';

-- ============================================================ 全局配置（阈值、澄清协议、兜底策略） ============================================================
INSERT IGNORE INTO `ai_agent_route_config` (`config_key`, `config_value`, `description`, `update_by`, `update_time`) VALUES
('semantic_high_threshold', '0.82', '语义层高分直接路由阈值', 'admin', NOW()),
('semantic_mid_threshold', '0.62', '语义层进入候选/决策层的中分阈值', 'admin', NOW()),
('semantic_margin_threshold', '0.06', '语义层 top1 与 top2 的最小分差', 'admin', NOW()),
('semantic_min_candidates', '2', '进入决策层的最少候选数', 'admin', NOW()),
('semantic_max_candidates', '5', '进入决策层的最大候选数', 'admin', NOW()),
('semantic_aggregate', 'max', '路由级相似度聚合方式：max 或 top2_mean', 'admin', NOW()),
('semantic_direct_enabled', 'true', '语义层高置信是否直接命中路由', 'admin', NOW()),
('semantic_shadow_only', 'false', '语义层影子模式：true 只记录候选不直接命中', 'admin', NOW()),
('decision_threshold', '0.6', '决策层固定选项置信度阈值', 'admin', NOW()),
('decision_max_options', '5', '决策层最多候选选项数', 'admin', NOW()),
('llm_threshold', '0.7', 'LLM 路由层置信度阈值', 'admin', NOW()),
('llm_max_retries', '1', 'LLM 路由 JSON 非法时的最大重试次数', 'admin', NOW()),
('fallback_all_tools', 'false', '路由未命中/LLM_CHAT 时是否仍暴露全部工具（兜底）', 'admin', NOW()),
('pending_ttl_seconds', '300', '澄清挂起 pendingRoute 过期时间（秒）', 'admin', NOW()),
('max_clarify_options', '3', '澄清消息最多给出的可点选项数', 'admin', NOW()),
('clarify_receipt_prefix', '确认路由：', '澄清选项回执前缀协议（前端按此发送）', 'admin', NOW()),
('clarify_default_question', '请确认您想执行哪项操作：', '未提供澄清问题时的默认问题', 'admin', NOW()),
('clarify_missing_arg_template', '请提供{param}：{description}', '缺少必填参数时的澄清文案模板', 'admin', NOW()),
('clarify_no_permission_template', '您没有使用「{route}」的权限。', '命中无权限路由时的提示模板', 'admin', NOW()),
('route_tool_unavailable_template', '当前无法执行「{route}」：所需工具不可用或未授权。', '路由目标工具不可用时的提示模板', 'admin', NOW()),
('semantic_reason_template', '与「{name}」的配置示例语义最接近（相似度 {score}）', '语义层命中原因模板', 'admin', NOW()),
('llm_retry_template', '上一次输出无法解析（{error}），请严格只输出一个合法 JSON 对象，不要输出其他文字。', 'LLM 路由层重试提示模板', 'admin', NOW()),
('clarify_fill_max_chars', '60', '缺参澄清后用户直接输入补参的最大长度', 'admin', NOW()),
('recent_turns_limit', '6', '路由上下文携带的最近对话条数', 'admin', NOW()),
('route_log_message_max_chars', '1000', '路由日志中用户消息最大保留字符数', 'admin', NOW());

-- ============================================================ 路由目录 ============================================================
INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000201', 'open_page', '打开系统页面', 'TOOL', 'open_page',
       '打开系统里的某个功能页面', '用户想进入、打开或查看系统里的某个功能页面时使用；keyword 只传页面名称',
       '["打开一张图","进入图像识别","去用户管理页面","打开AI应用管理","打开山洪报告助手"]',
       '{"keyword":{"type":"string","required":true,"description":"页面名称，例如：一张图、图像识别、用户管理"}}',
       NULL, NULL, '{"tools":["open_page"]}',
       '根据工具返回结果用一句简洁中文告知用户页面是否已打开；返回候选或失败原因时如实告知并等待用户选择，不要编造路径。',
       'enable', 10, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'open_page');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000202', 'flood_report_agent', '山洪报告工作台', 'SUB_AGENT', 'flood_report_agent',
       '生成、修改、查看进度或导出山洪灾害调查报告', '用户明确要求生成整份报告、修改某一章、查看报告进度或导出报告时使用；仅咨询报告写法时不要使用',
       '["帮我生成大崖沟流域的报告","帮我生成大崖沟流域的整份报告","修改第三章表格再细化","把第三章内容再细化一下","重新生成第5章","导出Word报告"]',
       '{"action":{"type":"string","required":true,"enum":["generate","modify","status","export","bind"],"description":"操作类型：generate=生成整份报告，modify=修改某一章，status=查看进度，export=导出Word，bind=绑定流域回执"},"watershed":{"type":"string","required":true,"fromContext":"boundWatershed","description":"小流域名称或简称，例如：大崖沟流域"},"chapterNo":{"type":"integer","required":false,"description":"需要修改的章节号 1-7，仅修改单章时填写"},"requirement":{"type":"string","required":false,"description":"单章修改要求，例如：表格再细化"},"watershedCode":{"type":"string","required":false,"fromContext":"boundLybm","description":"小流域编码"}}',
       '/super/airag/shreport/ShReportAssistant', NULL,
       '{"tools":["generate_flood_report","get_flood_report_status"],"actionToolMap":{"generate":"generate_flood_report","modify":"generate_flood_report","status":"get_flood_report_status"},"directNoToolActions":["bind"]}',
       '你是山洪报告子智能体。用户要求生成整份报告或修改单章时调用 generate_flood_report；查询进度时调用 get_flood_report_status；若是绑定流域回执（action=bind），只需用简洁中文告知用户已选择该流域，不要生成报告。参数必须来自路由解析结果或对话，不要编造流域。',
       'enable', 20, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'flood_report_agent');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000203', 'survey_data_agent', '调查数据查询', 'SUB_AGENT', 'survey_data_agent',
       '查询山洪调查成果库的统计、数量、分布、清单、排名等数据', '用户询问调查统计数据（数量、多少个、分布、类型、隐患点、清单、排名、汇总等）时使用',
       '["吕家河有多少隐患点","按县区统计防治对象","哪个乡镇隐患点最多","大崖沟流域有多少个防治对象","查询调查统计数据","统计各流域隐患点数量"]',
       '{"question":{"type":"string","required":true,"defaultFrom":"userMessage","description":"用户的调查数据问题原文"},"watershed":{"type":"string","required":false,"fromContext":"boundWatershed","description":"小流域名称或简称（可选）"}}',
       NULL, NULL, '{"tools":[],"mcpPluginIds":["2099990000000000106"]}',
       '你是调查数据查询子智能体。先调用 shreport_describe_tables 了解表和字段，再调用 shreport_query_data 执行只读查询（PostgreSQL），依据结果用中文回答并说明数据来自调查成果库，不要编造数字。',
       'enable', 30, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'survey_data_agent');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000204', 'kb_agent', '调查成果知识库', 'SUB_AGENT', 'kb_agent',
       '一期调查成果知识库问答与文档清单查询', '用户询问一期调查成果报告摘要、文档清单、已有报告写法或引用知识库内容时使用',
       '["大崖沟一期成果报告摘要写了什么","知识库有哪些文档","南峪沟原来怎么写的","查一下一期调查成果报告","知识库里关于防治区的内容"]',
       '{"question":{"type":"string","required":true,"defaultFrom":"userMessage","description":"用户的知识库问题原文"},"knowledgeName":{"type":"string","required":false,"description":"知识库名称（可选，模糊匹配）"}}',
       'airag:knowledge:list', NULL, '{"tools":["list_knowledge","query_knowledge"]}',
       '你是知识库问答子智能体。需要文档清单时调用 list_knowledge，需要正文内容时调用 query_knowledge，并只依据工具返回片段回答，不要编造。',
       'enable', 40, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'kb_agent');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000205', 'report_status', '查询报告进度', 'TOOL', 'get_flood_report_status',
       '查询用户最近一次山洪报告的生成进度', '用户询问报告生成好了吗、进行到哪一步、哪一章失败时使用',
       '["我上次的报告生成好了吗","报告到哪一步了","查看报告进度","哪一章失败了"]',
       '{"batchNo":{"type":"string","required":false,"description":"报告批次号（可选，不传取最近一次）"}}',
       '/super/airag/shreport/ShReportAssistant', NULL, '{"tools":["get_flood_report_status"]}',
       '根据工具返回结果用简洁中文告知用户最近一次报告的章节进度。',
       'enable', 50, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'report_status');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000206', 'explicit_sql', '显式 SQL 查询', 'MCP_TOOL', 'shreport_query_data',
       '执行用户显式给出的只读 SQL 查询（仅限调查成果库）', '用户明确以 /sql、sql: 或 执行SQL: 开头给出只读 SQL 时使用',
       '["执行SQL查询","用SQL查询防治对象"]',
       '{"sql":{"type":"string","required":true,"description":"PostgreSQL 只读 SELECT 查询语句（不要带分号）"}}',
       NULL, NULL, '{"mcpPluginId":"2099990000000000106","mcpPluginIds":["2099990000000000106"],"tools":["shreport_query_data"]}',
       '你是调查数据查询助手。用户提供了显式 SQL，请根据查询结果用简洁中文回答；若查询失败，直接说明错误原因，不要修改或重试其他 SQL。',
       'enable', 60, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'explicit_sql');

INSERT INTO `ai_agent_route` (`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000207', 'llm_chat', '普通对话', 'LLM_CHAT', 'llm_chat',
       '概念咨询、做法问答、闲聊等不需要工具或数据的开放式回答', '用户只是闲聊、咨询概念、询问做法或写作建议，不需要调用任何工具时使用',
       '["什么是山洪危险区","流域概况应该怎么写","山洪灾害风险隐患调查的目的","你好","介绍一下山洪灾害防治区"]',
       '{}', NULL, NULL, '{"tools":[]}', NULL,
       'enable', 70, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'llm_chat');

-- ============================================================ 路由规则（确定性协议/显式指令，不做宽泛关键词猜测） ============================================================
INSERT INTO `ai_agent_route_rule` (`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000211', 'explicit_sql', 'regex',
       '^(?:/sql|sql\s*[:：]|执行\s*sql\s*[:：])\s*([\s\S]+)$',
       '{"sql":"$1"}', NULL, 100, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000211');

INSERT INTO `ai_agent_route_rule` (`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000212', 'flood_report_agent', 'exact',
       '生成整份报告',
       '{"action":"generate"}', NULL, 90, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000212');

INSERT INTO `ai_agent_route_rule` (`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000213', 'flood_report_agent', 'regex',
       '^修改第([1-7])章(?:\s*[：:]\s*([\s\S]*))?$',
       '{"action":"modify","chapterNo":"$1","requirement":"$2"}', NULL, 90, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000213');

INSERT INTO `ai_agent_route_rule` (`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000214', 'flood_report_agent', 'event',
       '^确认(?:使用)?流域[：:]\s*([^|｜]+)[|｜](.+)$',
       '{"action":"bind","watershed":"$1","watershedCode":"$2"}', NULL, 95, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000214');

-- ============================================================ 提示词记录（AI应用管理可编辑） ============================================================
INSERT INTO `airag_app` (`id`, `create_by`, `create_time`, `update_by`, `update_time`, `name`, `descr`, `icon`, `type`,
                         `prologue`, `prompt`, `model_id`, `knowledge_ids`, `status`, `msg_num`, `metadata`, `quick_command`)
SELECT '2099990000000000107', 'admin', NOW(), 'admin', NOW(),
       '智能体路由-决策', '通用智能体路由决策层（固定选项单选）提示词，在「AI应用管理」修改保存后下一次路由生效', '', 'chatSimple',
       '',
       '你是「通用智能体意图路由」的决策器。输入是一个 JSON，包含用户消息 userMessage、页面与业务上下文 context、以及候选路由 options（每项有 code、name、whenToUse、requiredArgs）。\n你的任务：从 options 中选出最适合处理用户本次请求的唯一一项，或返回 OTHER。\n只输出一个 JSON 对象，不要输出其他文字、不要使用代码块：{"choice":"选项 code 或 OTHER","confidence":0到1之间的小数,"reason":"简短中文理由"}\n规则：\n1. choice 必须是 options 中某项的 code，或字符串 OTHER；禁止编造不存在的 code。\n2. 若用户请求明确属于某个 option 的 whenToUse，confidence 给 0.7 以上；拿不准、请求模糊、多个选项都可能或缺少关键信息时返回 OTHER。\n3. reason 用一句话说明选择理由。\n4. 必须严格输出合法 JSON。',
       NULL, '', 'enable', 10, '{"routerPromptRole":"decision"}', NULL
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `airag_app` WHERE `id` = '2099990000000000107');

INSERT INTO `airag_app` (`id`, `create_by`, `create_time`, `update_by`, `update_time`, `name`, `descr`, `icon`, `type`,
                         `prologue`, `prompt`, `model_id`, `knowledge_ids`, `status`, `msg_num`, `metadata`, `quick_command`)
SELECT '2099990000000000108', 'admin', NOW(), 'admin', NOW(),
       '智能体路由-LLM', '通用智能体 LLM 路由层提示词，在「AI应用管理」修改保存后下一次路由生效', '', 'chatSimple',
       '',
       '你是「通用智能体意图路由」的路由器。输入是一个 JSON，包含用户消息 userMessage、页面与业务上下文 context、最近对话 recentTurns、以及当前用户有权限使用的路由目录 routes（每项有 code、name、targetType、description、whenToUse、paramSchema）。\n你的任务：选择最合适的路由 routeCode，并按 paramSchema 抽取参数 args。\n只输出一个 JSON 对象，不要输出其他文字、不要使用代码块：\n{"routeCode":"路由 code","args":{},"confidence":0到1之间的小数,"reason":"简短中文理由","clarify":null}\n当请求模糊、存在多个可能路由、或缺少必填参数且无法从上下文补全时，可以改为返回澄清：\n{"routeCode":null,"args":{},"confidence":0,"reason":"...","clarify":{"question":"向用户确认的简短问题","options":[{"code":"opt1","label":"可点击选项文案","routeCode":"对应路由 code","args":{}}]}}\n规则：\n1. routeCode 必须来自 routes 目录中的 code；禁止编造不存在的 routeCode 或工具名。\n2. 必须按目标路由的 paramSchema 抽取参数：必填参数不能缺失；可从上下文 context（如 pagePath、pageContext.boundWatershed）或用户原话补全；类型按 schema（integer/enum 等）转换。\n3. 用户询问系统内统计数据（数量、分布、清单、排名、汇总等）选 survey_data_agent；明确要求生成/修改山洪报告选 flood_report_agent；查询报告进度选 report_status；查询一期成果知识库文档选 kb_agent；要求打开页面选 open_page；显式 SQL 一般已由规则层处理，未命中时可选 explicit_sql；概念咨询、做法问答、闲聊选 llm_chat。\n4. 请求模糊拿不准时，不要猜：返回 clarify，并在 options 中给出最多 3 个来自 routes 目录的候选（label 用路由名称或更自然的问法，routeCode 填对应 code，args 按 paramSchema 预填已知参数）。\n5. confidence 反映你对 routeCode 与 args 正确的把握：明确请求给 0.7 以上，模糊请求低于 0.7。\n6. 若无需调用任何系统能力（普通问答、概念、闲聊），选择 llm_chat。\n7. 必须严格输出合法 JSON，不要输出解释性文字。
示例（请求模糊时返回澄清选项，每个选项的 args 按 paramSchema 预填已知参数）：
用户：帮我查一下吕家河
{\"routeCode\":null,\"args\":{},\"confidence\":0.4,\"reason\":\"请求不够明确\",\"clarify\":{\"question\":\"您想对吕家河做哪项操作？\",\"options\":[{\"code\":\"opt1\",\"label\":\"查询调查数据\",\"routeCode\":\"survey_data_agent\",\"args\":{\"question\":\"吕家河有多少隐患点\"}},{\"code\":\"opt2\",\"label\":\"生成山洪报告\",\"routeCode\":\"flood_report_agent\",\"args\":{\"action\":\"generate\",\"watershed\":\"吕家河\"}},{\"code\":\"opt3\",\"label\":\"查看一期成果知识库\",\"routeCode\":\"kb_agent\",\"args\":{\"question\":\"吕家河的一期成果报告摘要\"}}]}}',
       NULL, '', 'enable', 10, '{"routerPromptRole":"llm"}', NULL
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `airag_app` WHERE `id` = '2099990000000000108');

-- 通用智能体开启意图路由（metadata.agentRouter="1"）；仍可在 AI应用管理 的元数据中改回 0 关闭
UPDATE `airag_app`
SET `metadata` = JSON_SET(COALESCE(NULLIF(`metadata`, ''), '{}'), '$.agentRouter', '1'),
    `update_time` = NOW()
WHERE `id` = '2099990000000000103';