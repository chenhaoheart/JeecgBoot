package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 资料独立模式（无一张图流域/无数据包）纯逻辑用例：
 * 状态初始化、模式判定、覆盖度摘要不依赖流域。
 */
class MaterialReportAgentNoWatershedTest {

    @Test
    void materialStateNeedsNoWatershedAndMarksMaterialOnly() {
        Map<String, Object> init = MaterialReportAgentState.initialForTask(
                "R1", "BM1", "RPT001", "北川河020小流域", "material",
                null, null, "生成报告", null, "m1", "off", List.of(1, 2, 3, 4, 5, 6),
                true, 2, false);
        MaterialReportAgentState state = new MaterialReportAgentState(init);
        assertEquals("RPT001", state.reportId());
        assertEquals("北川河020小流域", state.reportName());
        assertEquals("BM1", state.batchNo());
        assertEquals("", state.lybm());
        assertTrue(state.materialOnly());
        assertFalse(state.hybridMode());
        assertEquals("analyze", state.routeAfterPrepare());

        Map<String, Object> hybrid = MaterialReportAgentState.initialForTask(
                "R2", "BM2", "RPT002", "北川河020小流域", "hybrid",
                "WFD001", "北川河020小流域", "生成报告", null, "m1", "off", List.of(1, 2, 3, 4, 5, 6),
                true, 2, false);
        MaterialReportAgentState hs = new MaterialReportAgentState(hybrid);
        assertEquals("WFD001", hs.lybm());
        assertFalse(hs.materialOnly());
        assertTrue(hs.hybridMode());
    }

    @Test
    void materialCoverageSkipsDataPacketConflictAndMarksIndependentMode() {
        MaterialEvidenceService evidence = mock(MaterialEvidenceService.class);
        when(evidence.allMaterialsStatusFor(eq("RPT001"), any(), any())).thenReturn(List.of());
        when(evidence.allEvidenceRowsFor(eq("RPT001"), any(), any())).thenReturn(List.of());

        MaterialCoverageService coverage = new MaterialCoverageService();
        ReflectionTestUtils.setField(coverage, "evidenceService", evidence);

        JSONObject out = coverage.buildCoverageFor("RPT001", null, "北川河020小流域", "BM1", "material");
        assertEquals("material", out.getString("reportMode"));
        assertTrue(out.getString("summary").startsWith("【资料独立模式】"));
        assertEquals(0, out.getJSONArray("conflicts").size());
        JSONArray chapters = out.getJSONArray("chapters");
        assertEquals(7, chapters.size());
    }

    @Test
    void singleChapterRewriteSkipsCrossChapterConsistency() {
        Map<String, Object> init = MaterialReportAgentState.initialForTask(
                "R3", "BM1", "RPT001", "北川河020小流域", "material",
                null, null, "修改第三章", null, "m1", "off", List.of(3),
                false, 2, false);
        MaterialReportAgentState state = new MaterialReportAgentState(init);
        assertTrue(state.singleChapterRewrite());
        assertEquals("consistency", state.routeAfterVerify());
    }
}