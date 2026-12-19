-- 火山方舟语音模型：AI模型页新增「语音模型」类型与供应商字典，并预置一条未激活的语音合成/语音识别模型配置
-- （未激活，需填入 Agent Plan 专属 API Key 后保存并激活）。
-- 原拆分为 V3.9.5_28 / V3.9.5_29 两个脚本；因版本号低于当时库内已应用的 3.9.6.1 会被 Flyway 忽略并导致校验失败，
-- 合并为 3.9.6_3，与其它 3.9.6.x 脚本一起按顺序应用。所有语句均幂等（WHERE NOT EXISTS）。

-- AI模型页新增「语音模型」类型，供火山方舟语音模型（TTS/ASR）配置使用。
INSERT INTO `sys_dict_item` (`id`, `dict_id`, `item_text`, `item_value`, `description`, `sort_order`, `status`, `create_by`, `create_time`, `update_by`, `update_time`, `item_color`)
SELECT '2026121800000001', '1891456510739890177', '语音模型', 'VOICE', '火山方舟语音合成/语音识别模型', 5, 1, 'jeecg', NOW(), NULL, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `sys_dict_item` WHERE `dict_id` = '1891456510739890177' AND `item_value` = 'VOICE') t);

-- 供应商字典（用于 @Dict 翻译与导出；供应商卡片本身由前端 model.json 提供）。
INSERT INTO `sys_dict_item` (`id`, `dict_id`, `item_text`, `item_value`, `description`, `sort_order`, `status`, `create_by`, `create_time`, `update_by`, `update_time`, `item_color`)
SELECT '2026121800000002', '1890229208685322242', '火山方舟语音', 'VOLCENGINE_VOICE', 'Agent Plan 语音模型（X-Api-Key + X-Api-Resource-Id）', 7, 1, 'jeecg', NOW(), NULL, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `sys_dict_item` WHERE `dict_id` = '1890229208685322242' AND `item_value` = 'VOLCENGINE_VOICE') t);

-- AI模型页预置火山方舟语音模型配置（未激活，需填入 Agent Plan 专属 API Key 后保存并激活）。
INSERT INTO `airag_model`
  (`id`, `create_by`, `create_time`, `update_by`, `update_time`, `sys_org_code`, `tenant_id`,
   `name`, `provider`, `model_name`, `credential`, `base_url`, `model_type`, `model_params`, `activate_flag`, `iz_default`)
SELECT '2026121800000011', 'jeecg', NOW(), NULL, NULL, 'A04', NULL,
       '火山方舟语音合成', 'VOLCENGINE_VOICE', 'doubao-seed-tts-2.0',
       '{"apiKey":"","secretKey":"","httpVersionOne":1,"resourceId":"seed-tts-2.0"}',
       'https://openspeech.bytedance.com/api/v3/plan/tts/unidirectional', 'VOICE',
       '{"voice":"zh_female_gaolengyujie_uranus_bigtts","speed":1.0}', 0, 1
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `airag_model` WHERE `id` = '2026121800000011') t);

INSERT INTO `airag_model`
  (`id`, `create_by`, `create_time`, `update_by`, `update_time`, `sys_org_code`, `tenant_id`,
   `name`, `provider`, `model_name`, `credential`, `base_url`, `model_type`, `model_params`, `activate_flag`, `iz_default`)
SELECT '2026121800000012', 'jeecg', NOW(), NULL, NULL, 'A04', NULL,
       '火山方舟语音识别', 'VOLCENGINE_VOICE', 'doubao-seed-asr-2.0',
       '{"apiKey":"","secretKey":"","httpVersionOne":1,"resourceId":"volc.seedasr.sauc.duration"}',
       'wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_async', 'VOICE', NULL, 0, 0
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `airag_model` WHERE `id` = '2026121800000012') t);