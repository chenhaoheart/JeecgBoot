# 通用智能体与山洪报告助手对话融合改造方案（Plan）

> 版本：V1.1（2026-12-19，已按确认意见修订）
> 目标：把「通用 AI 对话框」与「山洪报告助手对话窗口」融合为一个对话窗口，在通用 AI 对话框内完成山洪报告生成、修改、大纲确认、进度查询、导出、流域确认、调查数据查询、知识库问答等全部能力；工作台只保留章节审核、资料、流水线等业务面板。
> 本文档只做方案与计划，不包含代码改动。

---

## 0. 已确认的设计决策（V1.1）

1. **只保留一个对话窗口 = 通用 AI 对话框**（全局悬浮窗 `AiAssistantFloat` / `/dashboard/ai` 页面，均使用通用 `AiChat`/`chat.vue`）。**工作台不再有独立对话窗口**：`ShReportAssistant` 中的 `ShChatFloat`/`AgentChat` 下线；工作台顶部“AI 对话”按钮打开/聚焦同一个通用 AI 对话框，不再有“共享组件”这层额外概念。
2. **历史会话全部合并到统一会话列表**：`sh_report_agent_session` 历史报告会话与通用助手会话统一到同一份会话列表/历史数据，用户在一个“历史对话”面板中看到全部会话。
3. **资料上传作为专门的 Agent 工具**，先不迁入统一对话框输入框；工作台「流域资料」面板保留，同时后端把资料上传/解析/清单/删除等封装成独立 Agent 工具供路由/工作台调用。
4. **思考模式（思考深度）加入通用对话框**：通用对话框提供 `关闭 / 标准 / 深度` 思考模式（参考报告助手现有“模型 + 思考深度”面板），通用对话和报告生成共用该模式。
5. **报告生成后跳转工作台**：用户通过通用 AI 对话框发起报告生成/修改（以及大纲确认后的生成）时，自动跳转到 `/super/airag/shreport/ShReportAssistant` 查看章节内容、进度和审核；纯查询/闲聊/数据查询不跳转。
6. **统一使用 Redis**：参考报告助手 `ShReportSessionStore` 的设计，把通用对话会话存储改造成统一的 Redis 会话存储（会话历史 + 报告上下文 + 元数据 + TTL），不再以报告助手的 PG `sh_report_agent_session` + 前端 localStorage 合并作为主存储；旧报告历史一次性迁移到统一 Redis 会话列表。

---

## 1. 背景与目标

### 1.1 当前状态

系统存在两套独立的对话窗口和后端链路：

1. **通用 AI 对话框**（唯一保留的对话窗口）
   - 前端：`AiAssistantFloat.vue`（全局悬浮窗）→ `AiChat.vue` → `chat.vue` / `chatMessage.vue` / `chatText.vue`；`/dashboard/ai/index.vue` 使用同一套组件。
   - 后端：`POST /airag/chat/send`（`AiragChatServiceImpl`）、`GET /airag/chat/receive/{requestId}`、`GET /airag/chat/stop/{requestId}`、`/airag/chat/conversations`、`/airag/chat/messages`、`/airag/chat/conversation/{id}`。
   - 会话：Redis `airag:chat:{username}[:{sessionType}]:{conversationId}`，值为 `ChatConversation`（含 `app`、`messages`、`title` 等）。
   - 路由：`AgentRouterService` + 数据库配置 `ai_agent_route*` + `airag_app` 提示词；当前已有 `flood_report_agent` / `report_status` / `survey_data_agent` / `kb_agent` / `open_page` / `llm_chat` 路由。
   - 报告能力现状：`flood_report_agent` 只通过 `GeneralAgentTools.generate_flood_report` 返回 `{action:"report",lybm,lymc,message}`，前端 `agent-action` → `reportHandoff` 跳工作台重新交办，并非在同一个对话内执行。
   - SSE：JSON EventData 事件（`INIT_REQUEST_ID/MESSAGE/THINKING/TOOL_EXEC_BEFORE/TOOL_EXEC_DONE/CLARIFY/MESSAGE_END/ERROR`）。

2. **山洪报告工作台里的 AI 对话窗口**（待移除/融合）
   - 前端：`ShReportAssistant.vue` + `ShChatFloat.vue` + `AgentChat.vue` + `useReportSession.ts` + `SessionSide.vue` + `ReportToolbar.vue` + `ChapterPanel.vue` + `GraphFloat.vue` + `OutlineConfirm.vue`。
   - 后端：`ShReportAgentController`（`/sh/report/agent/*`）→ `ShReportAgentService`。
   - 会话：
     - Redis 上下文 `ShReportSessionStore`：`shreport:conv:{conversationId}`，含 `batchNo/lybm/lymc/wsmc/history/pendingAction/outline/modelId/thought/cancelled/runId`；
     - PG 持久化 `sh_report_agent_session`（`ShReportAgentSessionService`）+ 前端 localStorage 合并（`useReportSession.ts`/`sessionMerge.ts`/`SessionSide.vue`）。
   - 意图解析：`ShReportAgentService.parseIntent` 独立提示词（`airag_app` 104）；普通问答提示词（`airag_app` 105）；生成/大纲/导出等都封装在 `ShReportAgentService` 内，强依赖自己的 `LiveChat` SSE 生命周期。
   - SSE：命名事件 `text/delta/thinking/refresh/watershed/choose/progress/outline/download/kb_sources/usage/graph/error/done`。
   - 能力：生成整份/单章、大纲两阶段确认、进度查询、Word 导出、流域搜索/点选、资料上传（文件/文件夹）、模型/思考深度切换、Token 用量、流水线 graph 事件、PG 多窗口历史同步。

### 1.2 现状问题

- 两个对话窗口：通用 AI 对话框只能做“交办跳转”，报告工作台里另开一个 `ShChatFloat`，上下文、历史、输入都不统一。
- 两套意图解析：通用路由 LLM（提示词 108）和报告意图解析（提示词 104）各算一次，逻辑可能冲突。
- 两套会话存储/两套历史：通用 Redis `ChatConversation` vs 报告 PG + localStorage 合并。
- 两套 SSE 协议/两套前端聊天渲染，报告进度、大纲、流域点选、导出等只能在工作台对话里完成。
- 报告工作台实际上只需要章节审核、资料管理、流水线等业务面板，不需要维护第二套聊天系统。

### 1.3 目标

1. **一个对话窗口**：通用 AI 对话框（悬浮窗 + `/dashboard/ai`）是全局唯一对话入口；报告工作台没有自己的聊天窗口，工具栏按钮打开的是同一个通用 AI 对话框。
2. **一个后端对话入口**：`/airag/chat/send` 承载普通问答、工具调用和报告生成/修改/大纲/状态/导出等；报告助手作为路由目标执行器融入路由漏斗。
3. **一份统一会话存储（Redis）**：参考 `ShReportSessionStore` 的设计，统一保存聊天消息历史、报告上下文、模型/思考模式、用量等；会话列表/历史面板只有一个。
4. **报告生成后跳转工作台**：发起报告生成/修改/大纲确认后自动跳转工作台查看章节与审核；生成任务在后台继续，聊天/进度事件与工作台面板同步。
5. **资料上传独立成 Agent 工具**：不迁移上传 UI 到统一对话框，保留工作台资料面板，同时提供路由可调用的资料 Agent 工具。
6. **思考模式进入通用对话框**：通用对话框支持 `off/standard/deep` 思考深度，通用问答与报告生成共用。
7. **兼容与渐进切换**：旧接口、旧数据、旧提示词在过渡期保留兼容，开关可回退。

### 1.4 非目标

- 不重写报告章节生成流水线、质检、图谱数据结构与并发控制；
- 不改变 MCP 调查数据只读校验、报告导出/权限控制；
- 不把资料上传 UI 塞进聊天输入框；
- 本轮不实现多智能体并行编排。

---

## 2. 目标架构

```text
┌───────────────────────────────────────────────────────────┐
│                唯一对话窗口：通用 AI 对话框                    │
│  AiAssistantFloat（全局悬浮窗） / /dashboard/ai 页面         │
│  chat.vue + chatMessage.vue（含报告进度/大纲/流域/思考模式）    │
│  工作台顶部“AI 对话”按钮 -> 打开同一个全局通用 AI 对话框        │
└───────────────────────────┬───────────────────────────────┘
                            │ POST /airag/chat/send （conversationId 统一）
                            ▼
┌───────────────────────────────────────────────────────────┐
│ AiragChatServiceImpl                                       │
│  · 统一会话上下文（Redis UnifiedChatSessionStore）           │
│  · AgentRouterService（规则/语义/决策/LLM 路由）             │
│  · 工具收窄 RouteChatScope / 路由执行器分发                  │
└───────────┬───────────────────────────────┬───────────────┘
            │ flood_report_agent / report_* │ 普通工具/LLM
            ▼                               ▼
┌───────────────────────────┐      ┌──────────────────────────┐
│ ShReportRouteExecutor      │      │ 现有 LLM 工具循环          │
│  · 流域确认/绑定、大纲、生成 │      │ open_page / MCP / KB /   │
│  · 进度/导出/资料 Agent工具  │      │ 普通问答 / 澄清            │
└───────────┬───────────────┘      └──────────────────────────┘
            │ 调用域服务
            ▼
┌───────────────────────────┐      ┌──────────────────────────┐
│ 报告域服务（复用现有实现）     │      │ 报告工作台（仅业务面板）      │
│ ShReportGenerateService    │◄────►│ 章节审核 / 流域资料 / 流水线  │
│ ShReportOutlineService     │ 统一  │ ReportToolbar / ChapterPanel│
│ ShReportMaterialService    │ 会话  │ GraphFloat / OutlineConfirm  │
│ ShReportKnowledgeService   │ 事件  └──────────────────────────┘
│ ShReportAgentSessionService│
│ Redis UnifiedChatSession   │
└───────────────────────────┘
```

关键变化：
- 唯一对话窗口 = 通用 AI 对话框，且全局唯一实例（工作台不再有 `ShChatFloat`）；
- 唯一后端入口 = `/airag/chat/send`，报告作为路由目标执行；
- 唯一会话存储 = Redis 统一会话（参考报告助手 `ShReportSessionStore` 设计，扩展通用对话）；
- 报告工作台只保留章节、资料、流水线等业务面板，按 `conversationId` 读取同一份报告上下文；
- 报告生成动作触发后由前端统一 `agent-action`/路由事件跳转工作台（同一会话，不重新交办）。

---

## 3. 详细设计

### 3.1 统一 Redis 会话存储（核心改造）

#### 3.1.1 参考设计
报告助手现有 `ShReportSessionStore` 的优点是：以 `conversationId` 为键、单个 JSON 保存会话上下文、支持 TTL、内存降级、`runId/cancelled` 控制。将其扩展为通用对话的统一会话存储，替代当前通用 `ChatConversation` 简单聊天记录 + 报告 PG/localStorage 双存储。

#### 3.1.2 数据结构建议

新增 `UnifiedChatSessionStore`（放置于 `org.jeecg.modules.airag.app.service` 或 `common` 层，供通用对话与报告模块共用）：

Redis Key：
- 会话主数据：`airag:chat:session:{userId}:{conversationId}`（String，JSON）
- 用户会话列表索引：`airag:chat:index:{userId}`（ZSet，score=updateTime，member=conversationId）
- 兼容旧 Key：`airag:chat:{username}[:{sessionType}]:{conversationId}` 在迁移期可读

JSON 结构示意：

```json
{
  "conversationId": "统一会话ID",
  "userId": "admin",
  "appId": "2099990000000000103",
  "title": "帮我生成大崖沟流域的报告",
  "createTime": 1797690000000,
  "updateTime": 1797690000000,
  "runId": 3,
  "cancelled": false,
  "thoughtLevel": "standard",
  "modelId": "",
  "usage": { "calls": 0, "inputTokens": 0, "outputTokens": 0, "totalTokens": 0 },
  "messages": [
    { "id": "...", "role": "user", "content": "...", "time": 1797690000000 },
    { "id": "...", "role": "assistant", "content": "...", "time": 1797690000001, "thinking": "...", "sources": [] },
    { "id": "...", "role": "tool", "name": "shreport_query_data", "input": "...", "output": "...", "time": 1797690000002 }
  ],
  "reportContext": {
    "batchNo": "B1797690000000",
    "lybm": "WFD1630W00000000",
    "lymc": "大崖沟流域",
    "wsmc": "大崖沟",
    "pendingAction": null,
    "outline": null,
    "materialSummary": []
  },
  "reportFlags": {
    "hasReport": true,
    "lastReportAction": "generate",
    "lastRouteCode": "flood_report_agent"
  }
}
```

- TTL：配置化，参考报告助手 7 天；建议 `airag.chat.session-ttl-days: 7`（或配置为不过期由部署决定），更新会话时续期；
- 进程内 `ConcurrentHashMap` 降级（同 `ShReportSessionStore` 风格）；
- 并发控制：`runId`/`cancelled` 保留，新一轮对话 `beginRun` 清 `cancelled`，停止接口设置 `cancelled=true` 并联动报告生成取消；
- 会话列表、消息查询、删除直接从 Redis 统一存储读取，不再合并本地 localStorage 与 PG。

#### 3.1.3 通用对话改造点（`AiragChatServiceImpl`）

- `getConversations` / `getMessages` / `clearMessage` / `deleteConversation` / `updateConversationTitle` / `createConversation` / `saveConversation` / `collateMessage` / `appendMessage` 全部改为 `UnifiedChatSessionStore`：
  - 保留现有 HTTP 接口与响应结构（前端兼容）；
  - 消息列表格式统一为 `{id, role, content, time, thinking, sources, tool 信息}`（兼容旧 `MessageHistory` 转换）；
  - 原先按 `topicId` 分叉的消息逻辑合并为单会话消息流；历史 `topicId` 可保留在消息中但不再作为主索引；
  - `ChatConversation` 可作为内部/兼容 DTO，逐步由 `UnifiedChatSession` 替代。
- 旧通用会话迁移：读取旧 `airag:chat:{username}:{conversationId}` JSON，转换为统一结构（首次读取或启动/管理接口一次性迁移），保留原 `conversationId`，保证旧历史可见；
- 消息写入改为统一会话 JSON 更新（原子性/锁使用 Redis 事务或按会话串行化），避免流式过程中反复整对象读写造成覆盖（可在轮次结束后落库，流式期间保留内存态/临时缓存）。

#### 3.1.4 报告历史迁移与下线 PG/localStorage 主存储

- 新会话只写统一 Redis 会话；报告上下文 `reportContext` 写在同一会话对象中，不再单独维护 `shreport:conv:{conversationId}` 的另一套结构（或保留兼容读写适配器指向同一 Redis JSON）；
- 一次性迁移旧报告会话：
  - 读取 PostgreSQL `sh_report_agent_session` 全部会话（按 `user_id` 映射到统一 `userId`），把 `messages` 转换为统一消息格式，连同 `batchNo/lybm/lymc/title/updateTime` 写入 `UnifiedChatSessionStore`；
  - 迁移幂等（按 conversationId/ message id 去重），失败可重跑；旧表保留备份一个版本；
  - 迁移后前端历史列表展示统一会话，不再显示两套历史侧栏；
- 前端移除/停用：
  - `useReportSession.ts` 中的 localStorage 会话同步/合并逻辑（`sessionMerge.ts`、`SessionSide.vue`、`shreport_agent_sessions__*` 存储键）；
  - `ShReportAgentSessionService` 不再作为主写入方（旧接口可保留兼容读取/旧写入转换，稳定后下线）；
  - `sh_report_agent_session` 的 tombstone/localStorage 多窗口合并逻辑不再需要，统一由 Redis 会话管理负责；若仍保留多标签页同步，可用 Redis 服务端的统一会话 + 前端刷新/轮询实现。
- 旧会话 `conversationId` 被统一后，旧 `/sh/report/agent/context?conversationId=` 从统一会话的 `reportContext` 读取/映射，旧 `/sh/report/agent/sessions*` 可转为统一会话列表的兼容适配器。

### 3.2 统一路由与报告执行器

#### 3.2.1 路由目录调整（数据库配置 + Flyway）

`ai_agent_route` 中 `flood_report_agent` 升级为完整报告动作路由：

| 配置项 | 内容 |
|---|---|
| `action` 枚举 | `generate / modify / outline / confirm_outline / status / export / bind_watershed`（`kb` 路由继续由 `kb_agent` 负责） |
| 参数 | `action`、`watershed`、`chapterNo`、`requirement`、`outline`、`chapterNos`、`batchNo` |
| `examples` | 补充“先出一份大纲”“确认大纲”“导出 Word”“第 3 章重新生成”“查看进度”等 |
| `required_permission` | 保持 `/super/airag/shreport/ShReportAssistant`（同时校验报告生成/导出工具权限） |
| 资料上传 | 独立路由/工具 `report_material`（见 3.5），不混入 `flood_report_agent` 主流程 |

路由决策唯一化：
- 通用路由层（规则/语义/决策/LLM）负责决定进入 `flood_report_agent` 并抽取动作/参数；
- 统一入口不再调用 `ShReportAgentService.parseIntent`；旧 `/sh/report/agent/chat/send` 兼容路径保留旧解析；
- LLM 路由上下文增加 `reportContext`（来自统一会话 `reportContext`）：`batchNo/lybm/lymc/wsmc/pendingAction/outlinePending/lastReportAction/lastRouteCode`，用于“那大崖沟呢”“刚才那份报告好了吗”“改一下第 5 章”等指代消解；
- 报告动作参数不足（如 generate 未给流域）走统一澄清/流域选项事件（复用 `CLARIFY` 或 `REPORT_CHOICES`，选项携带 `lybm/lymc`），点击后按 `bind_watershed` 继续。

#### 3.2.2 `ShReportRouteExecutor`

新增报告路由执行器，调用现有报告域服务并产生统一事件：

| 动作 | 执行内容 | 参数/上下文 | 事件输出 |
|---|---|---|---|
| `generate` | `ShReportGenerateService.generateAll`（先确保流域绑定/批次号） | `watershed` 或上下文 `lybm/lymc`；`requirement` | 进入长任务：`REPORT_PROGRESS/REPORT_GRAPH/REPORT_REFRESH/MESSAGE/MESSAGE_END` |
| `modify` | `ShReportGenerateService.generateChapter` | `watershed`, `chapterNo(1-7)`, `requirement` | 同单章进度 |
| `outline` | `ShReportOutlineService.buildOutline` | `watershed`, `requirement` | `REPORT_OUTLINE` + 保存 `pendingAction` |
| `confirm_outline` | 读取 `pendingAction`/`outline` 后执行 generate | `outline`、`requirements` | 生成事件 |
| `status` | `ShReportGenerateService.listChapters` + 状态汇总 | `batchNo/lybm` 或上下文 | `MESSAGE`、`REPORT_REFRESH` |
| `export` | `ReportWordBuilder.selectExportChapters` | `batchNo/lybm/chapterNos` | `REPORT_DOWNLOAD`、`REPORT_REFRESH` |
| `bind_watershed` | 写入统一会话 `reportContext`；如有 `pendingAction` 继续执行 | 流域选项/名称 | 确认消息 + 续走动作 |
| `report_material`（独立工具/路由） | 见 3.5 | 资料操作参数 | 工具结果/消息 |

`ShReportAgentService` 解耦：
- 抽离 `ReportEventSink` 接口（`text/delta/thinking/progress/graph/outline/watershed/choose/refresh/download/kb_sources/usage/error/done`）；
- 生成、大纲、确认大纲、导出、状态、流域绑定逻辑改为域服务方法（接收 `ReportEventSink`）；
- 旧 `/sh/report/agent/*` 控制器使用 `SseReportEventSink` 适配旧命名 SSE，保证兼容；
- 新执行器使用统一事件 sink，转换到通用 JSON EventData SSE（见 3.3）。

#### 3.2.3 长任务 SSE 生命周期

报告生成可能持续数分钟，需与通用 SSE 融合：
- `AiragChatServiceImpl` 路由执行器分支中允许执行器接管 SSE：
  - 发送 `INIT_REQUEST_ID` 后由执行器发送进度/文本/结束事件；
  - 生成期间发送心跳保活（参考 `ShReportAgentService.startHeartbeat`）；
  - 生成结束发送 `MESSAGE_END` 并清理 emitter；
  - `/airag/chat/stop/{requestId}` 联动 `ShReportGenerateService.cancelGenerating` 与 `ShReportSessionStore.cancelled`；
- 事件进入统一 SSE 历史缓存（`AiragLocalCache.CACHE_TYPE_SSE_HISTORY_MSG`），支持 `/airag/chat/receive/{requestId}` 断线重放；
- 生成在后台线程执行（`ShReportGenerateService` 既有异步并发控制），页面跳转/对话框收起不会中断生成；跳转后工作台通过 `conversationId` 读取上下文并刷新章节。

### 3.3 统一 SSE 协议

沿用 `/airag/chat/send` 的 JSON EventData 外壳，新增报告事件类型并统一映射：

| 旧报告事件 | 统一事件 | data | 前端用途 |
|---|---|---|---|
| `text` / `delta` | `MESSAGE` | `{message}` | 文本/流式回答（报告回答片段与 token 统一渲染，必要时按 `segment` 分段） |
| `thinking` | `THINKING` / `THINKING_END` | `{message}` | 思考过程折叠块 |
| `progress` | `REPORT_PROGRESS` | `{chapterNo,status,message,batchNo}` | 章节进度行/执行过程折叠卡片 |
| `graph` | `REPORT_GRAPH` | graph JSON | 工作台 `GraphFloat` 通过统一事件总线消费 |
| `outline` | `REPORT_OUTLINE` | `{outline,lymc,batchNo}` | 对话框大纲确认卡片（或工作台 OutlineConfirm 弹窗） |
| `watershed` | `REPORT_WATERSHED` | `{lybm,lymc,batchNo}` | 更新统一会话报告上下文/工具条 |
| `choose` | `CLARIFY`（或 `REPORT_CHOICES`） | `{question, options:[{code,label,routeCode,args}]}` | 可点选流域/选项（复用澄清按钮） |
| `refresh` | `REPORT_REFRESH` | `{batchNo}` | 工作台/对话框刷新章节 |
| `download` | `REPORT_DOWNLOAD` | `{batchNo,lybm,chapterNos}` | 触发 Word 下载 |
| `kb_sources` | `REPORT_KB_SOURCES`（或回答元数据 `sources`） | `{sources}` | 回答下方展示一期成果来源 |
| `usage` | `USAGE` | usage 快照 | 通用对话框 Token 用量统计 |
| `error` | `ERROR` / `FLOW_ERROR` | `{message}` | 错误气泡 |
| `done` | `MESSAGE_END` | `{usage?}` | 结束本轮/清理 loading |
| 报告跳转 | `AGENT_ACTION`（新增）或工具返回动作 | `{type:"report", path:"/super/airag/shreport/ShReportAssistant", lybm,lymc,batchNo,conversationId}` | 通用对话框触发跳转工作台 |

跳转工作台协议：
- 发起 `generate/modify`（以及确认大纲后生成）时，后端/执行器通过 `AGENT_ACTION`（或现有 `TOOL_EXEC_DONE` 输出）让前端执行 `runAgentAction` 跳转工作台；
- 跳转携带当前 `conversationId` 与 `batchNo/lybm/lymc`，工作台直接绑定该会话上下文，**不再新建会话、不再发 handoff 指令**；
- 纯 `status/export/chat/data` 不触发跳转；`export` 是否跳转按产品可配置，默认留在当前页触发下载；
- 若用户在工作台页面发起生成，已在该页面则无需跳转，直接刷新章节/流水线；
- 生成中全局通用 AI 对话框可收起，后台 SSE 继续；工作台面板通过 `useReportContext`/轮询章节接口同步进度；用户可在工作台顶部重新打开同一个通用 AI 对话框查看/继续同一会话。

### 3.4 前端统一改造

#### 3.4.1 唯一对话窗口
- 通用 AI 对话框组件：`AiAssistantFloat.vue` + `AiChat.vue` + `chat.vue`/`chatMessage.vue` 是唯一聊天实现；`/dashboard/ai` 复用同一 `AiChat`。
- 工作台改造：
  - 删除 `ShReportAssistant.vue` 中 `<ShChatFloat>` 与 `ShChatFloat.vue`、`AgentChat.vue`、`SessionSide.vue` 的聊天功能；
  - `ReportToolbar` 的“AI 对话”按钮改为打开/聚焦全局 `AiAssistantFloat`（同一全局实例/同一 `conversationId`）；如果全局浮窗在该页面不可用，可跳转 `/dashboard/ai` 或打开同一 `AiChat` 页面，不新建第二套会话；
  - 移除 `reportHandoff.ts` 的交办发送逻辑（或降级为兼容旧入口的跳转提醒）；
  - 保留工作台 `ChapterPanel`、`ReportToolbar`、`GraphFloat`、`OutlineConfirm`（或把大纲确认卡片并入对话框，见下）。

#### 3.4.2 通用对话框补齐的报告 UI
从 `AgentChat.vue` 迁移并合并到 `chat.vue`/`chatMessage.vue`：
- 章节进度消息折叠卡片（`__progress`/`REPORT_PROGRESS`）；
- 大纲展示与确认：对话框内渲染 `REPORT_OUTLINE` 卡片，用户点击确认后发送结构化动作（推荐），同时兼容工作台 `OutlineConfirm` 弹窗触发同一确认动作；
- 流域候选点选：复用通用 `CLARIFY` 选项按钮（带 `lybm/lymc/batchNo`），点击发送结构回执（如 `确认路由：flood_report_agent` + `args`，或专用事件回执）；
- Word 下载：处理 `REPORT_DOWNLOAD` 调用现有下载接口；
- 知识库来源：`REPORT_KB_SOURCES` 展示；
- 思考模式：新增“模型 + 思考深度”面板/选择器（`关闭/标准/深度`），见 3.6；
- 报告进度/流水线数据：对话框更新自身进度卡片，同时写入共享报告上下文/事件总线供工作台面板刷新；
- 不再在对话框输入框提供报告资料上传入口（保留通用图片/文件上传语义，资料上传走工作台或 Agent 工具）。

#### 3.4.3 报告工作台面板联动
- 抽离 `useReportSession` 中与本地缓存/PG 同步无关的报告上下文为 `useReportContext(conversationId)`（或改造现有 store）：
  - 当前会话 ID 从统一通用对话 store 获取（全局 `useChatSession`/统一会话 API）；
  - 页面打开/切换会话时调用兼容上下文接口（`/sh/report/agent/context?conversationId=...` 或新统一接口）恢复 `batchNo/lybm/lymc/chapters/usage`；
  - 监听统一对话派发的报告事件（`REPORT_PROGRESS/REPORT_GRAPH/REPORT_REFRESH/REPORT_WATERSHED/REPORT_OUTLINE`）更新 `ChapterPanel`、`GraphFloat`、`ReportToolbar`；
  - 生成期间保持现有章节轮询/刷新机制，避免依赖当前聊天页面是否在前台；
- 大纲确认：工作台保留 `OutlineConfirm` 兼容弹窗；若用户不在工作台（仍在通用对话框），对话框内的 `REPORT_OUTLINE` 卡片可直接确认，发送动作回到统一对话执行；
- 工作台顶部仍展示绑定流域/批次/进度/导出入口，数据来自统一会话报告上下文。

#### 3.4.4 历史会话统一
- 通用对话框（悬浮窗/`/dashboard/ai`）与工作台均只调用统一会话接口：
  - `/airag/chat/conversations` 返回统一会话列表（含普通对话、报告对话；可带 `hasReport/reportBatchNo` 标识）；
  - 工作台不再有 `SessionSide` 和 localStorage 会话列表；
  - 旧报告历史迁移到统一列表后可直接打开并恢复报告上下文（章节面板据此加载）。
- 前端移除 `useReportSession.ts` 中 localStorage 会话持久化/合并、`sessionMerge.ts`、`SessionSide.vue`（下线/清理）。

### 3.5 资料上传作为专门的 Agent 工具

- **不迁入统一对话框 UI**：通用对话框输入区不新增报告资料文件夹上传；工作台「流域资料」面板继续负责上传/管理/解析预览；
- **后端提供独立 Agent 工具/路由**：
  - 在 `ai_agent_route` 增加 `report_material`（或放入 `GeneralAgentTools`/专用工具类，由工具目录暴露），工具能力建议：`list`（列出流域/批次资料及解析状态）、`upload`（接收已上传文件路径/元数据）、`delete`、`reparse`；参数 schema 包含 `action`、`watershed`、`batchNo`、`filePath` 等；权限沿用报告菜单权限；
  - 工作台资料面板与 Agent 工具共用 `ShReportMaterialService`；
  - 路由提示词与通用智能体系统提示补充“资料上传/查看资料状态可走 report_material 工具”，但文件选择/文件夹上传仍由工作台面板或专门入口完成，不在聊天框硬塞文件选择器；
  - 后续阶段如需表单式上传，再在上层包一个“打开资料面板”的页面动作（`AGENT_ACTION` navigate/资料面板），本轮不做。

### 3.6 思考模式进入通用对话框

- 通用对话框新增思考模式选择（参考 `AgentChat.vue` 的模型+思考深度面板/芯片）：
  - 选项：`off`（关闭，默认）、`standard`（标准思考：透传思考过程/`returnThinking`）、`deep`（深度思考：标准能力 + 深度推理引导）；
  - 位置：通用 `chat.vue` 输入区模型选择旁（`AiAssistantFloat` 与 `/dashboard/ai` 共用）；
  - 传入后端：`ChatSendParams` 增加 `thoughtLevel`（可选，兼容旧字段 `enableThink`；旧客户端传 `enableThink=true` 可映射为 `standard`）；
  - 后端处理：
    - `AiragChatServiceImpl` 解析 `thoughtLevel`，写入统一会话上下文；普通 LLM 对话映射到 `AIChatParams.returnThinking/sendThinking`，必要时使用深度思考系统提示（提示词配置化，沿用报告助手 deep 的思路/放入 `airag_app` 配置，不写死 Java 常量）；
    - 报告生成路由执行时把 `thoughtLevel` 写入 `reportContext`，`ShReportGenerateService`/章节生成复用最新思考深度参数（`modelVariantService`/`AIChatParams` 现有支持）；
    - 会话级持久化：切换会话恢复该会话的思考模式；
  - 现有通用对话框“深度思考”开关与报告助手的 `off/standard/deep` 统一为上述三档，避免两套 UI/参数并存。

### 3.7 兼容与下线

- 兼容层（阶段 1-3）：
  - 旧 `/sh/report/agent/*` 端点保留，委托新报告域服务；旧 SSE 命名事件由 `SseReportEventSink` 适配；
  - 旧报告 PG 表 `sh_report_agent_session` 在历史迁移完成后保留只读/备份一个版本，不再被新链路写入；
  - 旧 `airag_app` 提示词 104/105 仅旧接口使用；统一入口稳定后废弃 104（报告意图解析）、105 可按需保留/合并；
  - 旧 `GeneralAgentTools.generate_flood_report` / `get_flood_report_status` / `reportHandoff` 在过渡期保留兼容，稳定后移除或改薄。
- 开关：`airag.chat.unified-report`（或前端/后端配置）支持新旧切换，出问题时可回退旧工作台对话；
- 数据库迁移：后续 Flyway 版本更新 `ai_agent_route`（flood_report_agent 动作参数/示例、report_material 工具路由、权限）、`airag_app` 提示词；历史会话迁移放后端幂等任务/管理接口，不直接放在 Flyway 中跨库执行。

---

## 4. 分阶段实施计划

### 阶段 0：方案冻结（约 0.5 天）
- 确认 Redis 会话 TTL/容量策略（默认参考报告助手 7 天，可配置）；
- 确认工作台顶部“AI 对话”按钮行为：打开全局通用 AI 对话框（不新建窗口/会话）；
- 确认资料 Agent 工具的能力范围（首期 `list/upload/delete/reparse` 哪些暴露给路由）；
- 确认大纲确认交互（对话框内卡片优先，保留工作台弹窗）。

### 阶段 1：统一 Redis 会话存储与通用对话改造（约 2-3 天）
1. 新增 `UnifiedChatSessionStore`（参考 `ShReportSessionStore`：JSON 会话、用户索引、TTL、内存降级、runId/cancelled）；
2. 改造 `AiragChatServiceImpl` 所有会话读写/列表/消息/删除/清空/标题/重连缓存逻辑使用统一 store，保留 HTTP API 形状；
3. 合并报告上下文：`reportContext` 放入统一会话，兼容旧 `/sh/report/agent/context` 读取；
4. 旧通用会话读取兼容/迁移；旧报告 PG 会话提供幂等导入到统一 Redis 会话的工具/接口；
5. 单测：会话读写并发、TTL、删除、旧格式兼容、历史导入幂等。

### 阶段 2：报告域服务解耦与统一路由执行器（约 2-3 天）
1. `ShReportAgentService` 抽 `ReportEventSink`/域动作方法，保持旧 `/sh/report/agent/*` facade；
2. 新增 `ShReportRouteExecutor`，接入 `AiragChatServiceImpl` 路由分发，实现 `generate/modify/outline/confirm_outline/status/export/bind_watershed`；
3. 统一 SSE 事件扩展（`REPORT_PROGRESS/REPORT_GRAPH/REPORT_OUTLINE/REPORT_WATERSHED/REPORT_REFRESH/REPORT_DOWNLOAD/REPORT_KB_SOURCES/USAGE/AGENT_ACTION`）及重放/心跳/停止取消；
4. 路由上下文注入 `reportContext`；更新数据库路由 schema/提示词（Flyway）；
5. 新增资料 Agent 工具/路由 `report_material` 接入现有 `ShReportMaterialService`；
6. 单测/集成测试：各动作执行、长任务事件、取消、权限、旧接口回归。

### 阶段 3：前端统一对话框与工作台接入（约 3-4 天）
1. 通用对话框新增思考模式选择（三档）与 `ChatSendParams.thoughtLevel` 透传、会话恢复；
2. `chat.vue`/`chatMessage.vue` 增加报告事件渲染：进度折叠卡片、大纲确认、流域选项、下载、KB 来源、报告动作跳转 `AGENT_ACTION`；
3. 跳转工作台：`agentAction` 增加 report 动作携带 `conversationId/batchNo/lybm/lymc`，`runAgentAction` 跳转工作台；全局悬浮窗隐藏但保持后台会话；
4. 工作台移除 `ShChatFloat/AgentChat/SessionSide`；`useReportSession` 改造为共享报告上下文（按统一会话 ID/事件总线驱动章节/流水线/工具栏）；
5. 历史列表统一：移除 localStorage 合并，工作台只展示统一会话列表；旧历史迁移后可见；
6. 资料上传保持工作台面板，接通 `report_material` 工具。

### 阶段 4：清理、迁移与回归（约 1-2 天）
1. 执行旧报告历史迁移（如尚未在阶段 1 完成），校验会话总数/消息完整性；
2. 清理旧组件/旧 handoff/旧提示词/旧 PG 写入逻辑（保留兼容开关/版本备份）；
3. 回归测试清单（见第 5 节），更新 README/设计文档；
4. 灰度开启 unified-report 开关，准备回滚方案。

**预估总工作量：约 8-12 人日（不含大量历史数据迁移运维时间）。**

---

## 5. 测试与验收

### 5.1 功能验收
1. **唯一对话框**：打开工作台顶部“AI 对话”/全局悬浮窗/`/dashboard/ai` 都是同一个通用 AI 对话框；工作台不存在独立聊天窗口，历史列表只有一套会话；
2. **报告生成**：通用 AI 对话框说“帮我生成大崖沟流域的整份报告” → 流域确认（如需要）→ 自动跳转工作台展示章节进度/流水线/审核面板；同一会话可在工作台重新打开通用对话框继续追问；
3. **大纲**：“先出一份大崖沟的报告大纲” → 对话框展示大纲 → 确认后跳转工作台并生成；
4. **修改章节**：“修改第三章：表格再细化” → 按上下文/指定流域执行并跳转工作台刷新章节；
5. **进度/导出/数据**：“报告生成好了吗”返回章节状态；“导出 Word”触发下载；“吕家河有多少个隐患点”走 MCP；“大崖沟一期成果摘要”走知识库；“什么是山洪危险区”普通回答；
6. **思考模式**：通用对话框切换 `关闭/标准/深度`，普通问答和报告生成均按所选模式生效，重启/切换会话后保留；
7. **资料工具**：资料上传/管理仍在工作台面板；Agent 工具可被路由调用完成资料清单/解析状态查询等；
8. **统一 Redis 会话**：历史对话（含旧报告历史迁移会话）在统一列表可打开、截断/重启服务后（TTL 内）可恢复；删除/重命名/清空生效；旧 `/sh/report/agent/*` 兼容接口在开关关闭时可用。

### 5.2 回归
- 现有路由单测、MCP 数据只读校验、报告生成/质检/并发控制/导出；
- 权限：无报告菜单权限不能调用报告动作/资料工具；知识库/MCP 权限校验保留；
- 长任务：生成数分钟 SSE 不断流、刷新/切页/重连可恢复、停止按钮能终止生成；
- 多会话/多标签：同一会话不重复保存/重复显示；历史列表分页正常。

---

## 6. 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 报告生成长任务与通用 SSE 生命周期不一致 | 提前结束/进度丢失 | 路由执行器接管 SSE；心跳、缓存重放、停止取消联动；生成由后台线程独立执行 |
| Redis 统一会话内存/TTL/淘汰 | 历史丢失或内存增长 | 会话 TTL 配置化；限制单会话消息上限/摘要截断；监控 Redis 内存；旧 PG 表保留备份 |
| 历史合并（PG + 旧通用 Redis）迁移复杂 | 重复/缺消息 | 幂等迁移脚本按 conversationId/message id 去重；保留旧数据只读备份与回滚开关 |
| 前端两套聊天能力（进度/大纲/流域/下载/思考/资料）迁移遗漏 | 功能回退 | 按 3.4/3.6 清单逐项验收；保留旧工作台会话开关一个版本 |
| 跳转工作台导致对话流中断/第二窗口复活 | 体验/重复 | 跳转只切页面不新建会话；全局对话框隐藏不销毁；工作台按 conversationId 拉上下文；移除 handoff 重发 |
| 双意图解析重复调用 | 成本/冲突 | 统一入口只走通用路由；旧报告意图仅旧接口使用，稳定后下线 |
| 资料上传未进对话框 | 用户找不到入口 | 工作台资料面板保留且在工具栏/路由工具中可引导；提示词引导用户到资料面板 |

---

## 7. 待确认的小项

1. 统一 Redis 会话的 TTL 值（建议默认 7 天，与报告助手一致；如需要永久历史可配置不过期或另加持久化备份）。
2. 旧 `sh_report_agent_session` 迁移完成后是否保留只读备份表一个版本（建议保留 1 个版本）。
3. 资料 Agent 工具首期暴露哪些动作给路由（建议 `list/upload/delete/reparse` 全部可配，默认只开放 `list` + 引导到工作台上传）。