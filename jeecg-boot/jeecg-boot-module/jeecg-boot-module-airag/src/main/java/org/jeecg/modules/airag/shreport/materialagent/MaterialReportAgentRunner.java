package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.CompileConfig;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphStateException;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.AsyncEdgeAction;
import org.bsc.langgraph4j.action.AsyncNodeActionWithConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.bsc.langgraph4j.action.AsyncEdgeAction.edge_async;
import static org.bsc.langgraph4j.action.AsyncNodeActionWithConfig.node_async;

/**
 * 资料报告 Agent 图运行器：独立编译 LangGraph4j StateGraph，不依赖 LiteFlow / ai_flow。
 */
@Slf4j
@Component
public class MaterialReportAgentRunner {

    private final MaterialReportAgentNodes nodes;
    private final int maxRetry;
    private final CompiledGraph<MaterialReportAgentState> compiled;

    @Autowired(required = false)
    private MaterialReportTraceStore traceStore;

    public MaterialReportAgentRunner(MaterialReportAgentNodes nodes,
                                     @Value("${shreport.material-agent.max-retry:2}") int maxRetry) {
        this.nodes = nodes;
        this.maxRetry = maxRetry <= 0 ? 2 : maxRetry;
        try {
            this.compiled = compile(nodes);
        } catch (GraphStateException e) {
            throw new IllegalStateException("编译资料报告 Agent 图失败", e);
        }
    }

    static CompiledGraph<MaterialReportAgentState> compile(MaterialReportAgentNodes nodes) throws GraphStateException {
        Map<String, AsyncNodeActionWithConfig<MaterialReportAgentState>> actions = Map.of(
                MaterialReportAgentTopology.NODE_PREPARE, node_async(nodes::prepare),
                MaterialReportAgentTopology.NODE_ANALYZE, node_async(nodes::analyze),
                MaterialReportAgentTopology.NODE_COVERAGE, node_async(nodes::coverage),
                MaterialReportAgentTopology.NODE_PLAN, node_async(nodes::plan),
                MaterialReportAgentTopology.NODE_DRAFT, node_async(nodes::draft),
                MaterialReportAgentTopology.NODE_VERIFY, node_async(nodes::verify),
                MaterialReportAgentTopology.NODE_WRITE_CH7, node_async(nodes::writeCh7),
                MaterialReportAgentTopology.NODE_CONSISTENCY, node_async(nodes::consistency),
                MaterialReportAgentTopology.NODE_REPAIR, node_async(nodes::repair),
                MaterialReportAgentTopology.NODE_PERSIST, node_async(nodes::persist));

        Map<String, AsyncEdgeAction<MaterialReportAgentState>> routes = Map.of(
                MaterialReportAgentTopology.NODE_PREPARE, edge_async(MaterialReportAgentState::routeAfterPrepare),
                MaterialReportAgentTopology.NODE_PLAN, edge_async(MaterialReportAgentState::routeAfterPlan),
                MaterialReportAgentTopology.NODE_VERIFY, edge_async(MaterialReportAgentState::routeAfterVerify),
                MaterialReportAgentTopology.NODE_CONSISTENCY, edge_async(MaterialReportAgentState::routeAfterConsistency));

        var graph = new StateGraph<>(MaterialReportAgentState::new);
        for (MaterialReportAgentTopology.GraphNode n : MaterialReportAgentTopology.realNodes()) {
            var action = actions.get(n.id());
            if (action == null) {
                throw new IllegalStateException("资料报告 Agent 拓扑节点缺少实现：node=" + n.id());
            }
            graph = graph.addNode(n.id(), action);
        }
        for (MaterialReportAgentTopology.GraphEdge e : MaterialReportAgentTopology.plainEdges()) {
            graph = graph.addEdge(MaterialReportAgentTopology.realId(e.from()),
                    MaterialReportAgentTopology.realId(e.to()));
        }
        for (Map.Entry<String, Map<String, String>> en : MaterialReportAgentTopology.conditionalRoutes().entrySet()) {
            var route = routes.get(en.getKey());
            if (route == null) {
                throw new IllegalStateException("资料报告 Agent 条件边缺少路由函数：node=" + en.getKey());
            }
            graph = graph.addConditionalEdges(MaterialReportAgentTopology.realId(en.getKey()), route, en.getValue());
        }
        return graph.compile(CompileConfig.builder().recursionLimit(40).build());
    }

    public boolean run(String runId, String batchNo, String lybm, String lymc, String requirement,
                       String outline, String modelId, String thoughtLevel, boolean planOnly,
                       MaterialReportAgentListener listener) {
        List<Integer> targets = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            targets.add(i);
        }
        return runForTask(runId, batchNo, null, lymc, null, lybm, lymc, requirement, outline,
                modelId, thoughtLevel, targets, true, planOnly, listener);
    }

    /**
     * 资料独立任务运行入口：reportId/reportName/reportMode 贯穿；支持指定章节集合（单章重写）。
     */
    public boolean runForTask(String runId, String batchNo, String reportId, String reportName, String reportMode,
                              String linkedLybm, String linkedLymc, String requirement, String outline,
                              String modelId, String thoughtLevel, List<Integer> targets, boolean fullReport,
                              boolean planOnly, MaterialReportAgentListener listener) {
        List<Integer> useTargets = targets == null || targets.isEmpty()
                ? new ArrayList<>(List.of(1, 2, 3, 4, 5, 6)) : new ArrayList<>(targets);
        Map<String, Object> init = MaterialReportAgentState.initialForTask(runId, batchNo, reportId, reportName,
                reportMode, linkedLybm, linkedLymc, requirement, outline, modelId, thoughtLevel, useTargets,
                fullReport, maxRetry, planOnly);
        RunnableConfig config = RunnableConfig.builder()
                .threadId((batchNo == null ? "" : batchNo) + "-material-"
                        + (reportId == null ? "" : reportId + "-") + (runId == null ? "" : runId))
                .addMetadata(MaterialReportAgentNodes.META_LISTENER,
                        listener == null ? new MaterialReportAgentListener() {
                        } : listener)
                .build();
        if (traceStore != null) {
            traceStore.start(batchNo, "material", true);
        }
        try {
            MaterialReportAgentState last = invoke(init, config);
            boolean ok = last != null && (last.success() || (planOnly && !last.blocked() && !last.cancelled()));
            if (traceStore != null) {
                traceStore.finish(batchNo, ok, last != null && last.cancelled());
            }
            publishTraceEnd(batchNo, listener, ok, last != null && last.cancelled());
            return ok;
        } catch (Exception e) {
            log.error("资料报告 Agent 执行失败 batch={} run={}", batchNo, runId, e);
            if (traceStore != null) {
                traceStore.finish(batchNo, false, false);
            }
            publishTraceEnd(batchNo, listener, false, false);
            if (listener != null) {
                listener.text("生成失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                listener.refresh(batchNo);
            }
            return false;
        }
    }

    private MaterialReportAgentState invoke(Map<String, Object> init, RunnableConfig config) {
        MaterialReportAgentState last = null;
        for (var item : compiled.stream(init, config)) {
            last = item.state();
            log.debug("资料报告 Agent 节点={} batch={}", item.node(), last == null ? "" : last.batchNo());
        }
        return last;
    }

    private void publishTraceEnd(String batchNo, MaterialReportAgentListener listener, boolean success,
                                 boolean cancelled) {
        if (listener == null || traceStore == null || batchNo == null || batchNo.isBlank()) {
            return;
        }
        Map<String, Object> snap = new LinkedHashMap<>(traceStore.get(batchNo));
        snap.put("success", success);
        snap.put("cancelled", cancelled);
        listener.graph("end", "leave", snap);
    }
}