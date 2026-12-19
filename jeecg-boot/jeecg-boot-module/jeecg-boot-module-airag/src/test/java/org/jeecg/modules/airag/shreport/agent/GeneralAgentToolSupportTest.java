package org.jeecg.modules.airag.shreport.agent;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.service.ShReportAgentService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通用智能体工具的纯逻辑回归用例：页面匹配、流域选择、交接指令、进度文本。
 * 交接指令必须能被山洪报告助手的规则直接识别，否则跳转过去只会得到一句闲聊。
 */
class GeneralAgentToolSupportTest {

    private static final GeneralAgentToolSupport.Page ONE_MAP = new GeneralAgentToolSupport.Page("山洪一张图", "/super/airag/shreport/ShReportOneMap");
    private static final GeneralAgentToolSupport.Page ASSISTANT = new GeneralAgentToolSupport.Page("山洪报告助手", "/super/airag/shreport/ShReportAssistant");
    private static final GeneralAgentToolSupport.Page IMG_REC = new GeneralAgentToolSupport.Page("图像识别", "/super/airag/imgrec/ImageRecognition");
    private static final GeneralAgentToolSupport.Page VOICE_REC = new GeneralAgentToolSupport.Page("语音识别", "/super/airag/voice/VoiceRecognition");
    private static final GeneralAgentToolSupport.Page USER = new GeneralAgentToolSupport.Page("用户管理", "/isystem/user");
    private static final GeneralAgentToolSupport.Page ROLE = new GeneralAgentToolSupport.Page("角色管理", "/isystem/role");
    private static final GeneralAgentToolSupport.Page APP = new GeneralAgentToolSupport.Page("AI应用管理", "/super/airag/aiapp");

    private final List<GeneralAgentToolSupport.Page> pages = List.of(ONE_MAP, ASSISTANT, IMG_REC, VOICE_REC, USER, ROLE, APP,
            new GeneralAgentToolSupport.Page("用户管理", "/isystem/user"));

    @Test
    void pageIsMatchedByExactNameOrContainment() {
        assertEquals(IMG_REC, GeneralAgentToolSupport.pickPage("图像识别", pages));
        assertEquals(IMG_REC, GeneralAgentToolSupport.pickPage("打开图像识别页面", pages));
        assertEquals(ONE_MAP, GeneralAgentToolSupport.pickPage("一张图", pages));
        assertEquals(ONE_MAP, GeneralAgentToolSupport.pickPage("打开一张图", pages));
        assertEquals(APP, GeneralAgentToolSupport.pickPage("进入AI应用管理界面", pages));
        // 同一个页面挂在多个菜单下不会当成歧义
        assertEquals(USER, GeneralAgentToolSupport.pickPage("用户管理", pages));
    }

    @Test
    void ambiguousOrUnknownPageIsNotOpened() {
        assertNull(GeneralAgentToolSupport.pickPage("识别", pages), "「图像识别」「语音识别」同分时应让用户确认");
        assertNull(GeneralAgentToolSupport.pickPage("管理", pages), "一个字不足以确定页面");
        assertNull(GeneralAgentToolSupport.pickPage("报表", pages), "没有命中的页面不能乱跳");
        assertNull(GeneralAgentToolSupport.pickPage("", pages));
        assertNull(GeneralAgentToolSupport.pickPage("一张图", null));
        assertEquals(List.of(ONE_MAP), GeneralAgentToolSupport.candidatePages("一张图", pages));
        assertEquals(List.of(IMG_REC, VOICE_REC), GeneralAgentToolSupport.candidatePages("识别", pages));
        assertTrue(GeneralAgentToolSupport.candidatePages("报表", pages).isEmpty());
    }

    @Test
    void keywordFillersAreStripped() {
        assertEquals("图像识别", GeneralAgentToolSupport.cleanKeyword("请帮我打开图像识别的页面"));
        assertEquals("一张图", GeneralAgentToolSupport.cleanKeyword(" 打开 一张图 "));
        assertEquals("", GeneralAgentToolSupport.cleanKeyword(null));
    }

    @Test
    void handoffMessagesAreRecognizedByReportAssistantRules() {
        ShReportAgentService assistant = new ShReportAgentService();

        JSONObject whole = assistant.ruleBasedIntent(GeneralAgentToolSupport.buildGenerateMessage(0, null));
        assertEquals("GENERATE_ALL", whole.getString("action"));

        JSONObject chapter = assistant.ruleBasedIntent(GeneralAgentToolSupport.buildGenerateMessage(3, "把表格再细化一下"));
        assertEquals("GENERATE_CHAPTER", chapter.getString("action"));
        assertEquals(3, chapter.getIntValue("chapterNo"));
        assertEquals(GeneralAgentToolSupport.buildGenerateMessage(3, "把表格再细化一下"), chapter.getString("requirement"));

        // 修改要求里带“分析一下”这类词，仍然是修改指令而不是咨询
        JSONObject withAnalysis = assistant.ruleBasedIntent(GeneralAgentToolSupport.buildGenerateMessage(4, "重新分析一下壅水计算"));
        assertEquals("GENERATE_CHAPTER", withAnalysis.getString("action"));

        JSONObject noRequirement = assistant.ruleBasedIntent(GeneralAgentToolSupport.buildGenerateMessage(1, " "));
        assertEquals("修改第1章", noRequirement.getString("requirement"));
    }

    @Test
    void watershedIsPickedOnlyWhenUnambiguous() {
        Map<String, Object> dyg = watershed("623021020001", "大崖沟流域");
        Map<String, Object> tzg = watershed("623021020002", "塔子沟流域");
        assertEquals(dyg, GeneralAgentToolSupport.pickWatershed("随便", List.of(dyg)));
        // 多条时按名称（忽略末尾“流域”）精确对上
        assertEquals(dyg, GeneralAgentToolSupport.pickWatershed("大崖沟", List.of(dyg, tzg)));
        assertNull(GeneralAgentToolSupport.pickWatershed("沟", List.of(dyg, tzg)), "多条相近流域应让用户确认");
        assertNull(GeneralAgentToolSupport.pickWatershed("大崖沟", List.of()));
        assertNull(GeneralAgentToolSupport.pickWatershed("大崖沟", null));
    }

    @Test
    void chapterNoRangeIsValidated() {
        assertTrue(GeneralAgentToolSupport.validChapterNo(null));
        assertTrue(GeneralAgentToolSupport.validChapterNo(0));
        assertTrue(GeneralAgentToolSupport.validChapterNo(7));
        assertFalse(GeneralAgentToolSupport.validChapterNo(8));
        assertFalse(GeneralAgentToolSupport.validChapterNo(-1));
    }

    @Test
    void statusTextSummarisesChapters() {
        List<Map<String, Object>> rows = List.of(
                chapter("一、流域概况", ShReportConstants.STATUS_PASS, null),
                chapter("三、外业调查成果", ShReportConstants.STATUS_GENERATING, null),
                chapter("四、影响分析", ShReportConstants.STATUS_FAILED, "流程超时"));
        String text = GeneralAgentToolSupport.buildStatusText("大崖沟流域", "B001", rows);
        assertTrue(text.contains("「大崖沟流域」最近一次报告（批次 B001）"), text);
        assertTrue(text.contains("- 一、流域概况：已通过"), text);
        assertTrue(text.contains("- 四、影响分析：失败（流程超时）"), text);
        assertTrue(text.trim().endsWith("已通过 1/3 章。"), text);

        String empty = GeneralAgentToolSupport.buildStatusText("大崖沟流域", "B002", List.of());
        assertTrue(empty.contains("还没有生成任何章节"), empty);
    }

    private static Map<String, Object> watershed(String lybm, String lymc) {
        Map<String, Object> row = new HashMap<>();
        row.put("lybm", lybm);
        row.put("lymc", lymc);
        return row;
    }

    private static Map<String, Object> chapter(String name, String status, String failReason) {
        Map<String, Object> row = new HashMap<>();
        row.put("chapter_name", name);
        row.put("status", status);
        row.put("fail_reason", failReason);
        return row;
    }
}
