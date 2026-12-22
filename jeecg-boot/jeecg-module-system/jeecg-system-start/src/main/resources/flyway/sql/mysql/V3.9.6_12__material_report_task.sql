-- 资料独立生成报告模式（ReportTask）：资料报告无需绑定一张图流域，报告任务用 reportId 贯穿。
-- 说明：sh_report_task 及 report_id 增量列由后端 MaterialReportSchemaInitializer 在 PostgreSQL 幂等创建；
-- 本迁移仅更新 MySQL 路由配置，使通用对话支持 reportId 参数与“不指定流域”的资料生成说明。
-- 所有语句均可重复执行。

-- ============================================================ 1. flood_report_agent 支持资料独立报告任务 reportId ============================================================
UPDATE `ai_agent_route`
SET `description` = '生成、修改、大纲确认、查看进度、导出山洪灾害调查报告，基于上传资料独立生成报告（无需绑定流域），以及流域绑定确认',
    `when_to_use` = CONCAT(`when_to_use`, '；资料报告任务场景可不指定流域，传 reportId 或按会话当前资料任务执行'),
    `examples` = JSON_ARRAY_APPEND(CAST(`examples` AS JSON), '$', '根据上传资料生成报告（不指定流域）'),
    `param_schema` = JSON_SET(CAST(`param_schema` AS JSON),
        '$.reportId', JSON_OBJECT('type', 'string', 'required', false,
            'description', '资料独立报告任务 ID（reportId，可选；不传则按会话当前资料报告任务）'),
        '$.watershed', JSON_OBJECT('type', 'string', 'required', false,
            'description', '小流域名称或简称（仅流域模式/可选关联时使用；generate_from_materials 可不填）')
    ),
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'flood_report_agent'
  AND (`param_schema` IS NULL OR NOT JSON_CONTAINS_PATH(CAST(`param_schema` AS JSON), 'one', '$.reportId'));

-- 已包含 reportId 时仅补齐说明/示例（幂等条件：when_to_use 不含“资料报告任务场景”）
UPDATE `ai_agent_route`
SET `description` = '生成、修改、大纲确认、查看进度、导出山洪灾害调查报告，基于上传资料独立生成报告（无需绑定流域），以及流域绑定确认',
    `when_to_use` = CONCAT(`when_to_use`, '；资料报告任务场景可不指定流域，传 reportId 或按会话当前资料任务执行'),
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'flood_report_agent'
  AND (`when_to_use` IS NULL OR `when_to_use` NOT LIKE '%资料报告任务场景%');

-- ============================================================ 2. report_material 路由支持 reportId ============================================================
UPDATE `ai_agent_route`
SET `description` = '查看或管理山洪报告资料（当前资料报告任务或流域资料：上传文件、解析状态、类别/章节标签、删除、重新解析）',
    `when_to_use` = CONCAT(`when_to_use`, '；资料报告任务场景按会话当前任务或 reportId 查询，不要求绑定流域'),
    `param_schema` = JSON_SET(CAST(`param_schema` AS JSON),
        '$.reportId', JSON_OBJECT('type', 'string', 'required', false,
            'description', '资料报告任务 ID（可选，不传按会话当前资料任务/流域）'),
        '$.watershed', JSON_OBJECT('type', 'string', 'required', false,
            'description', '小流域名称（可选，资料任务模式可不填）')
    ),
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'report_material'
  AND (`param_schema` IS NULL OR NOT JSON_CONTAINS_PATH(CAST(`param_schema` AS JSON), 'one', '$.reportId'));

UPDATE `ai_agent_route`
SET `description` = '查看或管理山洪报告资料（当前资料报告任务或流域资料：上传文件、解析状态、类别/章节标签、删除、重新解析）',
    `when_to_use` = CONCAT(`when_to_use`, '；资料报告任务场景按会话当前任务或 reportId 查询，不要求绑定流域'),
    `update_by` = 'admin',
    `update_time` = NOW()
WHERE `code` = 'report_material'
  AND (`when_to_use` IS NULL OR `when_to_use` NOT LIKE '%资料报告任务场景%');

-- ============================================================ 3. 提示词幂等补充（资料独立模式） ============================================================
UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`,
    '\n\n## 资料独立生成报告模式（ReportTask）\n- 用户上传资料后可直接“根据上传资料生成报告”，无需先绑定一张图流域；由 flood_report_agent 的 action=generate_from_materials 执行，可传 reportId（资料报告任务 ID），不传则使用会话当前资料报告任务。\n- 资料报告任务模式 mode=material 时不使用一张图实测数据包，所有事实来自上传资料，缺失写「暂无调查数据」；可选关联一张图流域后升级为 hybrid 模式叠加数据包。\n- 章节审核/编辑/导出/重新生成按 reportId 或 batchNo 进行，普通流域报告仍走 generate/modify/outline 等旧动作。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` IN ('2099990000000000103', '2099990000000000108')
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%资料独立生成报告模式%';

UPDATE `airag_app`
SET `prompt` = CONCAT(`prompt`,
    '\n\n补充：上传资料生成报告（资料独立模式）选 flood_report_agent，action=generate_from_materials，可不填 watershed；有 reportId 时一并传入。'),
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000107'
  AND `prompt` IS NOT NULL AND `prompt` NOT LIKE '%资料独立模式%';