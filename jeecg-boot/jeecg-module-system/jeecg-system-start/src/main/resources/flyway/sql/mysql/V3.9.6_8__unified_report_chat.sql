-- 通用智能体与山洪报告助手对话融合（V1.1）：报告路由动作、资料 Agent 路由、思考模式提示词与路由提示词补充。
-- 说明：
-- 1) 路由目录/示例/参数/规则全部落在数据库配置表，Java 代码不硬编码意图规则/示例/阈值/提示词。
-- 2) 提示词记录（airag_app 103/108/109）仍可在「AI应用管理」中继续修改；本脚本仅幂等补充/插入，不覆盖已有手工修改。
-- 所有语句均可重复执行。

-- ============================================================ 1. flood_report_agent 升级为完整报告动作路由 ============================================================
UPDATE `ai_agent_route`
SET `name` = '山洪报告助手',
    `description` = '生成、修改、大纲确认、查看进度、导出山洪灾害调查报告，以及流域绑定确认',
    `when_to_use` = '用户明确要求生成整份报告、修改/重写某一章、先出大纲、确认大纲、查看报告进度、导出 Word，或确认选择流域时使用；普通概念咨询、写法问答、调查数据统计查询不要使用本路由',
    `examples` = '["帮我生成大崖沟流域的报告","帮我生成大崖沟流域的整份报告","先出一份大崖沟的报告大纲","确认大纲","修改第三章：表格再细化","把第三章内容再细化一下","第3章重新生成","导出 Word 报告","查看当前报告进度","报告生成好了吗","确认使用流域：大崖沟|WFD1630W00000000"]',
    `param_schema` = '{"action":{"type":"string","required":true,"enum":["generate","modify","outline","confirm_outline","status","export","bind_watershed"],"description":"操作类型：generate=生成整份报告，modify=修改/重新生成单章，outline=先出大纲，confirm_outline=确认大纲并生成，status=查看进度，export=导出Word，bind_watershed=确认/绑定流域"},"watershed":{"type":"string","required":false,"description":"小流域名称或简称，例如：大崖沟流域；未提供时使用会话已绑定流域"},"watershedCode":{"type":"string","required":false,"fromContext":"boundLybm","description":"小流域编码"},"chapterNo":{"type":"integer","required":false,"description":"章节号 1-7，仅 modify 单章时填写"},"requirement":{"type":"string","required":false,"description":"生成/修改要求，例如：表格再细化"},"outline":{"type":"string","required":false,"description":"确认大纲时提交的大纲 JSON（数组字符串），不传则使用会话中待确认大纲"},"chapterNos":{"type":"string","required":false,"description":"导出章节号，逗号分隔如 1,3,5（可选）"},"batchNo":{"type":"string","required":false,"description":"报告批次号（可选，不传取会话上下文）"}}',
    `required_permission` = '/super/airag/shreport/ShReportAssistant',
    `tool_scope` = '{"tools":["generate_flood_report","get_flood_report_status","report_material"],"actionToolMap":{"generate":"generate_flood_report","modify":"generate_flood_report","status":"get_flood_report_status"},"directNoToolActions":["bind_watershed","outline","confirm_outline","export"]}',
    `execution_prompt` = '你是山洪报告助手子智能体。通用路由层已解析 action 与参数；统一入口会直接调用报告域服务执行，不需要再生成报告正文。若在回退链路中被调用：生成/修改报告调用 generate_flood_report，查询进度调用 get_flood_report_status；参数必须来自路由解析结果或对话，不要编造流域。',
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'flood_report_agent';

-- 报告相关规则修正为统一动作枚举（回执规则）
UPDATE `ai_agent_route_rule`
SET `pattern` = '^确认(?:使用)?流域[：:][ ]*([^|｜]+)[|｜](.+)$',
    `arg_extract` = '{"action":"bind_watershed","watershed":"$1","watershedCode":"$2"}',
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `id` = '2099990000000000214';

-- ============================================================ 2. 新增资料 Agent 路由 report_material ============================================================
INSERT INTO `ai_agent_route`
(`id`, `code`, `name`, `target_type`, `target_id`, `description`, `when_to_use`, `examples`, `param_schema`, `required_permission`, `thresholds`, `tool_scope`, `execution_prompt`, `status`, `sort_no`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000208', 'report_material', '流域资料管理', 'SUB_AGENT', 'report_material',
       '查看或管理山洪报告工作台的流域资料（上传文件、解析状态、类别/章节标签、删除、重新解析）',
       '用户询问当前流域上传了哪些资料、资料解析进度、删除/重新解析资料，或询问上传资料入口时使用；发送报告生成/修改请求时不要使用本路由',
       '["当前流域有哪些资料","查看流域资料清单","哪些资料还没解析完成","删除资料3","重新解析资料3","我要上传流域资料"]',
       '{"action":{"type":"string","required":true,"enum":["list","delete","reparse","update","upload"],"description":"资料操作：list=查看清单与解析状态，delete=删除，reparse=重新解析，update=调整标签，upload=获取上传入口引导"},"watershed":{"type":"string","required":false,"description":"小流域名称（可选，默认当前会话绑定流域）"},"watershedCode":{"type":"string","required":false,"description":"小流域编码（可选）"},"batchNo":{"type":"string","required":false,"description":"批次号（可选）"},"id":{"type":"integer","required":false,"description":"资料 id（delete/reparse/update 必填）"},"category":{"type":"string","required":false,"description":"资料类别：基础数据/历史山洪调查/现场照片图纸/其他"},"chapterNos":{"type":"string","required":false,"description":"适用章节号，逗号分隔如 1,3,5"},"dataOverride":{"type":"string","required":false,"description":"是否以此为准：true/false"}}',
       '/super/airag/shreport/ShReportAssistant', NULL,
       '{"tools":["report_material"],"actionToolMap":{"list":"report_material","delete":"report_material","reparse":"report_material","update":"report_material","upload":"report_material"}}',
       '你是流域资料管理子智能体。根据工具返回结果用简洁中文告知用户资料清单/解析状态或操作结果；用户要上传资料时说明到报告工作台的「流域资料」面板上传，不要声称对话内已上传成功。',
       'enable', 25, 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route` WHERE `code` = 'report_material');

-- 显式“确认大纲”“导出 Word”协议规则（确定性指令，自然语言仍由语义/决策/LLM 路由解析）
INSERT INTO `ai_agent_route_rule`
(`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000215', 'flood_report_agent', 'regex',
       '^(?:确认大纲|大纲确认|确认大纲并生成|按大纲生成)[。！!]?$',
       '{"action":"confirm_outline"}', NULL, 95, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000215');

INSERT INTO `ai_agent_route_rule`
(`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000216', 'flood_report_agent', 'regex',
       '^(?:导出|下载)[ ]*word(?:[ ]*报告)?[。！!]?$',
       '{"action":"export"}', NULL, 94, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000216');

INSERT INTO `ai_agent_route_rule`
(`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000217', 'flood_report_agent', 'regex',
       '^(?:先|请)?[ ]*(?:出|生成|列|给)[ ]*(?:一份|一个)?[ ]*(?:报告)?[ ]*大纲(?:看看|吧)?[。！!]?$',
       '{"action":"outline"}', NULL, 93, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000217');

-- ============================================================ 3. 深度思考引导提示词（可在 AI 应用管理修改） ============================================================
INSERT INTO `airag_app`
(`id`, `create_by`, `create_time`, `update_by`, `update_time`, `name`, `descr`, `icon`, `type`,
 `prologue`, `prompt`, `model_id`, `knowledge_ids`, `status`, `msg_num`, `metadata`, `quick_command`)
SELECT '2099990000000000109', 'admin', NOW(), 'admin', NOW(),
       '通用智能体-深度思考', '通用对话框与报告助手「深度」思考模式注入的系统提示词，可在「AI应用管理」修改，保存后下一次对话生效', '', 'chatSimple',
       '',
       '请在回答前进行深入、细致的推理分析：梳理问题中的关键事实、约束条件与数据关系，必要时分步骤验证，再给出结构清晰、结论明确的最终回答。',
       NULL, '', 'enable', 10, '{"thoughtPromptRole":"deep"}', NULL
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `airag_app` WHERE `id` = '2099990000000000109');

-- ============================================================ 4. 提示词幂等补充（不覆盖已手工修改内容） ============================================================
-- 通用智能体应用提示词：补充报告动作与资料工具说明（仅当尚未包含关键字时追加）
UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n## 报告与资料能力补充\n- 报告生成、修改、先出大纲、确认大纲、导出 Word、查看报告进度由通用路由解析后交给山洪报告执行器在对话内完成；发起生成/修改后会打开报告工作台查看章节与审核。\n- 流域资料清单/解析状态查询可调用 report_material 工具；资料上传仍在报告工作台的「流域资料」面板完成。\n- 思考模式（关闭/标准/深度）由对话框按会话保存，会同时作用于普通问答与报告生成。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000103'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%报告与资料能力补充%';

-- LLM 路由层提示词：补充 flood_report_agent 动作枚举与 report_material 路由说明（仅当尚未包含关键字时追加）
UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n补充规则（报告与资料）：\n- flood_report_agent 的 action 必须从 paramSchema 枚举选择：generate=生成整份报告，modify=修改/重新生成单章（chapterNo 1-7），outline=先出大纲，confirm_outline=确认大纲并生成，status=查看进度，export=导出 Word，bind_watershed=确认/绑定流域。生成/修改/大纲未提供 watershed 时可不填，执行器会按上下文绑定或给出流域候选。\n- 查询/管理当前流域上传资料或解析状态选 report_material（action=list/delete/reparse/update/upload）。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000108'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%报告与资料%';

-- 决策层提示词：补充报告动作参数取值说明（仅当尚未包含关键字时追加）
UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n补充：报告请求选 flood_report_agent，并按 paramSchema 给出 action（generate/modify/outline/confirm_outline/status/export/bind_watershed）及已知参数；资料清单/解析状态选 report_material。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000107'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%报告请求选 flood_report_agent%';