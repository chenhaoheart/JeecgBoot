package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.model.RouteDecision;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 报告路由执行器纯逻辑用例：路由接管判定与动作归一化。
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
}