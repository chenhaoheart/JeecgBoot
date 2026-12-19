-- 通用智能体分层意图路由：修正规则正则转义（避免 MySQL 字符串吃掉反斜杠）并补充路由参数上下文模板。
-- 说明：V3.9.6_6 中正则写了 \s / [\s\S]，在 MySQL 普通字符串里反斜杠被转义导致规则无法匹配；
-- 这里改用不含反斜杠的等价表达式（(?s) + [ ] 与 (.+)），同时保留旧脚本已应用环境的兼容升级。

UPDATE `ai_agent_route_rule`
SET `pattern` = '(?s)^(?:/sql|sql[ ]*[:：]|执行[ ]*sql[ ]*[:：])[ ]*(.+)$',
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000211';

UPDATE `ai_agent_route_rule`
SET `pattern` = '^修改第([1-7])章(?:[ ]*[：:][ ]*(.*))?$',
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000213';

UPDATE `ai_agent_route_rule`
SET `pattern` = '^确认(?:使用)?流域[：:][ ]*([^|｜]+)[|｜](.+)$',
    `update_by` = 'admin', `update_time` = NOW()
WHERE `id` = '2099990000000000214';

INSERT IGNORE INTO `ai_agent_route_config` (`config_key`, `config_value`, `description`, `update_by`, `update_time`) VALUES
('route_args_system_template', '本次请求已由意图路由解析：routeCode={routeCode}，参数 args={args}。请直接依据这些参数完成用户请求；若参数中包含 question，请把它视为用户要回答的问题，不要只回复路由已确认。', '子智能体/对话路由携带解析参数的上下文模板', 'admin', NOW());