package org.jeecg.modules.airag.shreport.materialagent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 报告元信息识别：从上传文件名 / Excel Sheet / Word 正文推断报告名、流域、区县、年度。
 */
class ReportMetaInferenceServiceTest {

    @Test
    void infersReportNameCountyYearFromExcelFileName() {
        ReportMetaInferenceService.InferredMeta meta = ReportMetaInferenceService.inferFromMaterials(
                List.of("报告中相关表格-青海2025-大通（北川河020小流域）0916.xlsx",
                        "西宁四县历史山洪灾害.docx"),
                List.of());
        assertEquals("北川河020小流域", meta.reportName);
        assertEquals("北川河020小流域", meta.watershedName);
        assertEquals("大通", meta.countyName);
        assertEquals(2025, meta.surveyYear);
        assertTrue(meta.confidence >= 0.8);
        assertFalse(meta.evidence.isEmpty());
    }

    @Test
    void infersFromDocumentTextAndTableList() {
        String text = "### 报告.xlsx / 表4.1-1 跨沟道路桥涵调查成果表\n"
                + "大通县2024年山洪灾害调查，表4.1-1 跨沟道路、桥涵和塘（堰）坝调查成果表\n"
                + "小流域：黑泉沟小流域";
        ReportMetaInferenceService.InferredMeta meta = ReportMetaInferenceService.inferFromMaterials(
                List.of("表格.xlsx"), List.of(text));
        assertEquals("黑泉沟小流域", meta.watershedName);
        assertEquals("黑泉沟小流域", meta.reportName);
        assertEquals("大通县", meta.countyName);
        assertEquals(2024, meta.surveyYear);
        assertTrue(meta.tables.stream().anyMatch(t -> t.contains("4.1-1")));
    }

    @Test
    void unknownMaterialFallsBackToEmptyReportName() {
        ReportMetaInferenceService.InferredMeta meta = ReportMetaInferenceService.inferFromMaterials(
                List.of("未命名.xlsx"), List.of());
        assertEquals("", meta.reportName);
        assertEquals("", meta.watershedName);
        assertTrue(meta.confidence < 0.5);
    }
}