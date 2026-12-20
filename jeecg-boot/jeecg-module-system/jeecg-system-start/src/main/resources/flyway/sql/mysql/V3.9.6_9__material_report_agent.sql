-- 资料报告 Agent：flood_report_agent 新增 generate_from_materials（根据上传资料生成报告）动作与路由配置。
-- 说明：资料报告 Agent 独立于 ai_flow（不新增/不修改 airag_flow），仅复用报告路由与统一对话框。
-- 所有语句均可重复执行；提示词仅在尚未包含关键字时追加，不覆盖手工修改。

-- ============================================================ 1. flood_report_agent 支持资料生成动作 ============================================================
UPDATE `ai_agent_route`
SET `description` = '生成、修改、大纲确认、查看进度、导出山洪灾害调查报告，基于上传资料生成报告，以及流域绑定确认',
    `when_to_use` = '用户明确要求生成整份报告、根据/基于上传资料生成报告、修改/重写某一章、先出大纲、确认大纲、查看报告进度、导出 Word，或确认选择流域时使用；普通概念咨询、写法问答、调查数据统计查询不要使用本路由',
    `examples` = '["帮我生成大崖沟流域的报告","根据上传的资料生成报告","用流域资料生成整份报告","基于资料先出一份报告大纲","先出一份大崖沟的报告大纲","确认大纲","修改第三章：表格再细化","把第三章内容再细化一下","第3章重新生成","导出 Word 报告","查看当前报告进度","报告生成好了吗","确认使用流域：大崖沟|WFD1630W00000000"]',
    `param_schema` = '{"action":{"type":"string","required":true,"enum":["generate","generate_from_materials","modify","outline","confirm_outline","status","export","bind_watershed"],"description":"操作类型：generate=生成整份报告，generate_from_materials=根据上传资料生成报告，modify=修改/重新生成单章，outline=先出大纲，confirm_outline=确认大纲并生成，status=查看进度，export=导出Word，bind_watershed=确认/绑定流域"},"watershed":{"type":"string","required":false,"description":"小流域名称或简称，例如：大崖沟流域；未提供时使用会话已绑定流域"},"watershedCode":{"type":"string","required":false,"fromContext":"boundLybm","description":"小流域编码"},"chapterNo":{"type":"integer","required":false,"description":"章节号 1-7，仅 modify 单章时填写"},"requirement":{"type":"string","required":false,"description":"生成/修改要求，例如：表格再细化"},"outline":{"type":"string","required":false,"description":"确认大纲/资料报告计划时提交的大纲 JSON（数组字符串），不传则使用会话中待确认大纲或标准提纲"},"chapterNos":{"type":"string","required":false,"description":"导出章节号，逗号分隔如 1,3,5（可选）"},"batchNo":{"type":"string","required":false,"description":"报告批次号（可选，不传取会话上下文）"},"planOnly":{"type":"boolean","required":false,"description":"仅在 generate_from_materials 时使用：true=只分析资料覆盖度并生成提纲计划，不撰写章节"}}',
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'flood_report_agent';

-- ============================================================ 2. 资料生成自然语言规则 ============================================================
INSERT INTO `ai_agent_route_rule`
(`id`, `route_code`, `match_type`, `pattern`, `arg_extract`, `context_condition`, `priority`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000218', 'flood_report_agent', 'regex',
       '^(?:请|帮我|帮忙)?[ ]*(?:根据|基于|用|结合)[ ]*(?:上传的|传入的|已有的)?[ ]*(?:流域)?资料[ ]*(?:来)?(?:生成|写|整理|辅助生成)[ ]*(?:一份|整份|一个)?[ ]*(?:山洪)?(?:调查)?报告[。！!]?$',
       '{"action":"generate_from_materials"}', NULL, 92, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_route_rule` WHERE `id` = '2099990000000000218');

-- ============================================================ 3. 提示词幂等补充 ============================================================
UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n## 资料报告生成能力补充\n- 用户要求“根据上传的资料生成报告”时，选择 flood_report_agent 的 action=generate_from_materials（可带 planOnly=true 只生成资料覆盖度与提纲计划）；该动作由独立的资料报告 Agent 执行，不经过 ai_flow 章节流程。\n- 资料报告 Agent 会先做资料证据抽取、章节覆盖度/缺口/冲突分析，再按证据约束撰写章节并保存为待审核。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000103'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%资料报告生成能力补充%';

UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n补充规则（资料报告）：\n- 用户要“根据/基于/用上传的资料生成报告”时选 flood_report_agent，action=generate_from_materials；需要先看资料覆盖度与提纲时可置 planOnly=true。\n- 普通“生成整份报告/修改第N章”仍使用 action=generate/modify，不要混用。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000108'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%资料报告%';

UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`, '\n\n补充：根据上传资料生成报告选 flood_report_agent，action=generate_from_materials（可附 planOnly）。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000107'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%generate_from_materials%';