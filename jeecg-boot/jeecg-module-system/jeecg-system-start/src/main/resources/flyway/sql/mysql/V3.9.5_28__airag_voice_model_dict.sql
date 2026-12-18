-- AI模型页新增「语音模型」类型，供火山方舟语音模型（TTS/ASR）配置使用。
INSERT INTO `sys_dict_item` (`id`, `dict_id`, `item_text`, `item_value`, `description`, `sort_order`, `status`, `create_by`, `create_time`, `update_by`, `update_time`, `item_color`)
SELECT '2026121800000001', '1891456510739890177', '语音模型', 'VOICE', '火山方舟语音合成/语音识别模型', 5, 1, 'jeecg', NOW(), NULL, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `sys_dict_item` WHERE `dict_id` = '1891456510739890177' AND `item_value` = 'VOICE') t);

-- 供应商字典（用于 @Dict 翻译与导出；供应商卡片本身由前端 model.json 提供）。
INSERT INTO `sys_dict_item` (`id`, `dict_id`, `item_text`, `item_value`, `description`, `sort_order`, `status`, `create_by`, `create_time`, `update_by`, `update_time`, `item_color`)
SELECT '2026121800000002', '1890229208685322242', '火山方舟语音', 'VOLCENGINE_VOICE', 'Agent Plan 语音模型（X-Api-Key + X-Api-Resource-Id）', 7, 1, 'jeecg', NOW(), NULL, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM (SELECT `id` FROM `sys_dict_item` WHERE `dict_id` = '1890229208685322242' AND `item_value` = 'VOLCENGINE_VOICE') t);
