package org.jeecg.modules.airag.shreport.materialagent;

import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资料证据规则抽取、分块、章节裁剪与引用核验纯逻辑用例。
 */
class MaterialEvidenceAndVerifierTest {

    @Test
    void ruleExtractionFindsYearNumbersAndDescriptions() {
        String text = "2020年8月发生历史山洪，受威胁人口210人，流域面积12.5平方公里，主沟长度6.8km，冲毁桥涵3处。";
        List<Map<String, Object>> facts = MaterialEvidenceService.extractByRules(text, "5", "第1页");
        assertFalse(facts.isEmpty());
        assertTrue(facts.stream().anyMatch(f -> "year".equals(f.get("factType")) && "2020".equals(f.get("factValue"))));
        assertTrue(facts.stream().anyMatch(f -> "number".equals(f.get("factType")) && "12.5".equals(f.get("factValue"))));
        assertTrue(facts.stream().anyMatch(f -> "number".equals(f.get("factType")) && "6.8".equals(f.get("factValue"))));
        assertTrue(facts.stream().anyMatch(f -> "5".equals(f.get("chapterNos"))));
    }

    @Test
    void buildChunksSplitsExcelBySheet() {
        MaterialEvidenceService service = new MaterialEvidenceService();
        String excel = "### 调查表.xlsx / 基本情况\n| 字段 | 值 |\n| --- | --- |\n| 人口 | 210 |\n\n"
                + "### 调查表.xlsx / 隐患点\n| 编号 | 类型 |\n| --- | --- |\n| 1 | 桥涵 |";
        List<Map<String, Object>> chunks = service.buildChunks("excel", excel);
        assertEquals(2, chunks.size());
        assertTrue(String.valueOf(chunks.get(0).get("anchor")).contains("基本情况"));
        assertTrue(String.valueOf(chunks.get(1).get("anchor")).contains("隐患点"));
    }

    @Test
    void trimToChapterKeepsOnlyOwnChapter() {
        String md = "# 前言\n说明\n# 一、流域概况\n概况正文\n# 二、前期准备\n准备正文";
        String ch1 = MaterialTextSupport.trimToChapter(md, 1);
        assertTrue(ch1.contains("概况正文"));
        assertFalse(ch1.contains("准备正文"));
        String ch2 = MaterialTextSupport.trimToChapter(md, 2);
        assertTrue(ch2.contains("准备正文"));
        assertFalse(ch2.contains("概况正文"));
        assertEquals("正文", MaterialTextSupport.stripCodeFence("```markdown\n正文\n```"));
    }

    @Test
    void citationVerifierChecksSourceAndNumbers() {
        ShReportCitationVerifier verifier = new ShReportCitationVerifier();
        String evidence = "- [number] 受威胁人口：210 人；依据原文：“受威胁人口210人”";
        String packet = "流域面积 12.5 平方公里";
        Set<String> files = Set.of("调查表.xlsx");
        List<ShReportQcIssue> ok = verifier.verify(
                "# 一、流域概况\n流域面积12.5平方公里，受威胁人口210人[来源:调查表.xlsx#Sheet1]。",
                1, evidence, packet, files);
        assertTrue(ok.stream().noneMatch(ShReportQcIssue::isBlock));

        List<ShReportQcIssue> bad = verifier.verify(
                "# 一、流域概况\n据《不存在.docx》[来源:不存在.docx#第1页]，人口210人，面积99平方公里。",
                1, evidence, packet, files);
        assertTrue(bad.stream().anyMatch(ShReportQcIssue::isBlock));
        assertTrue(bad.stream().anyMatch(i -> ShReportCitationVerifier.TYPE_UNVERIFIED.equals(i.getType())));
    }
}