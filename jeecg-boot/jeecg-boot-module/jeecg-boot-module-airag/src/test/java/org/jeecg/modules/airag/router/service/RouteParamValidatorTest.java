package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 路由参数校验：报告大纲等结构化参数（List/Map）转成 JSON 字符串，避免 Java toString 破坏内容。
 */
class RouteParamValidatorTest {

    @Test
    void structuredOutlineArgIsSerializedAsJson() {
        AgentRoute route = new AgentRoute();
        route.setCode("flood_report_agent");
        route.setParamSchema("{\"action\":{\"type\":\"string\",\"required\":true,\"enum\":[\"generate\",\"confirm_outline\"]},"
                + "\"outline\":{\"type\":\"string\",\"required\":false},\"chapterNo\":{\"type\":\"integer\",\"required\":false}}");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.getParamSchemas().put("flood_report_agent", RouteRegistry.parseParamSchema(route.getParamSchema()));
        RouteParamValidator validator = new RouteParamValidator();
        RouteContext ctx = new RouteContext();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("action", "confirm_outline");
        args.put("chapterNo", "3");
        args.put("outline", List.of(Map.of("chapterNo", 1, "chapterName", "一、流域概况", "sections", List.of("1.1 概况"))));
        RouteParamValidator.Result result = validator.validate(route, ctx, args, snapshot);
        assertTrue(result.isValid());
        assertEquals("confirm_outline", result.getArgs().get("action"));
        assertEquals(3, result.getArgs().get("chapterNo"));
        String outline = String.valueOf(result.getArgs().get("outline"));
        assertTrue(outline.startsWith("["));
        assertTrue(outline.contains("流域概况"));
    }

    @Test
    void missingRequiredArgIsReported() {
        AgentRoute route = new AgentRoute();
        route.setCode("flood_report_agent");
        route.setParamSchema("{\"action\":{\"type\":\"string\",\"required\":true,\"enum\":[\"generate\",\"status\"]}}");
        RouteSnapshot snapshot = new RouteSnapshot();
        snapshot.getParamSchemas().put("flood_report_agent", RouteRegistry.parseParamSchema(route.getParamSchema()));
        RouteParamValidator.Result result = new RouteParamValidator().validate(route, new RouteContext(), Map.of(), snapshot);
        assertFalse(result.isValid());
        assertTrue(result.getMissingArgs().contains("action"));
    }
}