-- 通用智能体新建对话导航与新手引导：导航配置表、引导全局配置与首批 6 组种子命令。
-- 说明：
-- 1) 所有分组/标题/说明/图标/命令/route_args/tips 均存数据库配置，Java/Vue 不硬编码命令与文案；后续可接管理端维护。
-- 2) 导航项通过 route_code 关联 ai_agent_route，由后端按路由启用状态与当前用户权限过滤后返回前端。
-- 3) route_args 为结构化路由参数 JSON；为空/非法 JSON 时后端优雅降级，前端退回发送 prompt 走自然语言路由。
-- 所有语句均可重复执行；种子数据按 id 幂等插入，不覆盖后续手工调整。

CREATE TABLE IF NOT EXISTS `ai_agent_guide_item` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `group_code` varchar(64) NOT NULL COMMENT '分组编码，如 navigate/knowledge/data/report/material/chat',
  `group_title` varchar(100) NOT NULL COMMENT '分组标题',
  `group_desc` varchar(500) DEFAULT NULL COMMENT '分组说明',
  `group_icon` varchar(100) DEFAULT NULL COMMENT '分组图标（Iconify 名称）',
  `group_sort` int DEFAULT 0 COMMENT '分组排序，升序',
  `title` varchar(100) NOT NULL COMMENT '命令标题',
  `description` varchar(500) DEFAULT NULL COMMENT '命令说明（新手可读）',
  `icon` varchar(100) DEFAULT NULL COMMENT '命令图标（Iconify 名称）',
  `prompt` text NOT NULL COMMENT '点击后展示并发送的用户问题文本',
  `route_code` varchar(64) DEFAULT NULL COMMENT '关联 ai_agent_route.code（可选）',
  `route_args` text COMMENT '结构化路由参数 JSON（可选）',
  `required_permission` varchar(200) DEFAULT NULL COMMENT '补充权限约束（可选，可空则继承路由权限）',
  `sort_no` int DEFAULT 0 COMMENT '组内排序，升序',
  `status` varchar(20) DEFAULT 'enable' COMMENT 'enable/disable',
  `create_by` varchar(50) DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `update_by` varchar(50) DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_agent_guide_item_group` (`group_code`, `sort_no`),
  KEY `idx_ai_agent_guide_item_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通用智能体新建对话导航配置';

-- ============================================================ 引导全局配置（ai_agent_route_config） ============================================================
INSERT IGNORE INTO `ai_agent_route_config` (`config_key`, `config_value`, `description`, `update_by`, `update_time`) VALUES
('agent_guide_enabled', 'true', '通用智能体新建对话导航总开关：false 时接口返回 enabled=false', 'admin', NOW()),
('agent_guide_title', '你好，我是山水安澜智能助手', '新建对话空状态导航标题', 'admin', NOW()),
('agent_guide_subtitle', '可以直接提问，也可以从下面选择常用操作开始', '新建对话空状态导航副标题', 'admin', NOW()),
('agent_guide_tips', '["直接用中文描述需求即可，系统会自动判断是打开页面、查知识库、查调查数据还是生成报告","点击下方常用操作可以直接发起","生成或修改报告会自动打开报告工作台，可在工作台查看章节、进度和审核","流域资料上传在报告工作台的「流域资料」面板完成","输入区可切换思考深度：关闭 / 标准 / 深度"]', '新手提示列表 JSON 数组，前端逐条展示', 'admin', NOW());

-- ============================================================ 首批 6 组种子命令（navigate/knowledge/data/report/material/chat） ============================================================
-- 页面导航（open_page 路由本身不设权限码，页面级可用性由 open_page 工具兜底）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000401', 'navigate', '页面导航', '打开系统功能页面，如一张图、图像识别、AI 应用管理', 'ant-design:compass-outlined', 10,
       '打开一张图', '进入山洪灾害一张图', 'ant-design:environment-outlined',
       '打开一张图', 'open_page', '{"keyword":"一张图"}', NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000401');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000402', 'navigate', '页面导航', '打开系统功能页面，如一张图、图像识别、AI 应用管理', 'ant-design:compass-outlined', 10,
       '打开图像识别', '进入图像识别功能页面', 'ant-design:eye-outlined',
       '打开图像识别', 'open_page', '{"keyword":"图像识别"}', NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000402');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000403', 'navigate', '页面导航', '打开系统功能页面，如一张图、图像识别、AI 应用管理', 'ant-design:compass-outlined', 10,
       '打开 AI 应用管理', '管理 AI 应用与智能体配置', 'ant-design:appstore-outlined',
       '打开AI应用管理', 'open_page', '{"keyword":"AI应用管理"}', NULL, 30, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000403');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000404', 'navigate', '页面导航', '打开系统功能页面，如一张图、图像识别、AI 应用管理', 'ant-design:compass-outlined', 10,
       '打开山洪报告助手', '进入山洪报告工作台', 'ant-design:file-text-outlined',
       '打开山洪报告助手', 'open_page', '{"keyword":"山洪报告助手"}', NULL, 40, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000404');

-- 知识库问答（继承 kb_agent 路由权限 airag:knowledge:list）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000405', 'knowledge', '知识库问答', '查询一期调查成果知识库，如报告摘要、文档清单、历史写法', 'ant-design:book-outlined', 20,
       '大崖沟一期成果报告摘要', '查看大崖沟一期成果报告的核心内容摘要', 'ant-design:file-search-outlined',
       '大崖沟一期成果报告摘要', 'kb_agent', '{"question":"大崖沟一期成果报告摘要"}', NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000405');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000406', 'knowledge', '知识库问答', '查询一期调查成果知识库，如报告摘要、文档清单、历史写法', 'ant-design:book-outlined', 20,
       '知识库有哪些文档', '列出知识库中的文档清单', 'ant-design:unordered-list-outlined',
       '知识库有哪些文档', 'kb_agent', '{"question":"知识库有哪些文档"}', NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000406');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000407', 'knowledge', '知识库问答', '查询一期调查成果知识库，如报告摘要、文档清单、历史写法', 'ant-design:book-outlined', 20,
       '南峪沟原来怎么写', '参考知识库中已有报告的写法', 'ant-design:highlight-outlined',
       '南峪沟原来怎么写', 'kb_agent', '{"question":"南峪沟原来怎么写"}', NULL, 30, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000407');

-- 调查数据查询（survey_data_agent 路由无额外权限码）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000408', 'data', '调查数据查询', '查询山洪调查成果库的数量、统计、分布与排名', 'ant-design:bar-chart-outlined', 30,
       '吕家河有多少隐患点', '统计指定流域的隐患点数量', 'ant-design:database-outlined',
       '吕家河有多少隐患点', 'survey_data_agent', '{"question":"吕家河有多少隐患点"}', NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000408');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000409', 'data', '调查数据查询', '查询山洪调查成果库的数量、统计、分布与排名', 'ant-design:bar-chart-outlined', 30,
       '按县区统计防治对象', '按县区汇总防治对象数量', 'ant-design:table-outlined',
       '按县区统计防治对象', 'survey_data_agent', '{"question":"按县区统计防治对象"}', NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000409');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000410', 'data', '调查数据查询', '查询山洪调查成果库的数量、统计、分布与排名', 'ant-design:bar-chart-outlined', 30,
       '哪个乡镇隐患点最多', '按乡镇排名统计隐患点数量', 'ant-design:ordered-list-outlined',
       '哪个乡镇隐患点最多', 'survey_data_agent', '{"question":"哪个乡镇隐患点最多"}', NULL, 30, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000410');

-- 山洪报告（继承 flood_report_agent 路由权限 /super/airag/shreport/ShReportAssistant）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000411', 'report', '山洪报告', '生成大纲与整份报告、修改章节、查看进度、导出 Word', 'ant-design:file-done-outlined', 40,
       '生成整份报告', '基于大崖沟流域生成完整山洪调查报告', 'ant-design:file-add-outlined',
       '帮我生成大崖沟流域的整份报告', 'flood_report_agent', '{"action":"generate","watershed":"大崖沟流域"}', NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000411');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000412', 'report', '山洪报告', '生成大纲与整份报告、修改章节、查看进度、导出 Word', 'ant-design:file-done-outlined', 40,
       '先出一份大纲', '先生成大崖沟流域的报告大纲供确认', 'ant-design:profile-outlined',
       '先出一份大崖沟流域的报告大纲', 'flood_report_agent', '{"action":"outline","watershed":"大崖沟流域"}', NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000412');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000413', 'report', '山洪报告', '生成大纲与整份报告、修改章节、查看进度、导出 Word', 'ant-design:file-done-outlined', 40,
       '修改第三章', '对大崖沟流域报告第三章提出细化修改要求', 'ant-design:form-outlined',
       '修改大崖沟流域第三章：表格再细化', 'flood_report_agent', '{"action":"modify","watershed":"大崖沟流域","chapterNo":3,"requirement":"表格再细化"}', NULL, 30, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000413');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000414', 'report', '山洪报告', '生成大纲与整份报告、修改章节、查看进度、导出 Word', 'ant-design:file-done-outlined', 40,
       '查看当前报告进度', '查看报告各章节的生成进度', 'ant-design:sync-outlined',
       '查看当前报告进度', 'flood_report_agent', '{"action":"status"}', NULL, 40, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000414');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000415', 'report', '山洪报告', '生成大纲与整份报告、修改章节、查看进度、导出 Word', 'ant-design:file-done-outlined', 40,
       '导出 Word 报告', '导出当前报告的 Word 文档', 'ant-design:download-outlined',
       '导出Word报告', 'flood_report_agent', '{"action":"export"}', NULL, 50, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000415');

-- 流域资料（继承 report_material 路由权限 /super/airag/shreport/ShReportAssistant）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000416', 'material', '流域资料', '查看流域资料清单、解析状态与上传入口', 'ant-design:folder-open-outlined', 50,
       '当前流域有哪些资料', '查看当前流域已上传资料及解析状态', 'ant-design:unordered-list-outlined',
       '当前流域有哪些资料', 'report_material', '{"action":"list"}', NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000416');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000417', 'material', '流域资料', '查看流域资料清单、解析状态与上传入口', 'ant-design:folder-open-outlined', 50,
       '上传流域资料入口', '了解如何上传流域基础资料', 'ant-design:upload-outlined',
       '我要上传流域资料', 'report_material', '{"action":"upload"}', NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000417');

-- 普通问答（不绑定路由，前端仅发送 prompt 走自然语言路由）
INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000418', 'chat', '普通问答', '概念咨询、写作建议等开放式问答', 'ant-design:message-outlined', 60,
       '什么是山洪危险区', '了解山洪危险区的基本概念', 'ant-design:question-circle-outlined',
       '什么是山洪危险区', NULL, NULL, NULL, 10, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000418');

INSERT INTO `ai_agent_guide_item`
(`id`, `group_code`, `group_title`, `group_desc`, `group_icon`, `group_sort`, `title`, `description`, `icon`, `prompt`, `route_code`, `route_args`, `required_permission`, `sort_no`, `status`, `create_by`, `create_time`, `update_by`, `update_time`)
SELECT '2099990000000000419', 'chat', '普通问答', '概念咨询、写作建议等开放式问答', 'ant-design:message-outlined', 60,
       '流域概况应该怎么写', '获取报告章节写作建议', 'ant-design:edit-outlined',
       '流域概况应该怎么写', NULL, NULL, NULL, 20, 'enable', 'admin', NOW(), 'admin', NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ai_agent_guide_item` WHERE `id` = '2099990000000000419');
