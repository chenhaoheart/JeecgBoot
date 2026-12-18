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
