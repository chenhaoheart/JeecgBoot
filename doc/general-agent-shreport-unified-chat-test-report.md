# 通用智能体与山洪报告助手对话融合改造 — 测试报告

> 测试对象：`general-agent-shreport-unified-chat-plan.md`（V1.1）所列 8 项改造要求
> 测试版本：develop 分支 HEAD `7784f5f4`（阶段1~4 + 深度思考注入 5 个提交）
> 测试日期：2026-12-20
> 测试方式：浏览器端到端实测 + 静态代码核查 + 单元/集成测试
> 环境：前端 `http://127.0.0.1:3100`（Vite dev），后端 `http://127.0.0.1:8080`（Java），MySQL/PostgreSQL/Redis 本地实例；登录账号 admin

---

## 一、总体结论

| 维度 | 结果 |
|---|---|
| 计划 8 项改造的落地情况 | **8/8 已在代码层实现**（静态核查 + 浏览器实测交叉验证） |
| 核心对话链路实测 | **通过**：普通问答、报告进度、大纲确认、生成启动、工作台联动均可用 |
| 统一 SSE 协议 | **通过**：实际抓包事件序列与方案一致 |
| 后端单元测试 | **63/63 通过**（airag 模块全量） |
| 前端单元测试 | **19/20 通过**（1 例与改造无关的 GraphFloat 拖拽断言失败） |
| 阻断性缺陷 | 发现 1 个前端运行期错误（`sessionMeta is not defined`）——**已修复并复测通过**（2026-12-20，见 P1） |
| 遗留风险 | 报告上下文 dual-write、执行器主流程测试覆盖偏薄 |

**综合判定：改造主体已完成并可运行。初次测试发现的 1 个前端运行期缺陷（P1，`sessionMeta` 漏声明）已于 2026-12-20 修复并复测通过；仍存在若干测试/架构遗留项（P2/P3/P4），建议按优先级后续处理。**

---

## 二、浏览器端到端实测结果（核心链路）

| # | 测试项 | 操作 | 实测结果 | 判定 |
|---|---|---|---|---|
| E1 | 全局唯一对话框入口 | 点击顶栏 AI 图标 | 打开 `AiAssistantFloat` 浮窗，内部渲染通用 `AiChat`→`chat.vue`（历史对话/联网搜索/图像生成/思考模式/模型选择齐全） | ✅ 通过 |
| E2 | 工作台「AI 对话」复用同一浮窗 | 打开 `/super/airag/shreport/ShReportAssistant`，点「AI 对话」 | 打开的仍是同一个全局 AI 助手浮窗，会话历史、消息、思考模式与首页一致；工作台内无第二套聊天窗口 | ✅ 通过 |
| E3 | 思考模式三档 | 展开思考模式下拉 | 显示 `off/standard/deep`（关闭思考/标准思考/深度思考）三档，与方案 §3.6 一致 | ✅ 通过 |
| E4 | 普通问答 | 输入「什么是山洪危险区？请用一句话回答」 | 经 `/airag/chat/send` SSE 流式返回正确领域回答，显示 1842 tokens 用量 | ✅ 通过 |
| E5 | 统一历史会话列表 | 点「历史对话」 | 单个列表混合展示普通问答与报告会话（如「生成吕家河的小流域报告」「查看当前报告进度」），无 localStorage 双列表 | ✅ 通过 |
| E6 | 报告进度查询（status 路由） | 输入「当前报告生成进度怎么样了？」 | 统一对话框内返回 7 章状态表格（吕家河坑底，批次 B1797421070217）并提示打开工作台 | ✅ 通过 |
| E7 | 大纲生成（outline 路由） | 输入「先出一份吕家河的报告大纲」 | 弹出「报告大纲确认（两阶段生成）」窗口，7 章小节勾选框 + 额外要求输入 + 「确认大纲并生成」按钮；自动绑定流域 WDC1400H00000000 | ✅ 通过 |
| E8 | 大纲确认启动生成 | 点「确认大纲并生成」 | 工作台侧同步更新：章节审核 0→6、报告进度「生成中 6」、流水线图运行中、章节卡片逐章推进（1 待审核 / 5 生成中）；生成在后台继续 | ✅ 通过 |
| E9 | 第三入口 `/dashboard/ai` | 静态核查 `index.vue:4,11` | 复用同一 `AiChat.vue`，非第二套实现 | ✅ 通过（静态） |

### 统一 SSE 协议抓包证据（E7，真实响应体）

`POST /airag/chat/send` → `text/event-stream`，事件序列（中文为 HTTP 字面量编码显示）：

```
INIT_REQUEST_ID  →  REPORT_WATERSHED(lybm/lymc/batchNo)  →  MESSAGE  →  REPORT_OUTLINE(7章大纲JSON)  →  MESSAGE_END
```

全部事件携带统一 `conversationId` / `requestId` / `topicId`，与方案 §3.3 的 JSON EventData 协议一致；报告动作不再走旧 `/sh/report/agent/chat/send` 独立 SSE。

---

## 三、8 项改造要求逐项核查

| # | 要求 | 判定 | 关键证据 |
|---|---|---|---|
| 1 | 单一统一对话框 | ✅ 实现 | `AiAssistantFloat.vue:45,61` 渲染 `AiChat`；`ReportToolbar.vue:70-84` 复用全局浮窗；旧 `AgentChat/ShChatFloat/SessionSide/reportHandoff/sessionMerge` 已从源码删除且 0 引用 |
| 2 | 统一 Redis 会话存储 | ✅ 实现 | `UnifiedChatSessionStore.java:43-636`（Redis Key/TTL/内存降级/并发 runId/reportContext 同 JSON）；`AiragChatServiceImpl.java:44,186` 注入使用；`UnifiedChatSessionCodec/MigrationService` 配套 |
| 3 | 报告作为路由目标 | ✅ 实现 | `ShReportRouteExecutor.java:46-1088`（7 动作分派 + report_material）；`AiragChatServiceImpl.java:1693-1712` 接管 SSE；Flyway 定义 action 枚举 |
| 4 | 统一 SSE 事件 | ✅ 实现 | `ShReportRouteExecutor.java:51-60` 事件常量 + `UnifiedReportSink`；`UnifiedChatEventSender.java:24-108` 心跳/重放/清理；前端 `chat.vue:1172-1220` 消费；实测抓包验证 |
| 5 | 思考模式 off/standard/deep | ✅ 实现 | `ChatSendParams.java:75-83`；`chat.vue` 三档选择器与持久化；`AiragChatServiceImpl` 解析恢复；深度思考提示词 `airag_app 109`（Flyway `:65-74`） |
| 6 | report_material 资料工具 | ✅ 实现（路由形式） | `ShReportRouteExecutor.java:616-703` list/delete/reparse/update/upload 引导；Flyway `:29-41` 新增路由；复用 `ShReportMaterialService`。方案允许路由/工具二选一 |
| 7 | 旧端点兼容 + 开关 | ✅ 实现 | `ShReportAgentController.java:57-191` 保留旧端点；`SseReportEventSink` 适配；开关 `airag.chat.unified-report`（`application-dev.yml:397-398`，默认 true） |
| 8 | 历史迁移 | ✅ 实现（代码） | `UnifiedChatSessionMigrationService.java:37-474`（启动迁移 + 按用户懒迁移 + PG 迁移 + 幂等并集）；开关 `migrate-legacy-on-startup: true`；无专门单测 |

---

## 四、自动化测试结果

### 后端（airag 模块全量，`mvn -o test`）
```
Tests: 63, Failures: 0, Errors: 0, Skipped: 0
```
- `UnifiedChatSessionStoreTest`：4/4（读写/删除墓碑/reportContext 同 JSON/runId-cancelled/旧格式转换）
- `ShReportRouteExecutorTest`：2/2（仅 supports/normalizeAction）
- `ShReportSessionStoreTest`：3/3
- 其余路由层/协议/数据服务测试全通过

### 前端（`npx jest tests/shreport/`）
```
Test Suites: 1 failed, 6 passed, 7 total
Tests:       1 failed, 19 passed, 20 total
```
- ✅ `unifiedBridge.spec.ts` 3/3（事件总线、agentAction 带 conversationId 跳工作台、已在工作台不重复跳）
- ✅ `ReportToolbar.spec.ts` 2/2、`ChapterPanel.spec.ts` 3/3、`GraphBoard.spec.ts` 4/4
- ❌ `GraphFloat.spec.ts` 1/2：拖左上放大断言 `expect(wrap.style.width).toBe('960px')` 实得 `900px` —— 图谱浮窗拖拽尺寸边界断言，与对话融合改造无关

---

## 五、发现的问题

### P1（已修复 ✅）前端运行期错误：`sessionMeta is not defined`
- **修复记录（2026-12-20）**：在 `AiChat.vue:156` 补 `const sessionMeta = ref<any>({});`（仅此一处改动，其余问题未动）。复测：刷新页面后重新打开工作台 AI 助手、切换会话、新建聊天，浏览器 Console 均 0 错误，`sessionMeta.value = res.result` 赋值路径不再抛异常。
- **现象（修复前）**：浏览器 Console 报错 `ReferenceError: sessionMeta is not defined at AiChat.vue:245`，在打开工作台 AI 助手时触发 2 次。
- **根因**：`AiChat.vue` 在 commit `2a322c0d`（阶段3）中新增了 6 处 `sessionMeta` 使用（`:51` 模板绑定，`:295/323/332/335/354` 脚本赋值），但**从未声明 `const sessionMeta = ref(...)`**。`applySessionMeta` 已正确导入（`AiChat.vue:91-94`），但 `sessionMeta.value = ...` 在赋值时抛错。
- **影响**：
  1. 切换会话/新建会话时抛异常，中断 `execute()` 监听回调后续逻辑（如 `chatVisible` 切换、设置弹窗）；
  2. 方案 §3.6「会话级持久化：切换会话恢复该会话的思考模式/模型」的会话元数据传递受影响（`sessionMeta` 作为 prop 传给 `chat.vue` 用于 `initSelectedModel`，见 `chat.vue:378,1684,2051`）；
  3. 实测主链路仍可用（消息通过 `chatData` 正常渲染），属"带错运行"，但会在切换会话/恢复模型选择时失稳。
- **修复方式（已执行）**：在 `AiChat.vue` `<script setup>` 的 ref 声明区（约 `:156`）补充 `const sessionMeta = ref<any>({});`，与 `chat.vue` 的 prop 定义对齐。

### P2（架构风险）报告上下文 dual-write
- `ShReportRouteExecutor` 仍从 `ShReportSessionStore`（`shreport:conv:`）读写报告上下文并反复 `save()`，而统一会话 `unifiedStore.reportContext` 是另一份 JSON；`UnifiedReportSink.finish()` 仅把助手消息写回 unifiedStore，未回写 `reportContext`。
- 与方案 §3.1.4「不再单独维护 shreport:conv: 另一套结构（或适配器指向同一 JSON）」存在偏差，长期运行可能导致上下文漂移（生成进度在两处不一致）。
- 本次实测 E8 工作台同步正常，短期功能不受影响；建议后续统一为单一数据源。

### P3（测试覆盖）执行器主流程缺少有效单测
- `ShReportRouteExecutorTest` 仅测 `supports()`/`normalizeAction()`，未覆盖动作执行、SSE 事件序列、AGENT_ACTION、取消/心跳/重放；无 `UnifiedChatSessionMigrationService` 单测；路由层未测报告上下文注入。
- 本次浏览器实测已覆盖 outline/status/generate 主链路，可部分弥补，但仍建议补自动化回归。

### P4（遗留清理）过渡期兼容代码
- `GeneralAgentToolSupport` 仍保留 `buildGenerateMessage` 交接指令逻辑及对应测试，属方案允许的过渡期保留项，稳定后应移除。

### 环境观察（非代码缺陷）
- 首次打开页面时 Vite dev server 因 git 更新后文件监听未触发，返回了 `reportHandoff.ts` 旧模块 404 与 `AiAssistantFloat.vue` 动态导入失败；通过 `touch` 触发 Vite 重建后恢复正常。**生产构建不受影响**，属本地 dev 缓存陈旧问题。

---

## 六、验收清单对照（方案 §5.1）

| 方案验收项 | 结果 | 说明 |
|---|---|---|
| 1. 唯一对话框、历史一套 | ✅ | E1/E2/E5 + 静态 0 残留 |
| 2. 生成报告自动跳工作台 | ✅ | E7/E8（本次已在工作台发起，工作台直接刷新；从首页生成的 AGENT_ACTION 跳转由 `unifiedBridge.spec.ts` 覆盖） |
| 3. 大纲两阶段确认 | ✅ | E7/E8 |
| 4. 修改章节 | ⚠️ 未实测 | 执行器 `modify` 动作已实现（静态），未做浏览器实测 |
| 5. 进度/导出/数据/知识库/普通问答 | ✅/⚠️ | 进度(E6)、普通问答(E4)实测通过；MCP 数据/知识库/导出 Word 由既有实现 + 单测覆盖，本次未逐项实测 |
| 6. 思考模式三档生效与持久化 | ✅ | 三档 UI 与传递实现(E3)，P1 修复后会话切换恢复路径已复测无异常 |
| 7. 资料工具 | ⚠️ 未实测 | 路由与工具实现存在（静态），未做浏览器实测 |
| 8. 统一 Redis 会话与迁移 | ✅/⚠️ | 统一会话实测可用、代码齐备；Redis 无 CLI 未直连校验 key；迁移无专门单测 |

---

## 七、建议

1. ~~先修复 P1（`AiChat.vue` 补 `sessionMeta` ref 声明）~~ **已于 2026-12-20 修复并复测通过**。
2. 规划统一报告上下文数据源（P2），消除 dual-write。
3. 为 `ShReportRouteExecutor` 主流程与迁移服务补单测（P3）。
4. 补充 P4 遗留兼容代码的下线计划。
5. 生产灰度前，按方案 §5.2 补测长任务 SSE 断线重放/停止取消、权限校验、多标签会话同步。

---

## 附：测试证据文件
- 浏览器截图：genie 会话内（AI 浮窗、报告进度表、大纲弹窗、生成中流水线）
- SSE 抓包：`POST /jeecgboot/airag/chat/send` requestId `30724.2939`（REPORT_* 事件序列）
- 后端测试报告：`jeecg-boot-module-airag/target/surefire-reports/*.txt`
- 前端测试输出：`npx jest tests/shreport/`
