# 通用智能体分层意图路由（Agent 分诊器）设计文档

> 版本：V1.0（2026-12-19）
> 适用范围：山水安澜智能系统 · 通用智能体（AI 助手悬浮窗 / AI 助手页）
> 相关代码：后端 `jeecg-boot-module-airag`、`jeecg-system-biz`；前端 `jeecgboot-vue3/src/views/dashboard/ai`、`src/views/super/airag/aiapp/chat`、`src/views/super/airag/shreport`

## 1. 背景与目标

### 1.1 现状

系统默认 AI 助手（悬浮窗、`/dashboard/ai` 页面）已经升级为「通用智能体」：

- AI 应用记录：`airag_app.id = 2099990000000000103`（`metadata.generalAgent = "1"`），提示词可在「AI应用管理」中修改；
- Java 工具（`GeneralAgentTools`）：`open_page`、`generate_flood_report`、`get_flood_report_status`；
- MCP 工具：`airag_mcp.id = 2099990000000000106`「山洪调查数据库」，提供 `shreport_describe_tables`、`shreport_query_data`（模型自行编写只读 SELECT）；
- 子智能体 / 页面能力：山洪报告工作台（`ShReportAssistant`，通过前端交接 `reportHandoff.ts` 触发）、一期调查成果知识库问答（`query_knowledge` / `list_knowledge`）；
- 目前一次用户消息会把**所有已绑定工具**一起交给大模型，由大模型自行决定是否调用工具。存在以下问题：
  - 路由完全依赖单次大模型判断，存在误调用工具、该调用不调用、被提示词带偏的风险；
  - 工具/工作流/子智能体全部暴露，提示词变长、模型选择成本高；
  - 缺少明确的澄清机制，模糊请求容易直接调用错误工具；
  - 规则、路由策略不可配置、不可观测、无法按权限精准过滤。

### 1.2 目标

为通用智能体增加一个**分层意图路由（分诊器）**，按用户输入、上下文和权限，把请求交给最合适的执行目标：工具、MCP 工具、工作流、子智能体或大语言模型：

1. **确定的用规则**：明确的指令、结构化请求、页面回执、显式 SQL/查询等，由**可配置规则**直接路由；
2. **相似的用语义向量比对**：使用 Embedding + cosine 相似度（semantic-router 思路）匹配路由示例；
3. **有固定选项的用 Decision API**：语义层收窄到 2~5 个候选项时，调用 OpenAI 兼容的结构化决策接口单选；
4. **模糊的用大模型思考**：开放、模糊、多意图、需要推理参数的请求，由 LLM 路由层选择路由并抽取参数；
5. **拿不准的问用户**：置信度不足、候选冲突或缺必填参数时，给出可点选的澄清问题；
6. **全部可配置**：规则、路由目录、示例、阈值、提示词均存数据库/配置，可在后台维护，**不写死在 Java 代码里**。

### 1.3 非目标（本期不做）

- 不替换已有的山洪报告工作台内部意图解析（`ShReportAgentService` 自己的意图模型）；
- 不重做 AI 应用/MCP 管理界面；路由配置界面可作为后续阶段；
- 不做复杂多步骤任务规划/自动编排（第一版单路由；多意图先澄清）；
- 不改变现有各工具自身的安全校验（如 MCP 数据查询的只读 SQL 校验必须保留）。

---

## 2. 总体架构

```text
用户输入 + 上下文（会话/页面/流域/历史）+ 用户权限
                │
                ▼
[0] 上下文装配 & 候选路由过滤（按权限/租户/启停）
                │
                ▼
[1] 规则层 RuleRouter
    精确/前缀/正则/事件/快捷指令/显式 SQL/页面回执
    ├─ 命中且参数齐全 ───────────────► 直接返回路由
    ├─ 命中但缺参数 ─────────────────► 澄清/补参
    └─ 未命中
                │
                ▼
[2] 语义层 SemanticRouter
    用户输入向量 vs 路由示例向量（cosine）
    ├─ top1 ≥ 高阈值 且 与 top2 差 ≥ margin ─► 返回路由
    ├─ 中阈值区间（有 2~5 个候选） ────────────► 进入决策层
    └─ 低分/向量服务不可用 ─────────────────► 跳过
                │
                ▼
[3] 决策层 DecisionRouter（固定选项）
    OpenAI 兼容 Decision API（结构化输出/强制 tool_choice）
    ├─ 明确选项且置信度够 ───────────► 返回路由
    └─ OTHER / 低置信 ──────────────► 进入大模型层
                │
                ▼
[4] 大模型路由 LLMRouter
    路由目录+上下文+参数提示 → 结构化 JSON
    ├─ 置信度够且参数齐 ────────────► 返回路由
    └─ 低置信/缺必填参数 ───────────► 进入澄清
                │
                ▼
[5] 澄清 / 兜底
    给出最多 3 个可点选项，会话挂起 pendingRoute
    无路由匹配 ─────────────────────► LLM_CHAT 普通问答
```

设计原则：

- **漏斗式**：高置信低成本在前，高成本大模型在后；任一层的失败/不可用都可降级到下一层，不阻断主链路；
- **路由与执行分离**：路由只产出标准化 `RouteDecision`，执行器负责调用工具/子智能体/流程；
- **先过滤再匹配**：无权限的路由不进入候选，不向模型暴露；
- **可配置、可观测、可回退**：所有策略数据化；路由日志记录每层候选与结果；可通过开关关闭路由回到现有 LLM 工具循环。

---

## 3. 路由目标与输出协议

### 3.1 统一输出 `RouteDecision`

```json
{
  "routeCode": "survey_data_agent",
  "targetType": "SUB_AGENT",
  "targetId": "survey_data_agent",
  "args": { "question": "吕家河有多少隐患点" },
  "confidence": 0.91,
  "layer": "SEMANTIC",
  "reason": "与调查数据查询示例向量最接近",
  "missingArgs": [],
  "clarify": null,
  "traceId": "..."
}
```

`layer` 取值：`RULE`、`SEMANTIC`、`DECISION`、`LLM`、`CLARIFY`、`FALLBACK`。

### 3.2 目标类型

| targetType | 说明 | 执行方式 |
|---|---|---|
| `TOOL` | Java 内置工具（`open_page`、`get_flood_report_status` 等） | 直接调用工具执行器；参数按 schema 校验，缺失则澄清或交 LLM 补参 |
| `MCP_TOOL` | MCP 工具（如显式 SQL 请求 → `shreport_query_data`） | 调用 MCP 工具；仍走工具自身安全校验 |
| `SUB_AGENT` | 子智能体（`survey_data_agent`、`flood_report_agent`、`kb_agent`） | 启动受限工具集子智能体循环或复用现有交接链路 |
| `WORKFLOW` | airag_flow 工作流（如报告章节流程、可扩展的其他流程） | 校验入参后触发；缺参数先澄清 |
| `LLM_CHAT` | 普通对话/咨询/开放式回答 | 走现有 `sendWithAppChat`/`sendWithDefault` 对话链路 |
| `CLARIFY` | 需要用户澄清 | 返回澄清事件和选项，不调用大模型 |

### 3.3 初始路由目录建议

| routeCode | targetType | 说明 | 初始示例（可后台维护） |
|---|---|---|---|
| `open_page` | TOOL | 打开系统页面 | 打开一张图 / 进入图像识别 / 去用户管理页面 |
| `flood_report_agent` | SUB_AGENT | 山洪报告工作台（生成、修改、查看进度、导出） | 帮我生成大崖沟流域的报告 / 修改第三章表格再细化 / 报告生成好了吗 |
| `survey_data_agent` | SUB_AGENT | 调查统计/数据查询子智能体（绑定 MCP 数据工具） | 吕家河有多少隐患点 / 按县区统计防治对象 / 哪个乡镇隐患点最多 |
| `kb_agent` | SUB_AGENT 或 TOOL | 一期调查成果知识库问答 | 大崖沟一期成果报告摘要写了什么 / 知识库有哪些文档 |
| `report_status` | TOOL | 查询最近一次报告进度 | 我上次的报告生成好了吗 / 报告到哪一步了 |
| `explicit_sql` | MCP_TOOL | 显式 SQL / 查询语句（规则层直接识别，参数 `sql` 走后端只读校验） | `/sql SELECT ...`、`执行SQL: select ...` |
| `llm_chat` | LLM_CHAT | 普通对话、概念咨询、做法问答 | 什么是山洪危险区 / 流域概况应该怎么写 |

> 注：当前 `GeneralAgentTools` 已有 `generate_flood_report`、`get_flood_report_status`、`open_page`，可作为 `flood_report_agent`/`report_status`/`open_page` 的执行载体；`survey_data_agent` 绑定 MCP `2099990000000000106` 的 `shreport_describe_tables` + `shreport_query_data`。路由目录与工具目录映射关系存配置。

---

## 4. 各层详细设计

### 4.1 第 0 层：上下文装配与权限过滤

**输入上下文（`RouteContext`）**：

```java
public class RouteContext {
    private String conversationId;
    private String userId;
    private String userMessage;
    private String pagePath;              // 当前前端页面路由，如 /super/airag/shreport/ShReportAssistant
    private Map<String, Object> pageContext; // 业务上下文：boundWatershed(lybm/lymc)、页面选中对象等
    private List<String> recentTurns;     // 最近会话摘要（或用户/助手最近 N 条）
    private Object pendingRoute;          // 待澄清路由
    private Set<String> permissions;      // 菜单/权限码
    private String sessionType;
}
```

- 前端在 `ChatSendParams` 增加 `pagePath`、`pageContext`（可选字段，兼容旧客户端）；
- 服务端补充当前用户、租户、权限、会话上下文（`SpringContextUtils` + `ISysPermissionService`，与 `JeecgBizToolsProvider` 相同的解析方式）；
- 候选路由过滤：
  - 路由配置 `requiredPermission` 与用户权限不匹配 → 不进候选；
  - 停用路由不参与；
  - 若规则层明确命中无权限路由 → 直接回复无权限原因，不降级猜其他路由；
  - 不把无权限路由的描述/例子交给决策模型/LLM。

### 4.2 第 1 层：规则层（RuleRouter）

**定位**：确定性最高的请求直接路由，零模型成本，响应快。

**规则配置**（数据库表，非 Java 常量）：

| 字段 | 说明 |
|---|---|
| `route_code` | 命中的路由 |
| `match_type` | `exact`（精确）、`prefix`（前缀）、`regex`（正则）、`event`（快捷指令/页面事件/按钮回执） |
| `pattern` | 匹配表达式/事件名/固定回执格式 |
| `context_condition` | 可选 JSON 条件（页面、渠道、会话类型等） |
| `priority` | 命中多条时的优先级（越小越优先或数值越大越优先，统一约定） |
| `arg_extract` | 可选参数抽取定义（命名分组/JSONPath），将匹配结果映射到 `args` |
| `enabled` | 是否启用 |

**初始规则建议**（均由配置初始化，后续可在管理端调整）：

1. 快捷指令/按钮携带 `routeCode` → 直接路由（前端可不经过自然语言）；
2. 页面回执：`确认使用流域：名称|编码` → `flood_report_agent` 绑定流域回执；
3. 显式 SQL：`/sql ...`、`前缀 sql:`、`执行SQL:` → `MCP_TOOL shreport_query_data`，`arg_extract.sql` 取剩余文本；仍经过 `ShReportDataMcpService.validateReadOnlySql`，不合法直接把错误提示给用户；
4. 显式报告命令快速通道：如 `生成整份报告`、`修改第N章：...`（来自报告工作台事件或明确命令）→ `flood_report_agent`（或保持由报告工作台自己处理，路由层只做转发）；
5. 页面上下文事件：在报告工作台点击特定操作触发的结构化消息。

**匹配流程**：

```text
按 priority 逐条匹配（且上下文条件满足、路由有权限、路由启用）
  ├─ 命中且必填参数齐全 → 返回 RouteDecision(layer=RULE, confidence=1.0)
  └─ 命中但缺必填参数 → 返回 CLARIFY 或转 LLM 补参
未命中 → 进入语义层
```

**注意**：规则层不做宽泛自然语言关键词猜测（避免之前“关键词硬编码误判”的问题）；自然语言统计、打开页面等由语义层/LLM 层完成。所有规则数据可在管理端启停和调整。

### 4.3 第 2 层：语义层（SemanticRouter）

**定位**：处理同一意图的多种自然语言表达。

**实现要点**：

1. 路由向量来源：`ai_agent_route.examples`（每个路由 3~10 条典型问法）以及 `name` + `description`；使用现有 `EMBED` 类型模型（`airag_model` / `EmbeddingHandler`）向量化；
2. 缓存：
   - 每条示例的 `example_hash` + `model_id` 做缓存键，存 `ai_agent_route_embedding`；示例或模型变化才重新向量化；
   - 内存中缓存路由示例向量，配置更新/定时刷新失效；
   - 路由数量预计 < 100、示例 < 1000，本地 cosine 计算足够，无需额外向量数据库；
3. 查询向量：对 `userMessage`（可拼接 `pagePath`/`boundWatershed` 等轻量上下文）做 embedding；
4. 相似度：对每个路由计算 top-k 示例相似度均值/最大值；建议取 `max(top2 均值)` 或 `top1`，按配置；
5. 判定阈值（可全局 + 路由级覆盖）：
   - **高置信直接路由**：`top1 ≥ 0.82` 且 `top1 - top2 ≥ 0.06` → `RouteDecision(layer=SEMANTIC)`；
   - **候选集**：`0.62 ≤ top1 < 0.82` 或 `margin < 0.06` → 取 top 2~5 路由作为候选交给决策层；
   - **低置信**：`< 0.62` → 跳过语义层（或带空候选进入 LLM 层）；
6. 降级：embedding 超时/模型不可用/无缓存 → 记录日志跳过，不影响后续层；
7. 上下文加权（可选）：当前页面在报告工作台时报告类路由加权；已绑定流域时数据查询路由加权。

**伪代码**：

```java
SemanticResult r = semanticRouter.match(query, candidates, ctx);
if (r != null && r.top1Score >= highThreshold && r.margin >= marginThreshold) {
    return decision(r.top1Route, r.top1Score, "SEMANTIC", ...);
}
if (r != null && r.top1Score >= midThreshold) {
    candidates = r.topRoutes(2, 5);
    // 继续决策层
}
// 否则进入 LLM 路由层
```

### 4.4 第 3 层：决策层（DecisionRouter，固定选项）

**定位**：语义层已经把问题收窄到有限选项（2~5 个），此时用 OpenAI 兼容的结构化决策接口做单选，比让主模型自由生成更稳、更省 token。

**请求构造**：

- `DecisionClient` 封装 OpenAI 兼容 `/chat/completions`（使用 `airag_model` 中可配置的模型，建议选便宜快速的小模型；可配置超时 3~5s）；
- system prompt：明确“只能从 options 中选择或返回 OTHER，输出 JSON”；
- 输入选项：`[{code, name, whenToUse, requiredArgs}]`；上下文摘要（用户消息、页面、最近轮次、绑定流域）；
- 输出 schema：
  ```json
  { "choice": "survey_data_agent", "confidence": 0.87, "reason": "..." }
  ```
  通过 `response_format`（json_schema）或强制 `tool_choice` 实现；temperature=0；返回后校验 `choice` 属于候选 code 或 `OTHER`；
- 若 `choice == OTHER` 或 `confidence < decisionThreshold`（如 0.6）或调用失败 → 进入 LLM 路由层。

**提示词配置**：存 `airag_app` 记录（如 `智能体路由-决策`，与现有意图解析/问答提示词同一管理方式），下次消息即生效（或路由配置表内 prompt 字段）。

### 4.5 第 4 层：大模型路由层（LLMRouter）

**定位**：处理模糊、开放式、多意图、需要理解上下文/参数推理的问题；也是兜底路由器。

**输入**：

- 用户消息 + 会话最近 N 轮摘要 + 上下文（页面、绑定流域、权限可见的路由目录）；
- 路由目录（按权限过滤后的精简版）：`routeCode`、`targetType`、`name`、`description`、`whenToUse`、`paramSchema`（必填参数说明）；
- 明确要求只输出 JSON，不允许编造不存在的 `routeCode`。

**输出**：

```json
{
  "routeCode": "flood_report_agent",
  "args": { "watershed": "大崖沟", "chapterNo": 3, "requirement": "表格再细化" },
  "confidence": 0.86,
  "reason": "...",
  "clarify": null
}
```

判定：

- `confidence ≥ llmThreshold`（如 0.7）且 `routeCode` 有效、必填参数齐全 → 返回 `RouteDecision(layer=LLM)`；
- `confidence < 阈值`，或没有匹配路由但有澄清价值 → `CLARIFY`；
- 明确不需要任何工具（闲聊、概念、写作建议）→ `LLM_CHAT`；
- `routeCode` 不在目录中 / JSON 非法 → 重试一次；仍失败 → `CLARIFY` 或 `LLM_CHAT` 兜底。

**提示词配置**：存 `airag_app` 记录（如 `智能体路由-LLM`），可界面修改；模型可配置（默认使用通用智能体模型，或 `airag_model` 指定轻量模型）。

### 4.6 第 5 层：澄清与兜底（Clarify）

**触发条件**：

- 决策层 `OTHER`/低置信；
- LLM 层低置信或候选冲突；
- 路由必填参数缺失（如生成报告没给流域，且上下文无法补全）；
- 请求路由无权限。

**行为**：

1. 生成一条简短问题 + 最多 3 个选项（文本 + 可点击按钮）；
2. 在会话（Redis + 会话上下文）保存 `pendingRoute`：包含原始消息、候选路由/选项、已有参数、过期时间（如 5 分钟）；
3. 用户点击选项/回复编号/补充参数后，优先消费 `pendingRoute` 直接继续对应路由，不重新走完整漏斗；
4. 若用户回复偏离或超时，则丢弃 `pendingRoute` 重新路由；
5. 实在不合适（普通闲聊/无法路由）→ 走 `LLM_CHAT` 正常回答，避免反复追问。

SSE 事件建议：

- 新增 `clarify` 事件，data 为 `{question, options:[{code,label,routeCode,args}]}`；
- 前端在对话气泡中渲染可点击选项，点击后发送 `确认路由：code` 或直接带 `routeCode` 回执（页面协议，由规则层/上下文识别）。

---

## 5. 权限、数据安全与上下文

### 5.1 权限

- 路由配置带 `requiredPermission`（支持 `url` 菜单权限或权限码），复用：
  - `ISysPermissionService.hasPermission(username, url)` / `queryByUser(userId)`（注意 `queryByUser` 入参是**用户 id**，不是用户名）；
  - `JeecgBizToolsProvider.getDefaultTools` 的权限码判断逻辑；
  - `GeneralAgentTools` 的菜单授权（`URL_REPORT_ASSISTANT`、`URL_ONE_MAP`）。
- 无权限路由从候选中剔除；如规则明确命中无权限路由，返回无权限说明；
- 决策层/LLM 层只看到过滤后的路由目录，避免泄露系统能力信息。

### 5.2 安全

- 路由层不绕过工具自身安全校验：数据查询仍走 `ShReportDataMcpService.validateReadOnlySql`（单条 SELECT/WITH、表白名单、禁写操作/系统表、LIMIT 200、15s 超时）；
- 路由输出参数需按 `paramSchema` 校验（类型、枚举、必填）；不合法则澄清/重试；
- 规则表达式由管理员维护，保存时校验正则合法性，避免灾难性回溯（可限制长度/复杂度）；
- 日志中对敏感信息脱敏（如长 token、手机号等如涉及）；
- prompt/规则变更通过普通后台接口，不开放给未授权用户。

### 5.3 上下文

- 系统上下文（服务端自动补全）：用户、租户、权限、会话历史摘要、当前会话绑定流域、上一轮 `routeCode`（用于指代消解，如“那大崖沟呢”）；
- 前端上下文（可选传入）：当前页面路由、页面上下文（如报告工作台的当前流域、选中的章节/对象）；
- 上下文长度控制：只传最近 N 轮摘要 + 必要字段，避免占用大量 token；摘要可复用现有会话消息。

---

## 6. 配置数据模型（建议表结构）

Flyway 迁移放在 `jeecg-boot/jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/`，当前已到 `V3.9.6_5`，下一步从 `V3.9.6_6` 开始（需先确认当时最新版本）。

### 6.1 `ai_agent_route`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | 主键 |
| `code` | varchar(64) UNIQUE | 路由编码（如 `survey_data_agent`） |
| `name` | varchar(100) | 显示名称 |
| `target_type` | varchar(20) | `TOOL`/`MCP_TOOL`/`SUB_AGENT`/`WORKFLOW`/`LLM_CHAT` |
| `target_id` | varchar(100) | 工具名/MCP工具名/子智能体编码/流程id |
| `description` | varchar(500) | 路由说明（给模型/管理员看） |
| `when_to_use` | varchar(1000) | 使用时机说明（决策层/LLM 层使用） |
| `examples` | text | JSON 数组：示例问法 |
| `param_schema` | text | JSON：参数定义（type/required/description/enum） |
| `required_permission` | varchar(200) | 权限码或菜单 url，可空 |
| `thresholds` | text | JSON：路由级阈值（语义高分/中分/决策/LLM 阈值、margin） |
| `decision_prompt` / `llm_prompt` | text | 可选，按路由覆盖提示词（一般不填，用全局配置） |
| `status` | varchar(20) | `enable`/`disable` |
| `sort_no` | int | 顺序 |
| `create_by/create_time/update_by/update_time` | datetime/varchar | 审计字段 |

### 6.2 `ai_agent_route_rule`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | |
| `route_code` | varchar(64) | 关联路由 |
| `match_type` | varchar(20) | `exact`/`prefix`/`regex`/`event` |
| `pattern` | varchar(1000) | 匹配表达式 |
| `arg_extract` | text | JSON：参数抽取（可选） |
| `context_condition` | text | JSON：上下文条件（可选） |
| `priority` | int | 优先级 |
| `status` | varchar(20) | `enable`/`disable` |

### 6.3 `ai_agent_route_embedding`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | |
| `route_code` | varchar(64) | 路由 |
| `example_hash` | varchar(64) | 示例文本 hash（或 `__desc__`） |
| `example_text` | text | 示例原文 |
| `model_id` | varchar(64) | embedding 模型id |
| `embedding` | longtext/mediumblob | 向量（JSON 数组或二进制 float，按实现选定） |
| `update_time` | datetime | |

索引：`(route_code, example_hash, model_id)` 唯一。

### 6.4 `ai_agent_route_log`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | |
| `trace_id` | varchar(64) | 链路id |
| `conversation_id` | varchar(64) | |
| `user_id` | varchar(64) | |
| `message` | text | 用户原话（可截断/脱敏） |
| `context` | text | 上下文快照（JSON） |
| `layer` | varchar(20) | 最终命中层 |
| `candidates` | text | 各层候选与得分（JSON） |
| `decision` | text | 最终 RouteDecision（JSON） |
| `latency_ms` | int | 路由耗时 |
| `token_usage` | text | 各模型调用 token（JSON） |
| `final_result` | varchar(50) | 成功/失败/澄清/降级 |
| `feedback` | varchar(20) | 用户反馈（可选） |
| `create_time` | datetime | |

### 6.5 提示词配置

沿用现有做法，在 `airag_app` 增加两条可编辑提示词记录（固定 id 沿用 20999900000000001xx 系列，例如 107/108）：

- `智能体路由-决策`：决策层固定选项选择提示词；
- `智能体路由-LLM`：LLM 路由层提示词；

服务端按配置 id 读取（application-dev.yml 配置，例如 `airag.router.decision-prompt-id` / `llm-prompt-id`），界面修改保存后下一次路由生效。**禁止写死在 Java 常量中**。

---

## 7. 与现有系统的集成点

### 7.1 后端

- **新增包** `org.jeecg.modules.airag.router`（建议放 airag 模块；若需要 `ISysPermissionService` 等系统服务则通过接口适配/放 system-biz 的控制器桥接，具体由实现者结合模块依赖决定，原则：路由引擎不直接依赖 web/系统实现细节）：
  - `AgentRouterService`：编排 5 层漏斗，对外 `RouteDecision route(RouteContext ctx)`；
  - `RouteRegistry`：加载/缓存路由目录、规则、示例；
  - `RuleRouteLayer`、`SemanticRouteLayer`、`DecisionRouteLayer`、`LlmRouteLayer`；
  - `ClarifyService`：pendingRoute 存取（Redis 或会话上下文）；
  - `RouteLogService`：写 `ai_agent_route_log`；
  - `EmbeddingClient`：调用现有 embedding 能力（`EmbeddingHandler` 或 `AIChatHandler`/模型服务）。
- **接入点**：`AiragChatServiceImpl.send()`/`doChat()`/`sendWithAppChat()`：
  - 仅当当前解析到的 `AiragApp` 元数据 `metadata.agentRouter = "1"`（或专门配置开关）时启用路由；先只给通用智能体 `2099990000000000103` 开启；
  - 路由结果：
    - `TOOL`/`MCP_TOOL`：直接执行对应工具（或构造最小 `AIChatParams.tools` 执行），然后把工具结果交给对话模型生成最终回复；避免工具全部暴露；
    - `SUB_AGENT`：调用子智能体（`survey_data_agent` 仅绑定 `shreport_describe_tables`/`shreport_query_data` MCP；`flood_report_agent` 走现有 `generate_flood_report`/`get_flood_report_status` 及前端交接；`kb_agent` 走知识库问答）；
    - `WORKFLOW`：触发流程；
    - `LLM_CHAT`：走现有 `sendWithAppChat`/`sendWithDefault` 对话（是否保留全量工具作为兜底由配置决定，建议可配置 `fallbackAllTools`，默认 false；LLM 路由/未命中时可按需打开）；
    - `CLARIFY`：发送 `clarify` SSE 事件并保存 `pendingRoute`，本轮结束；
  - 路由关闭/失败/异常：降级为现有 LLM 对话 + 工具循环，保证功能不受影响；
  - 新配置项放 `application-dev.yml`（例如 `airag.router.enabled`、`airag.router.decision-prompt-id`、`airag.router.llm-prompt-id`、`airag.router.embedding-model-id` 等）。
- **工具执行复用**：复用 `JeecgBizToolsProvider`、`GeneralAgentTools`、`AIChatHandler`（含 MCP `pluginIds`/`mcpToolProviders`）与 `ShReportDataMcpService`；不重复实现工具执行逻辑。
- **权限**：复用现有菜单/权限查询；路由候选过滤和工具自身权限校验保持双保险。
- **SSE 事件**：新增 `clarify`（以及可选的 `route` 调试事件，仅管理员/调试模式展示）；兼容现有 `text/delta/thinking/...` 协议；事件历史重放/断线重连机制（`LiveChat`）需覆盖 `clarify`。

### 7.2 前端

- `ChatSendParams` 增加可选 `pagePath`、`pageContext`（由 `AiChat.vue` / `chat.vue` 从当前路由与业务上下文提供；旧版本不传时后端兜底）；
- `chat.vue` 处理 `clarify` SSE 事件：显示澄清文本 + 选项按钮（复用现有交互样式），点击后把选项作为用户消息/回执发送；
- 保持现有 `agent-action`、工具卡片、历史会话、悬浮窗行为不变；
- 如加后台路由管理页，可作为后续任务，不在本期必做；但至少提供 `ai_agent_route` 的维护方式（SQL 初始化 + 后续管理界面）。

---

## 8. 路由执行与降级策略总结

| 情况 | 处理 |
|---|---|
| 规则命中、参数齐 | 直接路由，confidence=1.0，layer=RULE |
| 语义高分唯一 | 直接路由，layer=SEMANTIC |
| 语义中分/多候选 | 决策层固定选项单选；低置信进 LLM |
| 语义低分/无 embedding | 跳过语义层，进入 LLM 路由层 |
| 决策 API 返回 OTHER/超时/异常 | 进入 LLM 路由层 |
| LLM 路由低置信/缺必填参数 | 澄清（给选项）；必要时补问参数 |
| 无路由匹配/闲聊 | `LLM_CHAT` 正常回答 |
| 路由无权限 | 说明无权限，不猜其他路由 |
| 路由层整体异常/关闭 | 回退现有通用智能体 LLM+工具循环 |
| 用户澄清后 | 消费 pendingRoute 续走原路由 |

---

## 9. 评估、日志与上线顺序

### 9.1 评估指标

- 路由准确率 / 误路由率（按路由分桶，测试集每条路由 20~50 条真实问法 + 反例）；
- 澄清率、澄清后完成率；
- 命中层分布（规则/语义/决策/LLM/澄清）；
- 平均/P95 延迟、各层 token 消耗；
- 工具误执行率（重点：生成报告等真实动作，阈值要保守，宁可澄清不误触发）。

### 9.2 上线顺序

1. **阶段 1（骨架）**：建表 + `AgentRouterService` + 路由目录/规则初始化 + 权限过滤 + 规则层 + 澄清事件 + 日志 + 接入通用智能体；保持现有 LLM 工具循环兜底；先影子/可开关。
2. **阶段 2（语义）**：接入 embedding 示例向量 + 阈值 + 缓存；先影子模式记录候选和准确率，确认阈值后开启直接命中。
3. **阶段 3（决策）**：语义中分候选接 OpenAI 兼容 Decision API；调提示词与置信阈值。
4. **阶段 4（LLM 路由 + 子智能体收窄）**：模糊/复杂问题接 LLM 路由；`survey_data_agent` 仅暴露 MCP 数据工具；完善澄清选项与 pendingRoute。
5. **阶段 5（调优）**：补示例/规则、分析日志、优化阈值；后续再做路由管理 UI 与多意图编排。

---

## 10. 验收标准（第一版完成后）

1. 通用智能体（`appId=2099990000000000103`）启用路由后，以下请求能正确分诊并保留现有能力：
   - “打开一张图” → `open_page`，跳转并收起悬浮窗；
   - “`/sql SELECT ...`” → `shreport_query_data`（只读校验，非法 SQL 有错误提示）；
   - “吕家河有多少隐患点” → `survey_data_agent`（MCP describe + query，返回查询结果）；
   - “帮我生成大崖沟流域的报告” → `flood_report_agent`（跳报告工作台、交接链路正常）；
   - “报告生成好了吗” → 报告进度工具；
   - “什么是山洪危险区” → 普通回答；
   - “帮我查一下吕家河”（无更多上下文）→ 澄清选项（查询数据/生成报告/查知识库），点选后续走正确路由。
2. 路由规则、示例、阈值、提示词均配置化，修改后无需重启/改代码生效（或按缓存 TTL 生效），Java 中无写死的关键词路由/提示词。
3. 无权限路由不进入候选、不向模型暴露；所有工具调用仍受原权限与安全校验约束。
4. 路由关闭/异常时自动回退现有通用智能体功能，不影响报告助手、MCP 数据查询、历史会话。
5. 新增单测覆盖各层判定/降级/权限过滤/澄清协议；Maven 编译和测试通过；路由日志可查。

---

## 11. 实施注意事项

- **不要硬编码**：规则、示例、阈值、提示词、目标映射全部来自数据库/配置；Java 只实现算法引擎与协议解析。
- **Flyway**：新增迁移前确认 `flyway_schema_history` 最新版本（当前为 `3.9.6.5`），按顺序递增，脚本保持幂等。
- **环境**：本地后端可能由命令行后台进程或 IDEA 运行；改动 Java 后需要重新编译/重启后端；如需临时验证可另起端口实例，验证完成清理测试会话/临时数据。
- **不要动** `.codebuddy/`；不要在用户正在使用的浏览器标签页里发测试消息/触发生成；测试用独立标签页并在结束后清理创建的测试会话。
- **既有功能回归**：报告助手规则/模型意图解析（`ShReportAgentService`）、MCP 数据查询（`ShReportDataMcpController`）、通用智能体工具、历史会话必须全部保持正常。
- **提交**：每个阶段完成并验证后提交到当前 `develop` 分支（不 push），提交信息说清变更；说明重启方式与未覆盖的边界。