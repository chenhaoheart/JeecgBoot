# 通用智能体路由管理 UI（路由运营台）设计文档

> 版本：V1.0（2026-12-22）
> 状态：已按本方案实现（2026-12-22）
> 适用范围：山水安澜智能系统 · AI 应用平台 → 智能体路由
> 关联文档：[agent-intent-router-design.md](agent-intent-router-design.md)、[agent-guide-navigation-implementation.md](agent-guide-navigation-implementation.md)、[general-agent-shreport-unified-chat-plan.md](general-agent-shreport-unified-chat-plan.md)、[material-report-task-plan.md](material-report-task-plan.md)

## 0. 需求确认结论

| 决策项 | 结论 |
|---|---|
| 功能范围 | **完整运营台**：能力台账（工具 / MCP / 子智能体 / 动作脚本 / 工作流 / 页面能力）+ 路由目录、规则、全局配置、导航项维护 + 试路由（沙盒模拟） |
| 路由日志分析 | **本期不纳入**（`ai_agent_route_log` 继续落库，日志列表/统计/误路由反馈等留到后续迭代） |
| 入口与权限 | **独立菜单**「智能体路由」，挂在 AI 应用平台下，仅被分配该菜单/按钮权限的管理员可见；不新增业务侧入口 |
| 文档产出 | 独立设计文档（本文），与现有路由设计文档互相引用 |

---

## 1. 背景与目标

### 1.1 现状

通用智能体分层意图路由第一版已经实现：

- 配置表：`ai_agent_route`（路由目录，当前 8 条：`open_page`、`flood_report_agent`、`report_material`、`survey_data_agent`、`kb_agent`、`report_status`、`explicit_sql`、`llm_chat`）、`ai_agent_route_rule`（规则，当前 8 条）、`ai_agent_route_embedding`（示例向量缓存）、`ai_agent_route_config`（全局阈值/开关/文案，约 30 个键）、`ai_agent_guide_item`（新建对话导航，6 组种子数据）、`ai_agent_route_log`（路由日志）；
- 引擎：`org.jeecg.modules.airag.router` 下的 `AgentRouterService`、`RouteRegistry`、`RuleRouteLayer`、`SemanticRouteLayer`、`DecisionRouteLayer`、`LlmRouteLayer`、`ClarifyService`、`RouteToolExecutor`、`ShReportRouteExecutor` 等；
- 提示词：`airag_app` 固定记录 `103`（通用智能体）、`107`（智能体路由-决策）、`108`（智能体路由-LLM）、`109`（深度思考）；运行参数在 `application-dev.yml` 的 `airag.router.*`；
- 通用智能体处于路由开启状态（`airag_app.id=2099990000000000103` 的 `metadata.agentRouter="1"`）。

存在的问题：

1. **配置无管理入口**：路由、规则、示例、阈值、导航项只能改数据库或追加 Flyway 脚本，容易写错 JSON/正则，也没有保存前校验；
2. **能力不可见**：管理员无法一眼看清系统里到底有哪些工具、MCP 工具、子智能体、动作处理器、工作流，以及它们分别被哪些路由使用、哪些能力还没接入路由；
3. **配置关系难核对**：`tool_scope`、`actionToolMap`、`param_schema`、规则、向导项、权限码之间是隐式关联，靠人工对照 SQL 很难发现击穿配置；
4. **效果无法即时验证**：调整示例/阈值/规则后只能去对话窗口发消息验证，且无法看到各层候选与得分，缺少「不执行真实动作」的试路由手段。

### 1.2 目标

提供一个仅管理员可见的「智能体路由」运营台，做到：

1. **看清能力**：以能力台账汇总系统内可被路由/智能体使用的能力（Java 工具、MCP 工具、子智能体、领域动作/脚本、工作流、页面与前端交接能力），展示来源、状态、说明、绑定参数、被引用路由与未接入能力；
2. **看清路由**：以路由目录展示每条路由的目标、示例、参数定义、工具收窄、权限、规则、阈值、关联导航项，并给出可定位的健康检查；
3. **可维护**：在线维护路由、规则、全局配置、导航项（含启停、排序、增删改），保存时做格式/范围/引用校验，保存后下一次路由立即生效；
4. **可验证**：提供试路由沙盒，输入一句话与可选上下文/模拟身份，看到第 0 层到最终层的候选、得分、判定与参数；**只做路由解析，不执行任何真实工具、子智能体、流程或报告动作，不产生副作用**；
5. **不重复造轮子**：提示词仍在「AI应用管理」维护、MCP 仍在「MCP配置」维护、流程仍在流程编排维护、菜单仍在菜单管理维护，运营台只做聚合展示与路由配置，通过跳转衔接。

### 1.3 本期非目标

- 不做路由日志列表、命中分布、误路由反馈、日志详情等分析界面（`ai_agent_route_log` 已有数据，后续迭代直接在运营台加「日志分析」即可）；
- 不做多意图编排、自动生成路由、自动调参、提示词自动优化；
- 不替换/改动「AI应用管理」「AI提示词」「MCP配置」「流程编排」「菜单管理」；
- 不改变路由引擎的算法、优先级和协议（仅为试路由增加可返回 trace 的内部入口与层开关）；
- 不做租户级差异化配置（沿用平台现有权限体系）。

---

## 2. 核心概念与能力模型

### 2.1 概念关系

```text
                     ┌──────────────────────────────┐
                     │        能力台账（Capability）   │
                     │  Java工具 / MCP工具 / 子智能体   │
                     │  动作脚本 / 工作流 / 页面能力    │
                     └──────────────┬───────────────┘
                                    │ 被引用（target_id / tool_scope / actionToolMap）
                                    ▼
 规则(ai_agent_route_rule) ──►  路由目录(ai_agent_route)  ◄── 示例(examples)→向量(embedding)
                                    │  └─ 参数定义(param_schema) / 阈值(thresholds)
                                    │
                    ┌───────────────┴────────────────┐
                    ▼                                ▼
              路由引擎五层漏斗                  试路由（只解析，不执行）
                    │
                    ▼
      目标执行：Java工具 / MCP调用 / 子智能体 / 动作处理器 / 工作流 / 对话
                    │
                    ▼
             ai_agent_route_log（本期不做分析 UI）
```

关键原则：**能力台账不新建独立业务表**。能力本身是运行时真实注册/配置的对象，另建一份「能力表」必然与真实注册表漂移。台账由后端 `CapabilityInventoryService` 实时探测现有数据源并做聚合、缓存和关联校验，保证「显示出来的就是系统里真实存在的」。只有极少量展示层元数据（如配置项分组、展示标签）放在后端元数据定义中，不新增表。

### 2.2 能力分类与采集来源

管理员所说的「工具、agent、脚本等等」，在现有系统中对应以下能力类型：

| 能力类型 | 类型码 | 数据来源（真实注册/配置处） | 关联路由的判断依据 | 台账展示字段 |
|---|---|---|---|---|
| Java 工具 | `JAVA_TOOL` | `JeecgToolsProvider` 实现（`JeecgBizToolsProvider`，含 `GeneralAgentTools` 的 `open_page`、`generate_flood_report`、`get_flood_report_status`、`report_material`；以及 `query_knowledge`、`list_knowledge`、用户/角色类内置工具）的 `ToolSpecification` | 路由 `target_type=TOOL` 的 `target_id`；或 `tool_scope.tools` | 工具名、描述、参数 schema、授权方式（权限码/菜单 URL）、是否通用智能体工具、被引用路由 |
| MCP 工具 | `MCP_TOOL` | `airag_mcp` 记录及其 `tools` JSON（MCP 同步后的缓存，不实时连 MCP 服务）；如 `2099990000000000106`「山洪调查数据库」的 `shreport_describe_tables`、`shreport_query_data` | 路由 `target_type=MCP_TOOL` 的 `target_id`；`tool_scope.mcpPluginIds / mcpPluginId`；`target_id` 同名工具 | 工具名、说明、所属 MCP 插件（id/名称/类型/状态/同步时间）、被引用路由、跳转「MCP配置」 |
| 子智能体 | `SUB_AGENT` | `ai_agent_route` 中 `target_type=SUB_AGENT` 的路由条目 + 内置执行器（如 `flood_report_agent` → `ShReportRouteExecutor`；`survey_data_agent` → 受限 MCP 数据工具循环；`kb_agent` → 知识库工具；`report_material` → 资料工具/执行器） | 本身即路由入口（`route.code`） | 路由 code/名称、说明、绑定工具与 MCP、动作枚举、权限、执行提示词摘要、状态 |
| 领域动作 / 脚本 | `ACTION` | 从路由配置推导：`param_schema` 中 `action` 字段的 `enum`、`tool_scope.actionToolMap`、`tool_scope.directNoToolActions`；事件/回执协议来自 `ai_agent_route_rule`（`event`/`exact`/`regex`） | 所属路由 `code` | 动作名、说明、映射工具（或「直接无工具执行」）、所属子智能体/路由、触发方式（LLM 抽取 / 规则 / 回执） |
| 工作流 | `WORKFLOW` | `airag_flow`（id、name、application_name、descr、status、节点类型）；路由 `target_type=WORKFLOW` 且 `target_id=flow.id` | `target_id` 与 flow id 匹配 | 流程名、所属应用、说明、状态、是否被路由引用（当前无 WORKFLOW 路由，全部显示「未接入」）、跳转流程编排 |
| 页面 / 前端交接 | `PAGE_HANDOFF` | 页面导航：`sys_permission` 菜单（`open_page` 运行时按当前用户菜单匹配）；交接/回执：`ai_agent_route_rule` 中 `match_type=event` 的协议（如 `确认使用流域：名称|编码`）及报告工作台前端交接链路（`reportHandoff.ts` / `unifiedChatBridge.ts`） | `open_page` 路由的 `tool_scope`；报告类路由的 event 规则与动作 | 已授权菜单页数量与示例、前端交接协议（只展示可配置部分，如回执规则）、说明 open_page 运行时按登录用户菜单动态过滤 |
| 普通对话 | `LLM_CHAT` | `llm_chat` 路由 + 通用智能体应用 `airag_app.2099990000000000103` 的模型与提示词 | 路由 `target_type=LLM_CHAT` | 模型、提示词入口、兜底开关（`fallback_all_tools`） |

**关于「脚本」的专门说明**：本系统目前没有可在线新增的独立「脚本表」，管理员口中的脚本在实现中对应三类可执行单元，运营台统一纳入能力台账并标明来源，避免概念混淆：

1. **内置领域动作处理器**（如报告动作 `generate` / `generate_from_materials` / `modify` / `outline` / `confirm_outline` / `status` / `export` / `bind_watershed`，资料动作 `list` / `delete` / `reparse` / `update` / `upload`）：由后端执行器代码实现，动作枚举和 action→工具 映射已配置化，动作清单可从 `param_schema` + `tool_scope` 推导，台账只读展示并可跳转所属路由；
2. **`airag_flow` 工作流内的 code/脚本/Java 增强节点**：属于流程内部节点，不在路由层单独调度，运营台不解析流程内部脚本，只展示流程级能力并提供跳转；
3. **前端页面交接与回执协议**（页面跳转、打开报告工作台、流域绑定回执等）：可配置的回执规则展示自 `ai_agent_route_rule(match_type=event)`；纯前端固定协议不做成在线可编辑脚本，仅在能力说明里标注，避免让管理员误以为可在此编写脚本。

> 实现要点：`JeecgBizToolsProvider.getDefaultTools()` 和 `GeneralAgentTools.build(username)` 目前都按**当前登录用户权限**动态构建工具集合。能力台账需要的是「系统能力全集 + 授权条件说明」，不能拿某个普通用户（甚至管理员当下）的可见结果当全集。因此需要为工具提供者补充**只读描述能力**：返回全量 `ToolSpecification` 元信息（名称、描述、参数 schema）及授权规则说明，不执行、不依赖请求线程身份。建议以 airag 模块内的 SPI（如 `CapabilityDescriptorProvider`）定义，由 system-biz 的 `JeecgBizToolsProvider` / `GeneralAgentTools` 实现，避免 airag 模块反向依赖 system-biz。

### 2.3 初始环境能力台账示例（现有配置推导）

| 路由 code | 目标类型 | 目标/绑定能力 | 动作/说明 | 权限 | 示例数 | 规则数 |
|---|---|---|---|---|---|---|
| `open_page` | TOOL | Java 工具 `open_page` | 按用户有权限的菜单匹配页面 | 无（工具内部按菜单过滤） | 5 | 0 |
| `flood_report_agent` | SUB_AGENT | 报告执行器 + Java 工具 `generate_flood_report` / `get_flood_report_status` / `report_material` | 动作：`generate`、`generate_from_materials`、`modify`、`outline`、`confirm_outline`、`status`、`export`、`bind_watershed` | `/super/airag/shreport/ShReportAssistant` | 13 | 7 |
| `report_material` | SUB_AGENT | Java 工具 `report_material` | 动作：`list`、`delete`、`reparse`、`update`、`upload` | 同上 | 6 | 0 |
| `survey_data_agent` | SUB_AGENT | MCP 插件 `2099990000000000106`（`shreport_describe_tables`、`shreport_query_data`） | 受限数据查询子智能体 | 无 | 6 | 0 |
| `kb_agent` | SUB_AGENT | Java 工具 `list_knowledge`、`query_knowledge` | 知识库问答 | `airag:knowledge:list` | 5 | 0 |
| `report_status` | TOOL | Java 工具 `get_flood_report_status` | 查询最近/指定批次进度 | `/super/airag/shreport/ShReportAssistant` | 4 | 0 |
| `explicit_sql` | MCP_TOOL | MCP 工具 `shreport_query_data`（插件 `2099990000000000106`） | 显式 SQL（只读校验仍保留） | 无 | 2 | 1 |
| `llm_chat` | LLM_CHAT | 通用智能体对话（应用 103） | 普通问答/概念咨询 | 无 | 5 | 0 |

（表中数量为当前种子数据示意，实现时以实时读取为准。）

---

## 3. 信息架构与入口设计

### 3.1 菜单与路由

- 父菜单：`AI 应用平台`（`sys_permission.id = 1892553163993931777`，与「AI应用管理」「MCP配置」「AI提示词」同级）；
- 新增菜单：**智能体路由**
  - 菜单 URL：`/super/airag/router/AgentRouteWorkbench`
  - 前端组件：`super/airag/router/AgentRouteWorkbench`
  - 图标建议：`ant-design:branches-outlined`
  - 仅给系统管理员角色（`f6817f48af4fb3af11b9e8bf182f618b`）授予菜单与按钮权限，其他角色默认不可见；
- 前端目录：`jeecgboot-vue3/src/views/super/airag/router/`（新建，不修改现有 AI 应用页面）；
- 页面内不设置业务侧入口；管理员从菜单进入。

### 3.2 页面骨架

单页面 + 左侧二级导航（或顶部 Tab，二选一，建议左侧导航便于扩展后续「日志分析」）：

```text
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ 智能体路由                                                [刷新能力] [去试路由]            │
│ 状态条：路由总开关(airag.router.enabled)=开 · 通用智能体路由(agentRouter)=开 · 模型/超时(只读)│
├────────────────┬─────────────────────────────────────────────────────────────────────────┤
│ ● 总览          │                                                                         │
│ ▤ 路由目录      │                         右侧工作区（按左侧导航切换）                        │
│ ⚙ 规则管理      │                                                                         │
│ ◫ 能力台账      │                                                                         │
│ ⚒ 全局配置      │                                                                         │
│ ▶ 试路由        │                                                                         │
└────────────────┴─────────────────────────────────────────────────────────────────────────┘
```

状态条中「路由总开关 / 模型 id / 超时 / 缓存 TTL」来自 `AgentRouterProperties`（yml），**只读展示**并注明「需修改 `application-dev.yml` 并重启后端」；「通用智能体路由开关」来自 `airag_app.103.metadata.agentRouter`，展示状态并提供跳转「AI应用管理」。

---

## 4. 页面详细设计

### 4.1 总览

**目标**：一屏看清能力全貌、路由分布和配置健康度。

1. **统计卡片**（点击可下钻到对应列表/筛选）：
   - 路由：总数 / 启用数 / 停用数
   - 规则：总数 / 启用数
   - 能力：Java 工具数、MCP 工具数（去重后）、子智能体数、动作数、工作流数、未接入路由的能力数
   - 示例问法总数、向量缓存覆盖情况（有向量记录的示例数 / 示例总数，便于发现未生成向量）
   - 新建对话导航项数（启用数）
2. **能力类型分布**：按 `JAVA_TOOL / MCP_TOOL / SUB_AGENT / ACTION / WORKFLOW / PAGE_HANDOFF` 的条形或环形图，标注「被路由引用 / 未引用」。
3. **路由-能力映射总表**：一行一条路由，列：`code`、名称、目标类型、目标 / 绑定工具 / MCP / 动作标签、权限、状态、示例数、规则数、健康状态（正常/警告/错误，点击看明细）。
4. **健康检查摘要**：按级别列出问题（错误/警告），每条带「去处理」跳转（定位到对应路由、规则、配置项或导航项）。
5. **运行参数（只读）**：`airag.router.enabled`、`decision-prompt-id` / `llm-prompt-id`（链接到对应提示词说明）、`decision-model-id` / `llm-model-id` / `embedding-model-id`、各超时、缓存 TTL；并展示关联的提示词记录（107 / 108 / 103 / 109）名称、更新时间，点击跳转「AI应用管理」编辑（不在本页重复实现提示词编辑器）。
6. **快捷入口**：新建路由、查看能力台账、试路由、跳转 MCP 配置 / 流程编排 / AI应用管理。

### 4.2 路由目录

**列表区**：

- 筛选条件：关键字（code / 名称 / 描述 / when_to_use）、目标类型、状态、权限、是否有健康问题；
- 列：`code`、名称、目标类型 + 目标 id、绑定能力标签（Java 工具 / MCP 插件 / 动作）、示例数、规则数、权限、排序、状态、更新时间、健康、操作；
- 行操作：详情/编辑、启用/停用、复制为新路由、删除、去试路由（带入该路由的示例问法）；
- 顶部按钮：新建路由、导出配置（可选，见 8.3）。

**新建 / 编辑抽屉**（宽抽屉或全屏弹层，Tab 分区）：

| Tab | 内容 | 交互与校验 |
|---|---|---|
| 基本信息 | `code`、`name`、`target_type`、`target_id`、`description`、`when_to_use`、`required_permission`、`sort_no`、`status` | `code` 创建后**不可修改**（避免规则、向导项、日志关联断裂），新建时校验 `^[a-z][a-z0-9_]{1,63}$` 且唯一；`target_id` 提供「从能力台账选择」+ 手工输入；`target_type` 枚举；权限支持从菜单/权限码目录选择或手工输入多个（`,` / `|` 分隔） |
| 示例问法 | 标签式列表，可增删改；显示总条数；提示建议 3~10 条、避免与其它路由含义重叠 | 每条非空、去重、长度限制；保存后提示「语义向量按示例 hash 缓存，新增/修改示例会在下一次路由或缓存 TTL 后重新向量化」 |
| 参数定义 | `param_schema` 的 JSON 编辑区 + 实时解析预览表 | 支持两种现有写法（json-schema 风格 `properties/required` 与映射风格）；预览表列：参数名、类型、必填、`fromContext`、`defaultFrom`、`default`、`enum`、说明；非法 JSON/类型非法阻断保存 |
| 执行配置 | `tool_scope` 结构化编辑器：Java 工具多选（来源于能力台账）、MCP 插件多选（来源于 `airag_mcp`）、`actionToolMap` 键值对、`directNoToolActions` 标签；`execution_prompt` 文本域；路由级 `thresholds` 覆盖（键值/数值）；折叠区：`decision_prompt`、`llm_prompt` 路由级覆盖（默认空，提示「一般留空，使用全局提示词」） | 工具名、MCP 插件必须来自能力清单（选择器防拼错）；`actionToolMap` 的键若与 `param_schema.action.enum` 不一致给警告；`thresholds` 数值范围校验 |
| 规则 | 当前路由下的规则列表（`match_type`、`pattern`、`arg_extract`、`context_condition`、`priority`、`status`），支持行内启停/编辑/删除，新增规则在本 Tab 完成 | `regex` 保存前 `Pattern.compile` 校验（限制长度，防灾难性回溯）；`arg_extract`/`context_condition` 必须为合法 JSON；提供一个「规则试匹配」小输入框：输入一句话显示命中的规则 id、抽取参数，便于确认表达式 |
| 健康检查 | 该路由相关健康问题列表与引用情况（被哪些向导项引用、哪些规则引用） | 错误级问题按 5.4 阻断保存并定位到具体字段；警告级问题允许保存但需在保存前确认 |

**删除 / 停用策略**：

- 优先引导「停用」而非删除；
- 删除前检查引用：存在启用中的向导项引用、或规则存在时，弹窗列出引用关系，确认后级联删除该路由的规则与该路由的示例向量缓存；不删除历史日志；
- 删除路由不自动删除向导项（向导项因 `route_code` 不存在会被前端过滤），但必须在确认弹窗中列出受影响的向导项。

### 4.3 规则管理

跨路由查看全部规则，便于排查优先级冲突：

- 列表按 `priority` 降序（与 `RouteRegistry` 加载排序一致）、`route_code`、`update_time` 展示；列：优先级、路由 code/名称、匹配类型、pattern、参数抽取、上下文条件、状态、更新时间、操作；
- 筛选：路由、匹配类型、状态、关键字（pattern）；
- 新增/编辑规则：规则所属路由（下拉）、`match_type`、`pattern`、`arg_extract`（JSON）、`context_condition`（JSON）、`priority`、`status`；
- 「匹配测试」：选择路由范围/输入测试文本，**仅使用规则层**做匹配，返回按优先级命中的第一条（含命中的规则 id、pattern、抽取后的参数）以及未命中的说明；不调用模型、不写日志；
- 帮助提示（来自现有设计约定）：规则层只做确定性匹配（显式 SQL、事件回执、固定指令），不要做宽泛关键词猜测。

### 4.4 能力台账

**列表区**：

- 类型筛选（全部 / Java 工具 / MCP 工具 / 子智能体 / 领域动作 / 工作流 / 页面与交接）+ 关键字搜索 + 「仅看未接入路由」开关；
- 建议卡片视图（子智能体、动作用卡片更直观）或表格视图可切换；每张卡片/行展示：名称（工具名/路由 code/动作名/流程名）、类型标签、来源（如 `GeneralAgentTools` / MCP 插件名 / `airag_flow`）、说明、授权/权限、状态（启用/停用/同步状态/未接入）、被引用路由标签（可点击跳转路由详情）。

**卡片/行操作**：

- 查看详情：抽屉展示元信息
  - Java 工具：name、description、参数 schema（从 `ToolSpecification` 取）、授权条件说明（如 `open_page` 需用户有对应菜单；报告工具需 `/super/airag/shreport/ShReportAssistant` 菜单；`query_knowledge/list_knowledge` 需 `airag:knowledge:list`）、被哪些路由的 `target_id` / `tool_scope.tools` 引用；
  - MCP 工具：所属 MCP 插件信息（名称/类别/type/endpoint 摘要/状态/synced/同步时间）、工具说明、被哪些路由引用；提供跳转「MCP配置」；
  - 子智能体：入口路由配置摘要、绑定工具/MCP、动作清单、执行提示词摘要、权限、状态；
  - 领域动作：动作名、说明、所属路由、映射到哪个工具（`actionToolMap`）、是否属于 `directNoToolActions`、触发方式（规则/LLM/回执）；
  - 工作流：流程名/应用/状态/说明，被引用情况（没有则提示「未接入任何路由」，并提供「以此流程新建路由」快捷入口，仅预填表单不自动创建）；
  - 页面与交接：已授权菜单页数量与示例搜索（仅管理员可见）、回执规则列表（pattern、所属路由）、说明 `open_page` 运行时按登录用户菜单过滤。
- 「去试路由」：带入该能力相关路由的示例问法或模拟上下文；
- 「复制名称」：方便配置 `tool_scope` / `target_id`。

**刷新策略**：

- 能力探测结果后端短缓存（建议 30~60 秒），支持页面手动「刷新能力」；
- MCP 工具清单不实时请求 MCP 服务，只读 `airag_mcp.tools` 缓存；若显示未同步/为空，提示到「MCP配置」执行同步；
- 若某个 SPI（工具描述、权限目录）不可用，该类型能力显示降级提示而不是整页报错。

### 4.5 全局配置

**分区展示**（后端返回配置元数据：分组、字段标签、控件类型、范围、说明；前端按元数据动态渲染，不在 Vue 中写死键名清单和校验范围）：

| 分组 | 配置键（`ai_agent_route_config`） | 控件/校验 |
|---|---|---|
| 语义层 | `semantic_high_threshold`、`semantic_mid_threshold`、`semantic_margin_threshold`、`semantic_min_candidates`、`semantic_max_candidates`、`semantic_aggregate`、`semantic_direct_enabled`、`semantic_shadow_only` | 阈值 0~1 小数，校验 `high > mid`、`0 <= high + margin <= 1`（提示）；候选数整数且 min ≤ max；聚合方式枚举 `max` / `top2_mean`；布尔开关 |
| 决策层 | `decision_threshold`、`decision_max_options` | 0~1 小数；整数范围 |
| LLM 路由层 | `llm_threshold`、`llm_max_retries` | 0~1 小数；重试次数整数（建议 0~3） |
| 澄清与挂起 | `pending_ttl_seconds`、`max_clarify_options`、`clarify_fill_max_chars`、`clarify_receipt_prefix`、`clarify_default_question`、`clarify_missing_arg_template`、`clarify_no_permission_template`、`route_tool_unavailable_template`、`semantic_reason_template`、`llm_retry_template` | 整数范围；文案模板校验占位符是否合法（如 `{route}`、`{param}` 保持原样，避免误删） |
| 上下文与兜底 | `fallback_all_tools`、`recent_turns_limit`、`route_log_message_max_chars`、`route_args_system_template` | 布尔；整数范围；模板文本 |
| 新建对话导航 | `agent_guide_enabled`、`agent_guide_title`、`agent_guide_subtitle`、`agent_guide_tips` | 布尔；文本；`tips` 为 JSON 数组（用列表编辑器而非裸 JSON 更友好，保存为 JSON 字符串） |

**保存方式**：按分组保存（避免整表覆盖），保存时后端做类型与联动校验，保存成功提示「下一句对话立即生效」（`RouteRegistry` 每次路由实时查库）。每个字段旁显示数据库中的 `description` 和可选「恢复初始值」（初始值来自后端元数据定义中的默认值，可选实现）。

**导航项管理（同一页的「导航配置」子块或独立抽屉）**：

- 管理 `ai_agent_guide_item`：按 `group_sort` / `group_code` / `sort_no` 展示分组与条目；支持新增、编辑（分组编码/分组标题/说明/图标/排序、条目标题/说明/图标/`prompt`/`route_code`/`route_args`/`required_permission`/排序/状态）、启停、删除；
- `route_code` 从启用路由中选择；`route_args` 提供 JSON 编辑 + 按所选路由 `param_schema` 做必填/枚举预校验（不一致给警告，因为运行时非法会降级为纯 prompt）；
- 提示图标使用 Iconify 名称（与现有导航面板一致）；可提供「预览导航」只读弹层，按当前管理员权限展示效果（可选）。

**提示词与运行参数**：

- 提示词：只读展示关联记录（107、108，及通用智能体 103 的说明），提供「去 AI 应用管理编辑」跳转；不在本页提供第二个提示词编辑入口，避免两处维护冲突；
- 运行参数（`airag.router.*`）：只读列表 + 说明需改 yml 重启。

### 4.6 试路由（沙盒模拟）

**目标**：在不产生任何真实动作的前提下，看到某一输入经过完整漏斗的每一层结果，用于改配置后的即时验证和排障。

**输入区**：

- 用户消息（必填，多行文本，限长如 1000 字）；
- 可选上下文：
  - `pagePath`（下拉常用页面 + 自定义输入，如 `/super/airag/shreport/ShReportAssistant`）；
  - `pageContext` 结构化字段：`boundWatershed`（绑定流域）、`boundLybm`（流域编码）、其它 JSON（折叠）；
  - `sessionType`（可选）；
- 模拟身份（权限过滤用）：
  - `当前管理员`（默认，使用当前登录用户权限）；
  - `指定用户`（管理员输入用户名，后端用 `RoutePermissionProvider.resolvePermissions(username)` 解析，**只读、不执行任何操作**）；
  - `全部路由可见`（忽略权限，用于配置调试，需明显标记）；
- 执行层开关（默认全开）：`语义层`、`决策层`、`LLM 路由层`；提供快捷选项「仅规则+权限」「规则+语义（不调模型）」「完整漏斗」；当开启决策/LLM 时提示「会真实调用模型并消耗 token、有延迟」；
- 按钮：「开始试路由」「填入路由示例」。

**输出区**：

1. **结果摘要卡片**：最终 `routeCode`、`targetType`、`args`、命中层、置信度、原因；若为澄清：展示澄清问题与可点击选项的**预览**（只展示，不真正发送/保存 pendingRoute）；若为无权限（`denied`）：明确标识；若为兜底（`FALLBACK`）：说明将回退现有 LLM+工具循环；耗时、token 使用（如有）。
2. **分层漏斗时间线/Section**：
   - 第 0 层（权限过滤）：可见路由数、被过滤掉的路由（code + 未匹配的权限）；
   - 规则层：命中规则 id/pattern、抽取参数；或未命中/层被关闭；
   - 语义层：各路由得分排序表（Top N，标注阈值线与 margin，是否直通 / 进入决策候选 / 跳过）、embedding 是否可用/耗时；若 `semantic_shadow_only` 生效需注明；
   - 决策层：候选选项列表、模型选择结果（choice/confidence/reason）或 `OTHER`/失败原因；是否跳过；
   - LLM 路由层：是否调用、模型、输出 JSON（脱敏可折叠）、是否重试、校验结果；
   - 最终判定：路由 / 澄清 / 无权限 / 兜底及原因。
3. **原始 trace**：可折叠 JSON（与 `RouteTrace.candidates`、`tokenUsage` 对应），支持复制，便于反馈问题。

**副作用约束（必须满足）**：

- 不调用 `RouteToolExecutor` / `ShReportRouteExecutor` / MCP / 知识库 / 任何报告或资料动作；
- 不保存 `pendingRoute`、不写/清 Redis 会话、不改会话历史；
- 不发送 SSE 事件、不触发前端交接；
- 不写 `ai_agent_route_log`（试路由不属于真实用户路由，避免污染日志；返回 `dryRun: true` 与独立 `traceId`）；
- 不修改任何配置；
- 唯一副作用是开启决策/LLM 层时真实调用模型（界面明确提示）；提供单次请求的层开关与超时沿用 yml 配置；可加简单频率限制（如管理员单用户短时间限制次数，可选）。

**后端支撑要点**：

- 在 `AgentRouterService` 中把 `route(RouteContext)` 的漏斗执行抽取为内部方法（如 `runFunnel(ctx, snapshot, trace, options)`），返回 `RouteDecision` + `RouteTrace`；
- 新增 `preview(RouteContext ctx, PreviewOptions options)`：传入层开关、不落日志、不保存 pending、权限集合来源可控（当前用户 / 指定用户 / 全量），并返回 `decision + trace + 分层耗时/状态`；
- 现有语义/决策/LLM 层已经把候选和错误写入 `RouteTrace`（如 `semanticCandidates`、`RULE`、`DECISION_SUGGESTED`、`LLM_ERROR` 等），试路由直接复用；为了展示分层耗时与状态，可给 `RouteTrace` 增加有序步骤列表（`layer`、`status`、`detail`、`costMs`），仅在预览返回中使用，不影响现有日志格式；
- 规则层试匹配可单独提供（见 4.3），只走 `RuleRouteLayer.findMatch`。

### 4.7 健康检查清单

健康检查由 `RouteHealthCheckService` 基于实时配置 + 能力探测 + 权限目录（SPI）计算，总览显示摘要，路由详情显示该路由的问题。建议检查项：

| 级别 | 检查项 | 触发条件 | 提示/建议 |
|---|---|---|---|
| 错误 | 路由目标不存在 | `TOOL`/`MCP_TOOL` 路由的 `target_id` 不在对应能力清单；或 `WORKFLOW` 的 target_id 不在 `airag_flow` | 检查工具名/流程 id 是否拼错，或目标能力是否已下线 |
| 错误 | 工具收窄引用失效 | `tool_scope.tools` 存在未注册工具；`tool_scope.mcpPluginIds/mcpPluginId` 指向不存在或禁用的 MCP 插件 | 到能力台账/路由编辑修正 |
| 错误 | 路由编码/规则外键不一致 | 规则 `route_code` 不存在；阈值/工具收窄 JSON 非法（正常保存会被拦截，历史数据/手工改库可能出现） | 修复规则或路由配置 |
| 警告 | 无示例问法 | 启用路由 `examples` 为空或解析失败 | 语义层无法命中；补充 3~10 条示例或依赖规则/LLM |
| 警告 | 缺使用说明 | `description` 或 `when_to_use` 为空 | 决策层/LLM 路由层依赖这些字段，建议补全 |
| 警告 | 动作映射不一致 | `actionToolMap` 的键不在 `param_schema.action.enum` 中；或 `action` 必填但没有任何动作枚举 | 核对动作枚举与映射 |
| 警告 | 路由权限码找不到 | `required_permission` 非空但在菜单/权限码目录中找不到对应项（经 SPI 评估，找不到时给提示而非阻断） | 核对权限码/菜单 URL，否则所有用户都会被判无权限 |
| 警告 | 向导项失效 | `ai_agent_guide_item.route_code` 指向不存在/停用的路由；`route_args` 非法 JSON 或缺少路由必填参数（按现有降级逻辑运行时会退回纯 prompt） | 修正导航项或路由参数 |
| 警告 | 语义配置异常 | `semantic_direct_enabled=true` 但未找到可用 EMBED 模型（读取模型配置/运行探测）；`semantic_shadow_only` 为 true 时提示当前只记录不直通 | 检查 `airag.router.embedding-model-id` 或语义开关 |
| 警告 | 阈值不合法 | 数值超范围或 `high <= mid`；migrate/手工改库造成 | 到全局配置修正 |
| 信息 | 未接入路由的能力 | 能力清单中存在未被任何路由引用的 Java 工具 / MCP 工具 / 工作流 | 如需开放给智能体，可新建路由或配置到 `tool_scope` |
| 信息 | 路由级阈值/提示词覆盖 | 路由配置了 `thresholds`/`decision_prompt`/`llm_prompt` 覆盖，提示全局配置对该路由不生效 | 便于后续排障 |
| 信息 | 向量缓存缺失（可选） | `examples` 附带的向量记录未覆盖（无法精确对应 `example_hash` 时按数量估算） | 新示例将在首次路由/缓存 TTL 后生成 |

---

## 5. 后端接口与实现设计

### 5.1 类与文件建议

| 文件 | 作用 |
|---|---|
| `router/controller/AgentRouteAdminController.java` | 管理端接口，统一前缀 `/airag/router/admin` |
| `router/service/AgentRouteAdminService.java` | 路由/规则/配置/导航项 CRUD、保存校验、引用检查、审计字段 |
| `router/service/CapabilityInventoryService.java` | 聚合能力台账（工具、MCP、子智能体、动作、工作流、页面/交接），短缓存、手动刷新；提供按类型/关键字查询 |
| `router/service/RouteHealthCheckService.java` | 健康检查计算（供总览、路由详情复用） |
| `router/service/RouteSimulationService.java`（或 `AgentRouterService.preview`） | 试路由：构造上下文、调用路由预览、组装分层结果，不落库/不保存 pending |
| `router/service/RouteConfigSchemaService.java` | 全局配置元数据（分组、类型、范围、说明）、校验；导航配置的字段校验 |
| `router/model/vo/*`、`router/model/RoutePreviewOptions.java`、`RoutePreviewResult.java` | 管理端 DTO/VO（OverviewVO、CapabilityVO、HealthIssueVO、SimulationRequest/Response 等） |
| `router/spi/CapabilityDescriptorProvider.java` | 由 system-biz 实现的只读工具描述 SPI（名称/描述/参数 schema/授权说明），与现有 `RoutePermissionProvider` 同一模式 |
| `router/spi/RouteAdminSupportProvider.java` | 由 system-biz 实现：提供菜单/权限码目录（校验 `required_permission`、页面能力统计）、必要时提供提示词记录摘要 |
| `AgentRouterService.java`（改造） | 抽取漏斗内部方法，增加 `preview(...)`；现有 `route(...)` 行为保持不变 |
| `RouteTrace.java`（小扩展） | 可选增加有序步骤列表用于预览展示，不影响现有日志序列化 |

> 模块依赖原则沿用现有设计：airag 模块不直接依赖 system-biz 的权限服务实现，通过 SPI 桥接；工具描述通过 `CapabilityDescriptorProvider` 获取。`GeneralAgentTools` / `JeecgBizToolsProvider` 位于 system-biz，由它们实现该 SPI（补充描述方法，不执行工具、不依赖请求身份）。

### 5.2 管理接口清单

所有接口不加 `@IgnoreAuth`，走系统鉴权 + `@RequiresPermissions` 按钮权限（见 5.5）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/airag/router/admin/overview` | 总览：统计、能力分布、映射总表、健康摘要、运行参数/提示词只读信息、路由开关状态 |
| GET | `/airag/router/admin/capabilities?type=&keyword=&unreferenced=` | 能力台账列表（支持刷新参数 `refresh=true` 触发重新探测） |
| GET | `/airag/router/admin/health` | 健康检查完整列表（可按 routeCode 过滤） |
| GET | `/airag/router/admin/meta` | 表单选项元数据：targetType 枚举、matchType 枚举、工具名列表、MCP 插件列表、权限码/菜单目录（用于选择器）、动作枚举 |
| GET | `/airag/router/admin/routes?keyword=&targetType=&status=&pageNo=&pageSize=` | 路由分页列表（带统计、健康摘要） |
| GET | `/airag/router/admin/routes/{id}` | 路由详情（含解析后的示例/参数/阈值/工具收窄、规则、引用、健康问题） |
| POST | `/airag/router/admin/routes/save` | 新建/编辑路由（含校验） |
| POST | `/airag/router/admin/routes/status` | 启停路由 |
| POST | `/airag/router/admin/routes/delete` | 删除路由（含引用检查/级联规则/清理向量缓存记录） |
| GET | `/airag/router/admin/rules?routeCode=&matchType=&status=&keyword=` | 规则列表（全局或按路由） |
| POST | `/airag/router/admin/rules/save` | 新建/编辑规则 |
| POST | `/airag/router/admin/rules/status` | 启停规则 |
| POST | `/airag/router/admin/rules/delete` | 删除规则 |
| POST | `/airag/router/admin/rules/test` | 仅规则层试匹配（不调用模型、不写日志） |
| GET | `/airag/router/admin/configs` | 全局配置（按元数据分组返回 key/说明/类型/范围/当前值） |
| POST | `/airag/router/admin/configs/save` | 按分组保存全局配置（校验） |
| GET | `/airag/router/admin/guide/items` | 导航项列表 |
| POST | `/airag/router/admin/guide/items/save` | 新建/编辑导航项 |
| POST | `/airag/router/admin/guide/items/status`、`/delete` | 启停/删除导航项 |
| POST | `/airag/router/admin/simulate` | 试路由（无副作用） |
| GET（可选） | `/airag/router/admin/export` | 导出路由目录+规则+全局配置+导航项为 JSON 备份（仅导出，不做导入/回滚） |

**试路由请求/响应示例**：

```json
// POST /airag/router/admin/simulate
{
  "message": "吕家河有多少隐患点",
  "pagePath": "/super/airag/shreport/ShReportAssistant",
  "pageContext": { "boundWatershed": "大崖沟", "boundLybm": "WFD1630W00000000" },
  "sessionType": "general",
  "permissionMode": "CURRENT_USER",
  "username": null,
  "layers": { "semantic": true, "decision": true, "llm": true }
}
```

```json
{
  "dryRun": true,
  "traceId": "preview-xxxx",
  "latencyMs": 136,
  "decision": {
    "routeCode": "survey_data_agent",
    "targetType": "SUB_AGENT",
    "targetId": "survey_data_agent",
    "args": { "question": "吕家河有多少隐患点" },
    "confidence": 0.88,
    "layer": "SEMANTIC",
    "reason": "与「调查数据查询」的配置示例语义最接近（相似度 0.88）",
    "missingArgs": [],
    "clarify": null
  },
  "layers": [
    { "layer": "RULE", "status": "MISS", "costMs": 2, "detail": "无规则命中" },
    { "layer": "SEMANTIC", "status": "HIT", "costMs": 95, "detail": { "top": [{ "routeCode": "survey_data_agent", "score": 0.88 }] } },
    { "layer": "DECISION", "status": "SKIP", "costMs": 0, "detail": "语义层已高置信命中" },
    { "layer": "LLM", "status": "SKIP", "costMs": 0, "detail": "前置层已命中" }
  ],
  "candidates": { "...": "原始 RouteTrace.candidates" },
  "tokenUsage": {},
  "warnings": []
}
```

### 5.3 数据结构变更

本期**不新增业务表**，仅新增菜单与按钮权限（Flyway 下一个版本，当前最新 `V3.9.6_12`，实现前需再次确认最新版本，预期 `V3.9.6_13__agent_route_admin_workbench.sql`）：

```sql
-- 1) 菜单（挂 AI 应用平台 1892553163993931777 下）
INSERT INTO `sys_permission` (`id`, `parent_id`, `name`, `url`, `component`, `is_route`, `component_name`, `redirect`,
  `menu_type`, `perms`, `perms_type`, `sort_no`, `always_show`, `icon`, `is_leaf`, `keep_alive`, `hidden`, `hide_tab`,
  `description`, `create_by`, `create_time`, `update_by`, `update_time`, `del_flag`, `rule_flag`, `status`, `internal_or_external`)
SELECT '2099990000000000501', '1892553163993931777', '智能体路由', '/super/airag/router/AgentRouteWorkbench',
       'super/airag/router/AgentRouteWorkbench', 1, '', NULL, 1, NULL, '0', 60, 0,
       'ant-design:branches-outlined', 1, 0, 0, 0, '通用智能体意图路由管理（能力台账、路由配置、试路由）',
       'admin', NOW(), 'admin', NOW(), 0, 0, '1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '2099990000000000501');

-- 2) 按钮权限（menu_type=2，parent_id 指向菜单 id），Id 顺序递增
--    airag:router:view / route:edit / route:delete / rule:edit / config:edit / guide:edit / simulate
--    以及 role_permission 授权给系统管理员角色 f6817f48af4fb3af11b9e8bf182f618b（幂等写法同 V3.9.5_12）
```

如后续需要「配置备份/版本记录」，再单独增加表，不在本期设计。

### 5.4 保存校验与错误分级

保存接口返回 `{ errors: [...], warnings: [...] }`（或统一失败时返回错误列表），前端阻断 `errors`、展示 `warnings` 供管理员确认：

| 对象 | 错误（阻断） | 警告（可保存） |
|---|---|---|
| 路由 | `code` 非法/重复；`target_type` 不在枚举；`examples`/`param_schema`/`thresholds`/`tool_scope` 非法 JSON；必填字段为空 | 无示例；缺 when_to_use；`actionToolMap` 键不在 action enum；`required_permission` 不在权限目录；目标工具/MCP 未找到（若目标是动态/外部能力可降级为警告并标注，默认按错误） |
| 规则 | `match_type` 非法；`regex` 编译失败或超长；`route_code` 不存在；`arg_extract`/`context_condition` 非法 JSON | 同优先级规则较多；pattern 与同路由其他规则完全相同 |
| 全局配置 | 类型错误/超出范围；`high <= mid`；候选数 `min > max`；枚举值非法；`tips` 非 JSON 数组 | 关闭语义层直通但保持 `semantic_direct_enabled=true`；文案模板缺少预期占位符 |
| 导航项 | `prompt` 为空；`route_code` 非空但不存在；`route_args` 非法 JSON；`status` 非法 | 路由已停用；`route_args` 与路由 `param_schema` 必填/枚举不匹配；分组内排序重复 |

后端统一使用 `Result` 响应包装；写操作设置 `update_by/update_time`（取当前登录用户），新建设置 `create_by/create_time`；删除前在同一事务内做引用检查与级联清理。

### 5.5 权限与安全

- **菜单与按钮权限**（菜单 `id=2099990000000000501` 下建 `menu_type=2` 按钮权限，默认仅授权系统管理员角色）：
  - `airag:router:view`：查看总览、路由目录、能力台账、规则、配置、导航项（只读接口）；
  - `airag:router:route:edit`：路由、规则、导航项的新增/编辑/启停；
  - `airag:router:route:delete`：路由、规则、导航项删除；
  - `airag:router:config:edit`：全局配置保存；
  - `airag:router:simulate`：试路由（以及规则试匹配）；
- **后端强制**：所有管理接口加 `@RequiresPermissions`；试路由不允许匿名；不提供 `@IgnoreAuth`；管理员在试路由里「指定用户」仅用于解析该用户权限做过滤判断，不返回该用户的敏感数据，不执行写操作；
- **输入安全**：JSON 字段长度上限（如 64KB）、正则长度上限（如 500 字符）与编译校验、所有数据库操作走 MyBatis-Plus、文本按前端安全转义展示；编辑/删除按钮配合 `v-auth` 控制展示；
- **误操作防护**：删除二次确认并列出受影响规则/向导项；停用优先；配置保存后提示「立即生效」；提示词/导航配置变更影响对话侧，提示请先用试路由验证；
- **审计**：业务表本身有 create/update 审计字段；本期不引入独立操作审计表，接口日志记录操作人与变更对象（脱敏）。

---

## 6. 前端实现设计

### 6.1 目录与文件

```text
jeecgboot-vue3/src/views/super/airag/router/
├── AgentRouteWorkbench.vue        # 外壳：状态条 + 左侧导航 + 右侧工作区（defineOptions name: super-airag-router-AgentRouteWorkbench）
├── agentRouter.api.ts             # 管理端接口封装（defHttp）
├── agentRouter.data.ts            # 枚举、展示映射、表格列、配置分组展示辅助（不放业务文案/键值硬编码）
└── components/
    ├── OverviewPanel.vue          # 总览
    ├── RouteCatalogPanel.vue      # 路由目录列表
    ├── RouteEditDrawer.vue        # 路由新建/编辑（含 Tab：基本/示例/参数/执行/规则/健康）
    ├── RulePanel.vue              # 规则管理 + 规则试匹配
    ├── CapabilityPanel.vue        # 能力台账（类型筛选、卡片/表格、详情抽屉）
    ├── SettingsPanel.vue          # 全局配置（按元数据动态渲染）+ 导航项管理 + 提示词只读
    ├── GuideItemDrawer.vue        # 导航项编辑
    ├── SimulatorPanel.vue         # 试路由（输入 + 摘要 + 分层时间线 + 原始 trace）
    └── JsonEditorField.vue        # JSON 输入组件（格式化/解析校验/错误定位），可复用
```

### 6.2 实现要点

- 页面外壳使用 `PageWrapper`（`contentFullHeight`），组件库沿用 Ant Design Vue（`a-table`、`a-drawer`、`a-tabs`、`a-form`、`a-tag`、`a-alert`、`a-timeline`/自定义步骤条），与 `ShHazardAiRiskLog.vue` 等现有页面风格一致；
- 接口全部走 `defHttp`，统一 loading/错误提示；详情与列表请求做并发保护（切路由/重复点击）；
- 配置表单依据后端 `/configs` 元数据渲染控件与校验（`boolean`→Switch，`number`→InputNumber 带 min/max，`enum`→Select，`text`→TextArea，`jsonList`→标签列表）；前端不写死阈值键名；
- 路由编辑抽屉内 JSON 编辑与解析错误实时提示；`tool_scope` 使用多选/键值组件而非纯 JSON 粘贴，减少拼写错误；
- 试路由页对「会调用模型」的开关给出显式提示；展示用户消息不含敏感数据的提醒；结果只展示不执行；
- 菜单跳转：提示词/AI应用 → `/super/airag/aiapp/...`（AI应用管理编辑页），MCP → `/super/airag/aimcp/AiragMcpList`，流程 → 现有流程设计入口，具体路径实现时按现有前端菜单确认；
- 页面不加载、不展示路由日志数据（本期范围内）。

---

## 7. 边界、性能与风险

| 风险/边界 | 应对 |
|---|---|
| 能力探测与实际执行不一致（工具按用户权限动态注册） | 新增只读工具描述 SPI，展示「系统能力全集 + 授权条件」，不把某个用户可见集当全集；健康检查与台账使用同一描述源 |
| MCP 工具清单可能过期/为空 | 只读 `airag_mcp.tools` 并显示同步时间/状态，提示到 MCP 配置同步；不在台账请求中直连 MCP 服务，避免超时拖慢页面 |
| 试路由调用 LLM/embedding 产生费用与延迟 | 默认提供层开关与快捷档位；界面明确提示；沿用 yml 超时；只按管理员权限开放；可选限流 |
| 试路由误产生副作用 | 预览分支独立于真实 `route()`，不调用执行器、不写 pending/Redis/日志/SSE；单测覆盖 |
| 配置误改导致线上路由异常 | 保存校验（阻断项/警告项）、停用优先于删除、提示立即生效、可选 JSON 导出备份；变更人/时间有审计字段 |
| 示例/参数改动后向量未即时刷新 | 缓存按 TTL（默认 60s）与 `example_hash` 控制；保存示例时提示，必要时可在后端暴露手动清理该路由缓存（可选） |
| 提示词双入口冲突 | 运营台只读展示 + 跳转「AI应用管理」，不提供第二个编辑入口 |
| 无 WORKFLOW 路由但存在流程 | 能力台账展示流程清单并标记「未接入」，提供新建路由快捷入口（仅预填）；不自动创建 |
| 路由 `code` 修改影响关联 | 创建后不可改，降低误操作 |
| 单页信息过多、窄屏 | 左侧导航 + 卡片布局；试路由结果分层折叠；能力卡片自适应 |
| 后续扩展日志分析 | 左侧导航预留「日志分析」位；本期不返回/不查询 `ai_agent_route_log` 数据 |

---

## 8. 实施计划（供后续开发）

| 阶段 | 内容 | 产出 |
|---|---|---|
| 阶段 1：后端只读与管理基础 | 菜单/权限 Flyway；SPI（工具描述、权限目录）；`CapabilityInventoryService`、`RouteHealthCheckService`、只读接口（overview/capabilities/health/meta/routes 列表与详情）；`AgentRouterService.preview` 与 `/simulate`、`/rules/test` | 接口可用、单测覆盖 |
| 阶段 2：前端只读与试路由 | 页面壳与左侧导航；总览、能力台账、路由详情只读、规则/全局配置只读展示、试路由面板 | 管理员可看清能力与配置、可试路由 |
| 阶段 3：配置维护 | 路由/规则/导航项新建编辑启停删除、全局配置保存、校验与引用检查、`v-auth` 按钮控制、可选导出 | 无需改库/改 SQL 即可维护路由配置 |
| 阶段 4：联调与回归 | 权限（管理员/非管理员/无按钮权限）、试路由无副作用验证、保存即时生效验证、既有对话/报告/资料/知识库回归、Flyway 幂等验证 | 验收通过 |

**测试重点**：

- 后端单测：保存校验（各错误/警告场景）、删除引用级联、健康检查各检查项、能力聚合（工具描述/ MCP 缓存/动作推导/流程未接入）、试路由不调用执行器且不写日志/不存 pending、层开关生效、指定用户权限模拟、规则试匹配；
- 前端校验/交互：JSON 编辑校验、配置动态渲染、试路由结果分层展示、`v-auth` 隐藏按钮；
- 权限测试：未授权用户调用接口返回 403/无权限；仅菜单无按钮权限时只读；
- 回归：通用智能体正常对话、报告动作、资料动作、MCP 数据查询、知识库问答、新建对话导航不受影响；启动不依赖新 Flyway 之外的配置。

---

## 9. 验收标准

- [ ] `AI 应用平台` 下新增菜单「智能体路由」，仅管理员角色可见；非管理员访问接口被拒绝；
- [ ] 总览能准确显示：当前路由/规则/能力数量、各类型能力、路由-能力映射、健康问题、运行参数与路由开关状态（与数据库/yml 一致）；
- [ ] 能力台账列出 Java 工具、MCP 工具、子智能体、领域动作（脚本）、工作流、页面/交接能力及来源、状态、被引用路由；未接入能力可识别；能跳转 MCP/流程/AI应用管理；
- [ ] 路由目录可增删改查、启停、复制；支持示例、参数定义、`tool_scope`、执行提示词、路由阈值维护；`code` 创建后不可改；保存校验生效；
- [ ] 规则可增删改查、启停、优先级排序，正则/JSON 保存前校验，支持规则试匹配；
- [ ] 全局配置按分组可视化编辑并校验范围/联动；导航项可维护并校验 `route_code`/`route_args`；提示词与 yml 参数只读展示并可跳转；
- [ ] 试路由可选择上下文、模拟身份与执行层开关，返回每层候选/得分/最终路由/澄清/无权限/兜底结果；**不执行工具、不写 pending、不写路由日志、不改配置**；界面明确提示模型调用成本；
- [ ] 所有配置修改保存后下一次真实路由立即生效（无需重启）；Flyway 脚本幂等可重复执行；
- [ ] 现有通用智能体路由、报告/资料/知识库/MCP 功能无回归；Java 编译、后端单测、前端构建通过；
- [ ] 未实现日志分析 UI，未新建能力表，未在 Vue 中硬编码业务能力清单/路由键值。

---

## 10. 后续迭代建议（不在本期）

1. **路由日志分析**：基于 `ai_agent_route_log` 增加日志列表、单条 trace 详情（复用试路由的分层展示组件）、按路由/命中层/时间统计、澄清率/兜底率、用户反馈与误路由标记；
2. **配置备份与回滚**：将导出 JSON 支持导入校验、版本快照或变更 diff；
3. **示例与用例管理**：将路由示例扩展为可批量回归的测试集（试路由一键跑批，输出命中率）；
4. **导航预览**：按指定用户/权限预览新建对话导航的实际展示效果；
5. **多意图编排与路由推荐**：基于日志与测试集辅助管理员发现缺失示例、建议阈值或新路由。
