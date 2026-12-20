package org.jeecg.modules.airag.shreport.materialagent;

import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资料报告 Agent 独立图/状态纯逻辑用例。
 */
class MaterialReportAgentFlowTest {

    private MaterialReportAgentState state(String requirement, String outline, List<Integer> targets,
                                           boolean full, boolean planOnly) {
        return new MaterialReportAgentState(MaterialReportAgentState.initial("R1", "B1", "W1", "甲流域",
                requirement, outline, "m1", "off", targets, full, 2, planOnly));
    }

    @Test
    void topologyIsReachableAndIndependent() {
        assertTrue(MaterialReportAgentTopology.reachable().containsAll(List.of(
                "start", "prepare", "analyze", "coverage", "plan", "draft", "verify",
                "write_ch7", "consistency", "repair", "persist", "end")));
        Map<String, Map<String, String>> routes = MaterialReportAgentTopology.conditionalRoutes();
        assertTrue(routes.get("prepare").containsKey("end"));
        assertTrue(routes.get("prepare").containsKey("analyze"));
        assertTrue(routes.get("plan").containsKey("draft"));
        assertTrue(routes.get("verify").containsKey("repair"));
        assertTrue(routes.get("verify").containsKey("write_ch7"));
        assertTrue(routes.get("consistency").containsKey("persist"));
        Map<String, Object> schema = MaterialReportAgentTopology.schema();
        assertEquals("material", schema.get("flowType"));
        assertFalse(((List<?>) schema.get("nodes")).isEmpty());
    }

    @Test
    void prepareAndPlanRoutes() {
        MaterialReportAgentState ready = state(null, null, List.of(1, 2, 3, 4, 5, 6), true, false);
        assertEquals("analyze", ready.routeAfterPrepare());
        assertEquals("draft", ready.routeAfterPlan());

        MaterialReportAgentState blocked = new MaterialReportAgentState(
                new java.util.HashMap<>(ready.data()) {{
                    put(MaterialReportAgentState.BLOCKED, true);
                }});
        assertEquals("end", blocked.routeAfterPrepare());

        MaterialReportAgentState planOnly = state(null, null, List.of(1, 2, 3, 4, 5, 6), true, true);
        assertEquals("end", planOnly.routeAfterPlan());
    }

    @Test
    void verifyAndConsistencyRoutes() {
        MaterialReportAgentState s = state("要求", null, List.of(1, 2, 3, 4, 5, 6), true, false);
        // 无问题：先写第 7 章
        assertEquals("write_ch7", s.routeAfterVerify());
        // 有阻断且未达上限：回写
        MaterialReportAgentState withBlock = new MaterialReportAgentState(
                new java.util.LinkedHashMap<>(s.data()) {{
                    put(MaterialReportAgentState.QC_ISSUES, Map.of("1",
                            List.of(ShReportQcIssue.block("SHORT", "过短"))));
                }});
        assertEquals("repair", withBlock.routeAfterVerify());
        // 已达上限：继续流程
        MaterialReportAgentState maxRetry = new MaterialReportAgentState(
                new java.util.LinkedHashMap<>(withBlock.data()) {{
                    put(MaterialReportAgentState.RETRY_COUNT, 2);
                }});
        assertEquals("write_ch7", maxRetry.routeAfterVerify());
        // 已写第 7 章且无阻断：进入跨章校验
        MaterialReportAgentState ch7 = new MaterialReportAgentState(
                new java.util.LinkedHashMap<>(s.data()) {{
                    put(MaterialReportAgentState.CH7_WRITTEN, true);
                }});
        assertEquals("consistency", ch7.routeAfterVerify());
        // 跨章矛盾：回写
        MaterialReportAgentState conflict = new MaterialReportAgentState(
                new java.util.LinkedHashMap<>(ch7.data()) {{
                    put(MaterialReportAgentState.CONSISTENCY_ISSUES,
                            List.of(ShReportQcIssue.hint(ShReportQcIssue.TYPE_CONSISTENCY, "面积矛盾").withChapters(List.of(1, 3))));
                }});
        assertEquals("repair", conflict.routeAfterConsistency());
        // 跨章无问题：落库
        assertEquals("persist", ch7.routeAfterConsistency());
    }
}