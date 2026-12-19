package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 山洪报告助手意图规则的回归用例。
 * 规则层优先于模型且模型没有纠正机会，所以这里只守两件事：
 * 明确的指令必须被识别；提问和咨询不能被判成生成、修改、导出等动作。
 */
class ShReportAgentServiceIntentTest {

    private final ShReportAgentService service = new ShReportAgentService();

    private JSONObject rule(String msg) {
        return service.ruleBasedIntent(msg);
    }

    private void assertAction(String expected, String msg) {
        JSONObject o = rule(msg);
        assertEquals(expected, o.getString("action"), "指令识别不符：" + msg);
        assertFalse(o.getBooleanValue("consultative"), "指令不应被标成咨询：" + msg);
    }

    private void assertChat(String msg) {
        JSONObject o = rule(msg);
        assertEquals("CHAT", o.getString("action"), "提问不应被判成报告动作：" + msg);
        assertNull(o.getString("reply"), "普通问答不应带回执：" + msg);
    }

    private void assertConsultative(String msg) {
        assertChat(msg);
        assertTrue(rule(msg).getBooleanValue("consultative"), "咨询句应直接进入问答、跳过意图模型：" + msg);
    }

    @Test
    void explicitCommandsAreStillRecognized() {
        assertAction("GENERATE_ALL", "生成大崖沟流域的整份报告");
        assertAction("GENERATE_ALL", "帮我生成大崖沟的报告");
        assertAction("GENERATE_ALL", "生成报告");
        assertAction("GENERATE_ALL", "重新生成报告");
        assertAction("GENERATE_ALL", "能不能帮我生成报告");
        assertAction("GENERATE_CHAPTER", "修改第三章，表格再细化");
        assertAction("GENERATE_CHAPTER", "请修改第三章");
        assertAction("GENERATE_CHAPTER", "第三章太短了，重新生成一下");
        assertAction("GENERATE_CHAPTER", "把第三章各隐患点的治理状态写清楚");
        assertAction("GENERATE_CHAPTER", "现在可以修改第三章了吗");
        assertEquals(3, rule("修改第三章，表格再细化").getIntValue("chapterNo"));
        assertAction("QUERY_STATUS", "查看当前报告进度");
        assertAction("QUERY_STATUS", "生成了吗");
        assertAction("QUERY_STATUS", "进度怎么样了");
        assertAction("QUERY_STATUS", "第三章状态如何");
        assertAction("EXPORT", "导出 Word");
        assertAction("EXPORT", "导出");
        assertAction("EXPORT", "导出第三章");
        assertAction("EXPORT", "这个报告能导出吗");
        assertAction("PREPARE_OUTLINE", "先出个大纲");
        assertAction("PREPARE_OUTLINE", "先给我列一份大纲看看");
        assertAction("QUERY_KB", "大崖沟成果报告摘要写了什么");
        assertAction("QUERY_KB", "外业调查成果报告摘要写了什么");
        assertAction("QUERY_KB", "南峪沟原来怎么写的");
        assertAction("QUERY_DATA", "当前流域的防治对象按类型分布如何");
        assertAction("QUERY_DATA", "大崖沟流域有多少个隐患点");
        // 修改要求里带“分析一下/说明”这类词，仍然是修改指令
        assertAction("GENERATE_CHAPTER", "修改第3章：重新分析一下壅水计算");
        assertEquals(3, rule("修改第3章：重新分析一下壅水计算").getIntValue("chapterNo"));
    }

    @Test
    void knowledgeQuestionsGoToStraightToChat() {
        assertConsultative("如何生成一份山洪报告？");
        assertConsultative("报告生成的原理是什么？");
        assertConsultative("山洪报告进度怎么计算？");
        assertConsultative("大纲是什么？");
        assertConsultative("山洪调查的技术框架是什么");
        assertConsultative("流域概况应该怎么写？");
        assertConsultative("这份报告的影响分析部分写得怎么样");
        assertConsultative("请结合知识库说明山洪调查的技术路线");
        assertConsultative("山洪调查如何开展？");
        assertConsultative("这个报告是谁帮我写的？");
        assertConsultative("历史灾害部分情况怎么样了？");
        assertConsultative("小流域一般包括哪些内容");
        assertConsultative("隐患点的判别标准是什么");
        assertConsultative("第三章还需要完善吗");
        assertConsultative("报告在哪下载");
    }

    @Test
    void otherQuestionsFallThroughToChatInsteadOfCommands() {
        // 没有明显问法、规则层判不出意图的，交给意图模型；规则兜底结果只能是 CHAT
        assertChat("防治区分析的写作要点");
        assertChat("帮我看看这份报告写得怎么样");
        // 只提到“知识库”三个字、没有检索说法的，不再强制走一期成果库
        assertChat("知识库里的规范和我现在写的内容有关联吗");
        // 带着祈使词的“哪里需要修改”是在征求意见，不能真去改章节
        assertChat("请帮我看看第三章哪里需要修改");
    }

    @Test
    void statsQuestionsKeepDataRoute() {
        // 问数量、分布的必须有数据出处，仍走统计查询
        assertAction("QUERY_DATA", "山洪灾害风险隐患有哪些类型？");
        assertAction("QUERY_DATA", "全县有多少个小流域");
    }

    @Test
    void watershedConfirmationIsUnchanged() {
        JSONObject o = rule("确认使用流域：大崖沟流域|623021020001");
        assertEquals("CHAT", o.getString("action"));
        assertEquals("623021020001", o.getString("confirmLybm"));
        assertEquals("大崖沟流域", o.getString("confirmLymc"));
    }
}
