package org.jeecg.modules.airag.shreport.materialagent;

import org.bsc.langgraph4j.StateGraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资料报告 Agent 图拓扑（单一真源）：Runner 用它编译真实 StateGraph，schema() 产出前端 GraphBoard 拓扑。
 * 与现有 ShReportGraphTopology 完全独立。
 */
public final class MaterialReportAgentTopology {

    public record GraphNode(String id, String label, String desc, int x, int y, boolean synthetic) {
    }

    public record GraphEdge(String from, String to, String label, boolean conditional) {
    }

    public static final String START = "start";
    public static final String END = "end";

    public static final String NODE_PREPARE = "prepare";
    public static final String NODE_ANALYZE = "analyze";
    public static final String NODE_COVERAGE = "coverage";
    public static final String NODE_PLAN = "plan";
    public static final String NODE_DRAFT = "draft";
    public static final String NODE_VERIFY = "verify";
    public static final String NODE_WRITE_CH7 = "write_ch7";
    public static final String NODE_CONSISTENCY = "consistency";
    public static final String NODE_REPAIR = "repair";
    public static final String NODE_PERSIST = "persist";

    private static final List<GraphNode> NODES = List.of(
            new GraphNode(START, "开始", "启动资料报告 Agent", 28, 32, true),
            new GraphNode(NODE_PREPARE, "准备资料", "校验流域/批次与已解析资料", 300, 32, false),
            new GraphNode(NODE_ANALYZE, "分析资料", "分块抽取结构化证据（按版本缓存）", 572, 32, false),
            new GraphNode(NODE_COVERAGE, "覆盖度评估", "7章覆盖度、缺口与资料/数据包冲突分析", 844, 32, false),
            new GraphNode(NODE_PLAN, "规划提纲", "基于资料证据增强标准提纲与写作计划", 844, 188, false),
            new GraphNode(NODE_DRAFT, "证据写作", "按章依据资料证据直接调用模型写作", 572, 188, false),
            new GraphNode(NODE_VERIFY, "引用核验", "检查引用来源、数字与年份依据", 844, 344, false),
            new GraphNode(NODE_WRITE_CH7, "写第7章", "汇总前六章生成成果与建议", 844, 500, false),
            new GraphNode(NODE_CONSISTENCY, "跨章校验", "核对各章关键数字是否一致", 572, 500, false),
            new GraphNode(NODE_REPAIR, "定向修订", "按问题清单重写不合格章节", 572, 344, false),
            new GraphNode(NODE_PERSIST, "保存汇报", "章节落库待审核并推送刷新", 300, 344, false),
            new GraphNode(END, "结束", "本轮资料报告生成结束", 300, 500, true));

    private static final List<GraphEdge> EDGES = List.of(
            new GraphEdge(START, NODE_PREPARE, null, false),
            new GraphEdge(NODE_PREPARE, NODE_ANALYZE, "资料就绪", true),
            new GraphEdge(NODE_PREPARE, END, "无可用资料", true),
            new GraphEdge(NODE_ANALYZE, NODE_COVERAGE, null, false),
            new GraphEdge(NODE_COVERAGE, NODE_PLAN, null, false),
            new GraphEdge(NODE_PLAN, NODE_DRAFT, "开始写作", true),
            new GraphEdge(NODE_PLAN, END, "仅生成计划", true),
            new GraphEdge(NODE_DRAFT, NODE_VERIFY, null, false),
            new GraphEdge(NODE_VERIFY, NODE_REPAIR, "引用/质检未过", true),
            new GraphEdge(NODE_VERIFY, NODE_WRITE_CH7, "前六章完成", true),
            new GraphEdge(NODE_VERIFY, NODE_CONSISTENCY, "无需写第7章", true),
            new GraphEdge(NODE_WRITE_CH7, NODE_CONSISTENCY, null, false),
            new GraphEdge(NODE_CONSISTENCY, NODE_REPAIR, "数字矛盾", true),
            new GraphEdge(NODE_CONSISTENCY, NODE_PERSIST, "通过 / 上限", true),
            new GraphEdge(NODE_REPAIR, NODE_DRAFT, "只重跑问题章节", false),
            new GraphEdge(NODE_PERSIST, END, null, false));

    private MaterialReportAgentTopology() {
    }

    public static List<GraphNode> nodes() {
        return NODES;
    }

    public static List<GraphNode> realNodes() {
        List<GraphNode> out = new ArrayList<>();
        for (GraphNode n : NODES) {
            if (!n.synthetic()) {
                out.add(n);
            }
        }
        return out;
    }

    public static List<GraphEdge> edges() {
        return EDGES;
    }

    public static List<GraphEdge> plainEdges() {
        List<GraphEdge> out = new ArrayList<>();
        for (GraphEdge e : EDGES) {
            if (!e.conditional()) {
                out.add(e);
            }
        }
        return out;
    }

    public static Map<String, Map<String, String>> conditionalRoutes() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (GraphEdge e : EDGES) {
            if (!e.conditional()) {
                continue;
            }
            out.computeIfAbsent(e.from(), k -> new LinkedHashMap<>())
                    .put(e.to(), realId(e.to()));
        }
        return out;
    }

    public static String realId(String id) {
        if (START.equals(id)) {
            return StateGraph.START;
        }
        if (END.equals(id)) {
            return StateGraph.END;
        }
        return id;
    }

    public static Map<String, Object> schema() {
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (GraphNode n : NODES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.id());
            m.put("label", n.label());
            m.put("desc", n.desc());
            m.put("x", n.x());
            m.put("y", n.y());
            nodes.add(m);
        }
        List<Map<String, Object>> edges = new ArrayList<>();
        for (GraphEdge e : EDGES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", e.from());
            m.put("to", e.to());
            if (e.label() != null) {
                m.put("label", e.label());
            }
            m.put("kind", e.conditional() ? "conditional" : "always");
            edges.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flowType", "material");
        out.put("nodes", nodes);
        out.put("edges", edges);
        return out;
    }

    public static java.util.Set<String> reachable() {
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        seen.add(START);
        queue.add(START);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (GraphEdge e : EDGES) {
                if (e.from().equals(cur) && seen.add(e.to())) {
                    queue.add(e.to());
                }
            }
        }
        return Collections.unmodifiableSet(seen);
    }
}