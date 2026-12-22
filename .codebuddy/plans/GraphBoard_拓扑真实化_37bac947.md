---
name: GraphBoard 拓扑真实化
overview: 把山洪报告编排可视化 GraphBoard 的图拓扑收敛为「后端唯一真源」：由 ShReportGraphRunner 中真正用于 compile() 的拓扑定义生成 schema()，前端不再硬编码 fallbackSchema 与 NODE_LABEL/STEP_TEXT，并加一致性测试防止「图改了、页面图没变」。
todos:
  - id: sweep-refs
    content: 用 [subagent:code-explorer] 扫清 schema()、compile()、NODE_LABEL、STEP_TEXT、fallbackSchema 的全部引用点
    status: completed
  - id: add-topology
    content: 新增 graph/ShReportGraphTopology.java，定义节点、边、展示信息与 realId/schema 输出
    status: completed
    dependencies:
      - sweep-refs
  - id: refactor-compile
    content: 改造 ShReportGraphRunner.compile()，改为从拓扑遍历构建 StateGraph，保持图结构不变
    status: completed
    dependencies:
      - add-topology
  - id: migrate-schema
    content: 删除 TraceStore.schema()，迁移到拓扑并更新 Controller 与 DemoService 两个调用点
    status: completed
    dependencies:
      - add-topology
  - id: clean-frontend
    content: GraphBoard.vue 删除 fallbackSchema 与 NODE_LABEL/STEP_TEXT，改为纯读后端 schema 渲染
    status: completed
    dependencies:
      - migrate-schema
  - id: add-topology-test
    content: 新增 ShReportGraphTopologyTest，覆盖节点集合、条件边目标、路由覆盖、可达性
    status: completed
    dependencies:
      - refactor-compile
  - id: verify-build
    content: 执行 mvn 测试命令，确认原有 36 个用例与新增用例全部通过
    status: completed
    dependencies:
      - add-topology-test
      - migrate-schema
      - clean-frontend
---

## 用户需求

用户在页面预览中选中了山洪报告编排看板（`GraphBoard.vue`）的 SVG 流程图，追问「是这个实现了 LangGraph 吗」，意图是确认页面这张图是后端 LangGraph 的真实映射，还是画死的示意图。

## 核查结论（已基于真实代码确认）

后端**确实**使用 langgraph4j，但页面这张图是「**真图的运行状态 + 手写的图骨架**」：

- **真**：`ShReportGraphRunner.compile()` 用 langgraph4j 原生 `StateGraph` + `addNode` / `addEdge` / `addConditionalEdges` / `compile()` 构建，`invoke()` 用 `compiled.stream()` 执行；`ShReportGraphNodes.emitGraph()` 在每个节点 enter/leave 上报真实 State 快照（retryCount、targetChapters、hasBlocking、路由结果），`ShReportGraphTraceStore` 落内存轨迹，前端 900ms 轮询 + SSE 双通道消费。Demo 也复用 `ShReportGraphRunner.compile()` 同一张图，只换假写作节点。
- **假**：`ShReportGraphTraceStore.schema()` 的节点、坐标、边、文案全是硬编码常量，与 `StateGraph` 无任何读取关系；前端 `GraphBoard.vue` 的 `fallbackSchema()` 又抄了第二份，`NODE_LABEL` / `STEP_TEXT` 是第三份且优先级高于后端 label/desc（导致后端文案实际不生效）。

## 本次目标

让编排看板的拓扑与真实 `StateGraph` **强一致**：拓扑单一真源，改图必改图，并加测试守住不变量。视觉呈现保持现状，不做改版。

## 核心范围

- 后端建立拓扑单一真源，`compile()` 与 `schema()` 同时由它派生
- 前端删除两份硬编码，纯由后端 schema 渲染
- 新增一致性测试（路由目标必须是真实节点、节点必须可达）
- 不改图的行为语义（节点逻辑、路由条件、回写策略、maxRetry 均不动）

## 技术栈

沿用现状：Java 17 + Spring Boot 3 + langgraph4j-core 1.8.20（仅 core，LLM 走现有 `AIChatHandler`）+ Vue3 / TypeScript + ant-design-vue。不引入新依赖。

## 实现方案

### 关键决策：声明式单一真源，而非反射内省

有两条路可选：

| 方案 | 做法 | 判断 |
| --- | --- | --- |
| 反射内省 | 从 `StateGraph` / `CompiledGraph` 反射出节点与边 | **不采用**：属 langgraph4j 内部 API，跨小版本易失效；且无法携带 label/desc/x/y 等展示信息，展示层仍需另维护一份 |
| 声明式单一真源 | 定义一份 `ShReportGraphTopology`（节点 + 边 + 展示信息），`compile()` 与 `schema()` 都从它派生 | **采用**：从构造上杜绝漂移；顺带把今天「compile 管结构、schema 重复结构 + 展示」的两份代码合并成一份，总代码量反而下降 |


### 改造后的数据流

```mermaid
flowchart LR
    T[ShReportGraphTopology 单一真源] --> C[ShReportGraphRunner.compile 构建 StateGraph]
    T --> S[schema 生成 nodes/edges]
    S --> API[GET /sh/report/graph/schema]
    C --> RUN[compiled.stream 执行]
    RUN --> E[emitGraph 上报 enter/leave 快照]
    E --> TR[ShReportGraphTraceStore]
    TR --> API2[GET /sh/report/graph/trace]
    API --> UI[GraphBoard 纯渲染后端 schema]
    API2 --> UI
```

### 实施要点

1. **新增 `graph/ShReportGraphTopology.java`**

- `record GraphNode(String id, String label, String desc, int x, int y, boolean synthetic)`，`synthetic` 标记 start/end（它们不是真实 `StateGraph` 节点，只在展示层存在）
- `record GraphEdge(String from, String to, String label, boolean conditional)`
- 条件边的 `to` 同时就是路由返回值（`ROUTE_REWRITE="rewrite"` 等与节点 id 同名），可据此反查 `Map<route, target>`，无需额外配置
- 提供 `realId(id)`：`start` → `StateGraph.START`、`end` → `StateGraph.END`，其余原样返回（与现有 `ShReportGraphTraceStore.normalizeNode()` 逻辑对齐）

2. **改造 `ShReportGraphRunner.compile()`**：节点动作集中到一个 `Map<String, AsyncNodeActionWithConfig<ShReportGraphState>>`，路由函数集中到一个 `Map<String, edge action>`；按拓扑遍历 `addNode` / `addEdge` / `addConditionalEdges`。**产出的图结构必须与改造前完全一致**——现有路由单测与端到端图测试（`graph_rewritesThenPasses` 等）不改一行即可继续通过，这是本次改造的安全网。

3. **迁移 `schema()`**：`ShReportGraphTraceStore.schema()` 删除，改由 `ShReportGraphTopology.schema()` 提供；同步更新两个调用点 `ShReportGraphController` L35 与 `ShReportGraphDemoService` L50。`TraceStore` 只保留运行态（`start` / `accept` / `finish` / `get` / `normalizeNode`），职责更干净。

4. **前端 `GraphBoard.vue` 去硬编码**：

- 删除 `fallbackSchema()`：`getGraphSchema()` 失败时不再静默画一张可能过时的图，改为显示加载失败态
- 删除 `NODE_LABEL` / `STEP_TEXT`，`nodeLabel()` / `nodeExplain()` 改为读后端 schema 的 `label` / `desc`；文案在后端拓扑统一维护
- `fallbackSchema` 原先还承担「坐标兜底」，删除后坐标完全来自后端，`edgePoints()` / `nodeStatus()` 逻辑不变

5. **新增 `ShReportGraphTopologyTest`（不依赖 Spring，沿用三参构造风格）**：

- schema 中的真实节点集合 == `ShReportGraphRunner.NODE_*` 常量集合
- 每条条件边的 `to` 都是真实节点（防路由指向不存在节点导致 langgraph4j 运行时报错）
- `routeAfterQc` / `routeAfterConsistency` 可能返回的所有路由值，在对应 `from` 的条件边中都有覆盖
- 从 `start` 做 BFS，所有真实节点都可达（防孤立节点）
- `normalizeNode` 对拓扑内所有 id 幂等

### 风险与边界

- `compile()` 是 static，被生产（`ShReportGraphRunner` 构造器）与 Demo（`ShReportGraphDemoService.execute`）共用，改造必须同时保证两条路径；Demo 的 SSE 事件名（`schema` / `node` / `trace` / `done`）与前端解析逻辑保持不变
- 只动拓扑与展示层，**不碰**节点业务逻辑、路由条件、`maxRetry`、取消语义
- 前端删除 `NODE_LABEL` / `STEP_TEXT` 属文案搬家，需保证后端 desc 覆盖完整（现有后端 desc 比前端 `STEP_TEXT` 略简，迁移时补齐）

### 验证方式

已确认可用的构建命令（必须带 `-am`，因为 `jeecg-system-local-api` 未 install；必须带 `-DskipTests=false`，父 pom 默认跳过测试）：

```
cd d:/github/JeecgBoot/jeecg-boot
mvn -B -pl jeecg-boot-module/jeecg-boot-module-airag -am test "-Dtest=ShReport*Test" "-Dsurefire.failIfNoSpecifiedTests=false" "-DskipTests=false"
```

冒烟口径：原有 36 个 shreport 测试全绿 + 新增拓扑测试全绿；页面「看完整流程 / 看质检打回 / 看只改一章」三个 Demo 仍能正常点亮对应节点。

## Agent Extensions

### SubAgent

- **code-explorer**
- Purpose: 全量扫清 `ShReportGraphTraceStore.schema()`、`NODE_LABEL`、`STEP_TEXT`、`fallbackSchema` 的所有引用点，以及 `ShReportGraphRunner.compile()` 的全部调用方，避免迁移时漏改
- Expected outcome: 输出完整的引用清单（文件 + 行号），确保后端迁移与前端删除后无悬空引用