package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.materialagent.MaterialReportAgentService;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;
import org.jeecg.modules.airag.shreport.service.ShReportGenerateService;
import org.jeecg.modules.airag.shreport.service.ShReportMaterialService;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 报告路由执行器纯逻辑用例：路由接管判定、动作归一化、无流域资料独立生成。
 */
class ShReportRouteExecutorTest {

    private final ShReportRouteExecutor executor = new ShReportRouteExecutor();

    @Test
    void supportsOnlyReportRoutes() {
        RouteDecision flood = new RouteDecision();
        flood.setRouteCode(ShReportRouteExecutor.ROUTE_FLOOD_REPORT);
        assertTrue(executor.supports(flood));

        RouteDecision material = new RouteDecision();
        material.setRouteCode(ShReportRouteExecutor.ROUTE_REPORT_MATERIAL);
        assertTrue(executor.supports(material));

        RouteDecision other = new RouteDecision();
        other.setRouteCode("survey_data_agent");
        assertFalse(executor.supports(other));

        RouteDecision clarify = new RouteDecision();
        clarify.setRouteCode(ShReportRouteExecutor.ROUTE_FLOOD_REPORT);
        clarify.setClarify(new org.jeecg.modules.airag.router.model.RouteClarify("确认", null));
        assertFalse(executor.supports(clarify));

        RouteDecision fallback = new RouteDecision();
        fallback.setRouteCode(ShReportRouteExecutor.ROUTE_FLOOD_REPORT);
        fallback.setFallback(true);
        assertFalse(executor.supports(fallback));
        assertFalse(executor.supports(null));
    }

    @Test
    void normalizesReportActionAliases() {
        assertEquals("generate", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "GENERATE_ALL"));
        assertEquals("generate", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "generate"));
        assertEquals("modify", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "GENERATE_CHAPTER"));
        assertEquals("outline", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "PREPARE_OUTLINE"));
        assertEquals("confirm_outline", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "confirm_outline"));
        assertEquals("status", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "QUERY_STATUS"));
        assertEquals("export", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "EXPORT"));
        assertEquals("bind_watershed", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "bind"));
        assertEquals("list", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_REPORT_MATERIAL, null));
        assertEquals("reparse", ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_REPORT_MATERIAL, "REPARSE"));
        assertEquals("generate_from_materials",
                ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "generate_from_materials"));
        assertEquals("generate_from_materials",
                ShReportRouteExecutor.normalizeAction(ShReportRouteExecutor.ROUTE_FLOOD_REPORT, "material_generate"));
    }

    @Test
    void generateFromMaterialsWithoutWatershedUsesReportTask() throws Exception {
        ShReportRouteExecutor executor = new ShReportRouteExecutor();
        MaterialReportAgentService agentService = mock(MaterialReportAgentService.class);
        ReportTaskService taskService = mock(ReportTaskService.class);
        ShReportGenerateService generateService = mock(ShReportGenerateService.class);
        ShReportMaterialService materialService = mock(ShReportMaterialService.class);
        ShReportSessionStore sessionStore = mock(ShReportSessionStore.class);

        ReportTask task = new ReportTask();
        task.setReportId("RPT001");
        task.setReportName("北川河020小流域");
        task.setMode(ReportTask.MODE_MATERIAL);
        task.setConversationId("conv1");
        task.setActiveBatchNo("BM100");

        when(agentService.isEnabled()).thenReturn(true);
        when(agentService.readyMaterialCountByReport("RPT001")).thenReturn(2);
        when(agentService.unreadyMaterialCountByReport("RPT001")).thenReturn(0);
        when(agentService.start(eq("conv1"), isNull(), any(JSONObject.class), any(), isNull(), eq(false), any(), any()))
                .thenReturn("run-1");
        when(taskService.ensureForConversation(eq("conv1"), any(), isNull())).thenReturn(task);
        when(taskService.resolveBatchNo(eq("RPT001"), isNull())).thenReturn("BM100");

        ReflectionTestUtils.setField(executor, "materialReportAgentService", agentService);
        ReflectionTestUtils.setField(executor, "reportTaskService", taskService);
        ReflectionTestUtils.setField(executor, "generateService", generateService);
        ReflectionTestUtils.setField(executor, "materialService", materialService);
        ReflectionTestUtils.setField(executor, "reportSessionStore", sessionStore);

        List<String> texts = new ArrayList<>();
        ReportEventSink sink = new ReportEventSink() {
            @Override
            public void text(String text) {
                texts.add(text);
            }
        };

        JSONObject ctx = new JSONObject();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("action", "generate_from_materials");

        ReflectionTestUtils.invokeMethod(executor, "executeGenerateFromMaterials",
                sink, "u1", "conv1", ctx, args);

        assertEquals("RPT001", ctx.getString("reportId"));
        assertEquals("北川河020小流域", ctx.getString("reportName"));
        assertEquals("material", ctx.getString("reportMode"));
        assertEquals("BM100", ctx.getString("batchNo"));
        assertEquals("", ctx.getString("lybm") == null ? "" : ctx.getString("lybm"));
        assertTrue(texts.stream().anyMatch(t -> t.contains("开始根据上传资料生成《北川河020小流域》的报告")),
                "应直接进入资料报告生成而不是要求绑定流域，实际=" + texts);
        assertTrue(texts.stream().noneMatch(t -> t.contains("绑定流域")));
    }
}