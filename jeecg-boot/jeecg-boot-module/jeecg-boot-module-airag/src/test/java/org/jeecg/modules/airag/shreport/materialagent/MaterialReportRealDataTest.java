package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.jeecg.modules.airag.shreport.material.MaterialChapterTagger;
import org.jeecg.modules.airag.shreport.material.MaterialDocExtractor;
import org.jeecg.modules.airag.shreport.material.MaterialExcelExtractor;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用真实报告资料（D:\一期数据\报告用表）跑通资料报告 Agent 的确定性链路：
 * 解析 → 自动打标 → 分块 → 规则证据抽取 → 覆盖度摘要/增强提纲 → 引用核验 → 图拓扑。
 * 可通过 -Dshreport.test.data.dir=... 覆盖数据目录；目录不存在时跳过，不影响常规构建。
 */
class MaterialReportRealDataTest {

    private static final String EXCEL_NAME = "报告中相关表格-青海2025-大通（北川河020小流域）0916.xlsx";
    private static final String DOCX_NAME = "西宁四县历史山洪灾害.docx";

    private static File dataDir;
    private static String excelText;
    private static String docxText;

    @BeforeAll
    static void loadData() throws Exception {
        String dir = System.getProperty("shreport.test.data.dir", "D:/一期数据/报告用表");
        dataDir = new File(dir);
        Assumptions.assumeTrue(dataDir.isDirectory(), "数据目录不存在，跳过真实数据用例：" + dir);

        File excel = new File(dataDir, EXCEL_NAME);
        File docx = new File(new File(dataDir, "报告参考资料-历史山洪"), DOCX_NAME);
        Assumptions.assumeTrue(excel.isFile(), "Excel 资料不存在：" + excel);
        Assumptions.assumeTrue(docx.isFile(), "Word 资料不存在：" + docx);

        excelText = MaterialExcelExtractor.extract(new FileInputStream(excel), EXCEL_NAME, 200, 400000);
        docxText = MaterialDocExtractor.extract(docx, 400000);
        assertFalse(excelText.isBlank(), "Excel 解析结果为空");
        assertFalse(docxText.isBlank(), "Word 解析结果为空");
    }

    @Test
    void excelParsesIntoSheetSections() {
        assertTrue(excelText.contains("### "), "Excel 应按 Sheet 生成 ### 锚点分段");
        assertTrue(excelText.contains("|"), "Excel 应输出 Markdown 表格");
        assertTrue(excelText.length() > 500, "Excel 抽取内容过短");
        System.out.println("[真实数据] Excel 抽取字符数=" + excelText.length()
                + "，Sheet 分段数=" + excelText.split("### ", -1).length);
    }

    @Test
    void docxParsesIntoUsableText() {
        assertTrue(MaterialDocExtractor.hasUsableText(docxText), "Word 正文应可用");
        assertFalse(MaterialDocExtractor.likelyScan(docxText, new File(dataDir, "报告参考资料-历史山洪/" + DOCX_NAME).length()),
                "Word 不应被误判为扫描件");
        System.out.println("[真实数据] Word 抽取字符数=" + docxText.length());
    }

    @Test
    void taggerRoutesRealFilesToChapters() {
        MaterialChapterTagger.Tag excelTag = MaterialChapterTagger.tag(EXCEL_NAME, excelText, "excel");
        MaterialChapterTagger.Tag docTag = MaterialChapterTagger.tag(DOCX_NAME, docxText, "document");
        assertNotNull(excelTag.chapterNos);
        assertFalse(excelTag.chapterNos.isBlank());
        assertEquals("基础数据", excelTag.category);
        assertEquals("历史山洪调查", docTag.category);
        assertTrue(MaterialChapterTagger.parseChapters(docTag.chapterNos).contains(5),
                "历史山洪资料应命中第 5 章，实际=" + docTag.chapterNos);
        System.out.println("[真实数据] Excel 打标=" + excelTag.chapterNos + "/" + excelTag.category
                + "，Word 打标=" + docTag.chapterNos + "/" + docTag.category);
    }

    @Test
    void chunksEvidenceCoverageOutlineAndCitationChain() {
        MaterialEvidenceService service = new MaterialEvidenceService();

        List<Map<String, Object>> excelChunks = service.buildChunks("excel", excelText);
        List<Map<String, Object>> docChunks = service.buildChunks("document", docxText);
        assertFalse(excelChunks.isEmpty(), "Excel 分块为空");
        assertFalse(docChunks.isEmpty(), "Word 分块为空");

        String excelTag = MaterialChapterTagger.tag(EXCEL_NAME, excelText, "excel").chapterNos;
        String docTag = MaterialChapterTagger.tag(DOCX_NAME, docxText, "document").chapterNos;
        List<Map<String, Object>> allFacts = new ArrayList<>();
        for (Map<String, Object> c : excelChunks) {
            allFacts.addAll(MaterialEvidenceService.extractByRules(String.valueOf(c.get("content")),
                    excelTag, String.valueOf(c.get("anchor"))));
        }
        for (Map<String, Object> c : docChunks) {
            allFacts.addAll(MaterialEvidenceService.extractByRules(String.valueOf(c.get("content")),
                    docTag, String.valueOf(c.get("anchor"))));
        }
        assertFalse(allFacts.isEmpty(), "规则证据抽取为空");
        assertTrue(allFacts.stream().anyMatch(f -> "number".equals(f.get("factType"))), "应抽出数值证据");
        assertTrue(allFacts.stream().anyMatch(f -> f.get("sourceAnchor") != null
                && !String.valueOf(f.get("sourceAnchor")).isBlank()), "证据应带来源定位");

        // 由真实证据构造覆盖度快照（覆盖度服务本身依赖 DB 行，这里验证其纯逻辑部分）
        JSONObject coverage = new JSONObject(true);
        JSONObject materials = new JSONObject(true);
        materials.put("total", 2);
        materials.put("ready", 2);
        materials.put("parsing", 0);
        materials.put("failed", 0);
        coverage.put("materials", materials);
        JSONArray chapters = new JSONArray();
        Set<Integer> covered = new LinkedHashSet<>();
        for (Map<String, Object> f : allFacts) {
            String nos = String.valueOf(f.get("chapterNos") == null ? "" : f.get("chapterNos"));
            for (String n : nos.split(",")) {
                try {
                    int ch = Integer.parseInt(n.trim());
                    if (ch >= 1 && ch <= 7) {
                        covered.add(ch);
                    }
                } catch (NumberFormatException ignore) {
                }
            }
        }
        for (int ch = 1; ch <= 7; ch++) {
            final int chapterNo = ch;
            long count = allFacts.stream().filter(f -> MaterialEvidenceService.coversChapter(
                    String.valueOf(f.get("chapterNos") == null ? "" : f.get("chapterNos")), chapterNo)).count();
            JSONObject c = new JSONObject(true);
            c.put("chapterNo", chapterNo);
            c.put("chapterName", new String[]{"一、流域概况", "二、前期准备", "三、外业调查成果", "四、影响分析",
                    "五、历史山洪灾害情况", "六、防治区分析", "七、成果与建议"}[ch - 1]);
            c.put("evidenceCount", count);
            c.put("files", count > 0 ? List.of(EXCEL_NAME, DOCX_NAME) : List.of());
            chapters.add(c);
        }
        coverage.put("chapters", chapters);
        coverage.put("conflicts", new JSONArray());
        coverage.put("gaps", new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7).stream().filter(n -> !covered.contains(n)).toList()));

        MaterialCoverageService coverageService = new MaterialCoverageService();
        String summary = coverageService.summaryText(coverage);
        assertTrue(summary.contains("资料分析完成"), "应生成覆盖度摘要");
        JSONArray outline = coverageService.buildMaterialOutline("大通县", "根据资料生成报告", coverage);
        assertFalse(outline.isEmpty(), "应生成资料增强提纲");
        assertEquals(7, outline.size());

        // 引用核验：用真实文件名与真实证据构造写作片段
        StringBuilder evidenceBlock = new StringBuilder();
        for (Map<String, Object> f : allFacts) {
            evidenceBlock.append("- [").append(f.get("factType")).append("] ")
                    .append(f.get("factKey")).append("：").append(f.get("factValue")).append('\n');
        }
        Set<String> knownFiles = Set.of(EXCEL_NAME, DOCX_NAME);
        ShReportCitationVerifier verifier = new ShReportCitationVerifier();

        String valid = "# 五、历史山洪灾害情况\n依据历史资料[来源:" + DOCX_NAME + "#第1页]，山洪灾害造成损失。";
        List<ShReportQcIssue> ok = verifier.verify(valid, 5, evidenceBlock.toString(), "", knownFiles);
        assertTrue(ok.stream().noneMatch(ShReportQcIssue::isBlock), "引用真实来源不应被阻断");

        String bad = "# 五、历史山洪灾害情况\n据记载[来源:不存在资料.docx#第1页]，山洪灾害损失2100万元。";
        List<ShReportQcIssue> badIssues = verifier.verify(bad, 5, evidenceBlock.toString(), "", knownFiles);
        assertTrue(badIssues.stream().anyMatch(ShReportQcIssue::isBlock), "[来源:...] 引用不存在来源应被阻断");

        System.out.println("[真实数据] 分块=" + excelChunks.size() + "+" + docChunks.size()
                + "，证据=" + allFacts.size() + "，覆盖章节=" + covered
                + "，摘要=" + summary);
    }

    @Test
    void topologyIsIndependentAndComplete() {
        Map<String, Object> schema = MaterialReportAgentTopology.schema();
        assertEquals("material", schema.get("flowType"));
        assertTrue(MaterialReportAgentTopology.reachable().containsAll(List.of("prepare", "analyze", "coverage",
                "plan", "draft", "verify", "write_ch7", "consistency", "repair", "persist")));
    }
}
