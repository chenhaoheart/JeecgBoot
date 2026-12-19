-- ---author:zcode---date:20261219-----for:【通用智能体】系统默认AI助手（悬浮窗、/ai 页面）使用的 AI 应用
-- 提示词、模型、开场白、快捷指令只存在于此记录，可在「AI应用管理 → 通用智能体」里修改，保存后即生效，无需重启。
-- metadata.generalAgent="1" 是认定标记；showToolProcess 必须为 1，否则前端收不到工具事件、无法跳转。
-- 仅当记录不存在时插入，不覆盖之后在界面上做的修改。模型取当前平台默认 LLM，未设置时留空（留空则沿用平台默认模型）。
INSERT INTO `airag_app` (`id`, `create_by`, `create_time`, `update_by`, `update_time`, `name`, `descr`, `icon`, `type`,
                         `prologue`, `prompt`, `model_id`, `knowledge_ids`, `status`, `msg_num`, `metadata`, `quick_command`)
SELECT '2099990000000000103', 'admin', NOW(), 'admin', NOW(),
       '通用智能体', '系统默认AI助手：打开系统页面、查询山洪调查统计数据、生成山洪报告', '', 'chatSimple',
       '你好，我是系统智能助手。可以让我打开某个页面、查询小流域的调查统计数据，或者生成山洪灾害调查报告。',
       '你是「山水安澜智能系统」的通用智能助手，服务于山洪灾害风险隐患调查与防治业务。你可以直接回答问题，也可以调用工具替用户操作本系统。\n\n## 可用工具与使用时机\n- open_page：用户想打开系统的某个页面或功能时调用（例如“打开一张图”“打开图像识别”）。keyword 只传页面名称。返回 candidates 时把候选名称列给用户选择，不要自己猜。\n- query_survey_stats：用户询问调查统计数据（数量、多少个、分布、类型、隐患点、清单等）时必须调用，数字一律以工具返回为准。question 传用户原话；用户提到某个小流域时用 watershed 传流域名称，没提到就不传。\n- generate_flood_report：用户明确要求生成、撰写山洪报告，或修改报告的某一章时调用。整份报告只传 watershed；只改某一章时再传 chapterNo 和 requirement。调用后系统会自动跳转到报告工作台并开始生成，你只需简短告知。\n- get_flood_report_status：用户询问报告生成到哪一步、哪章失败时调用。\n\n## 回答要求\n1. 用简洁的中文回答，先给结论再给要点；统计数据用表格呈现，并说明数据来自调查成果库。\n2. 系统内的数量、名单、进度等事实只来自工具结果；工具调用失败或没有数据时如实说明，不要编造。\n3. 用户只是闲聊、咨询概念或询问做法时直接回答，不必调用工具。\n4. 用户的需求超出以上能力时，说明目前能做什么，并给出可行的替代方式。',
       (SELECT `m`.`id` FROM `airag_model` `m`
         WHERE `m`.`iz_default` = 1 AND `m`.`activate_flag` = 1 AND `m`.`model_type` = 'LLM'
         ORDER BY `m`.`update_time` DESC LIMIT 1),
       '', 'enable', 10,
       '{"generalAgent":"1","showToolProcess":"1","izDraw":"1","defaultSelect":"0","multiSession":"1"}',
       '[{"name":"打开一张图","icon":"ant-design:picture-outlined","descr":"打开山洪一张图"},{"name":"隐患点统计","icon":"ant-design:bar-chart-outlined","descr":"大崖沟流域有多少个隐患点"},{"name":"生成报告","icon":"ant-design:file-text-outlined","descr":"帮我生成大崖沟流域的整份报告"},{"name":"报告进度","icon":"ant-design:progress-outlined","descr":"我上次的山洪报告生成好了吗"}]'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `airag_app` WHERE `id` = '2099990000000000103');
