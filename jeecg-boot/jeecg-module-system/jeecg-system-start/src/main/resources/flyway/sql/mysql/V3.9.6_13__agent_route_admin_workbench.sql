-- 通用智能体路由管理 UI（路由运营台）：AI应用平台下新增「智能体路由」菜单与按钮权限，仅授权系统管理员角色。
-- 说明：
-- 1) 菜单与按钮权限仅控制运营台自身访问；路由/规则/配置/导航项数据仍存储在既有 ai_agent_route* 表，不新增业务表。
-- 2) 所有语句均可重复执行（按主键/角色权限关系幂等判断）。

-- ============================================================ 1. 菜单 ============================================================
INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000501', '1892553163993931777', '智能体路由', '/super/airag/router/AgentRouteWorkbench',
       'super/airag/router/AgentRouteWorkbench', 1, '', NULL, 1, NULL, '0',
       60, 0, 'ant-design:branches-outlined', 1, 0, 0, 0,
       '通用智能体意图路由管理（能力台账、路由/规则/全局配置/导航项、试路由）',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000501');

-- ============================================================ 2. 按钮权限 ============================================================
INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000502', '2099990000000000501', '查看智能体路由', NULL, NULL, 0, NULL, NULL, 2, 'airag:router:view', '1',
       NULL, 0, NULL, 1, 0, 0, 0, '查看总览、路由目录、规则、能力台账、全局配置、导航项',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000502');

INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000503', '2099990000000000501', '编辑路由与规则', NULL, NULL, 0, NULL, NULL, 2, 'airag:router:route:edit', '1',
       NULL, 0, NULL, 1, 0, 0, 0, '新增/编辑/启停路由、规则、导航项',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000503');

INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000504', '2099990000000000501', '删除路由与规则', NULL, NULL, 0, NULL, NULL, 2, 'airag:router:route:delete', '1',
       NULL, 0, NULL, 1, 0, 0, 0, '删除路由、规则、导航项',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000504');

INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000505', '2099990000000000501', '保存路由全局配置', NULL, NULL, 0, NULL, NULL, 2, 'airag:router:config:edit', '1',
       NULL, 0, NULL, 1, 0, 0, 0, '保存语义/决策/LLM/澄清/兜底/导航全局配置',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000505');

INSERT INTO `sys_permission`
(`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`, `menu_type`, `perms`, `perms_type`,
 `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`, `description`,
 `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000506', '2099990000000000501', '试路由与规则匹配测试', NULL, NULL, 0, NULL, NULL, 2, 'airag:router:simulate', '1',
       NULL, 0, NULL, 1, 0, 0, 0, '沙盒试路由（不执行真实动作）与规则层试匹配',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000506');

-- ============================================================ 3. 授权给系统管理员角色 ============================================================
INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000511', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000501', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000501');

INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000512', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000502', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000502');

INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000513', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000503', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000503');

INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000514', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000504', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000504');

INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000515', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000505', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000505');

INSERT INTO `sys_role_permission` (`id`, `role_id`, `permission_id`, `data_rule_ids`, `operate_date`, `operate_ip`)
SELECT '2099990000000000516', 'f6817f48af4fb3af11b9e8bf182f618b', '2099990000000000506', NULL, NOW(), '127.0.0.1'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission`
  WHERE `role_id` = 'f6817f48af4fb3af11b9e8bf182f618b' AND `permission_id` = '2099990000000000506');
