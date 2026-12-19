package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 山洪报告助手页面协议解析的用例。
 * 自然语言意图已全部交给模型（提示词可配置），代码里只保留流域点选回执这种页面固定格式的解析。
 */
class ShReportAgentServiceProtocolTest {

    @Test
    void watershedConfirmMessageIsParsed() {
        JSONObject o = ShReportAgentService.parseWatershedConfirm("确认使用流域：吕家河|WDC1400H00000000");
        assertNotNull(o);
        assertEquals("CHAT", o.getString("action"));
        assertEquals("吕家河", o.getString("confirmLymc"));
        assertEquals("WDC1400H00000000", o.getString("confirmLybm"));
        assertEquals("吕家河", o.getString("wsmc"));
        assertEquals("已选择流域：吕家河", o.getString("reply"));
    }

    @Test
    void naturalLanguageIsNotMistakenForConfirm() {
        assertNull(ShReportAgentService.parseWatershedConfirm("吕家河有多少隐患点"));
        assertNull(ShReportAgentService.parseWatershedConfirm("生成整份报告"));
        assertNull(ShReportAgentService.parseWatershedConfirm(""));
        assertNull(ShReportAgentService.parseWatershedConfirm(null));
    }
}