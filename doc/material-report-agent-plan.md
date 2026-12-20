# 资料驱动报告生成 Agent 实施计划（独立于 ai_flow）

> 版本：V1.0（2026-12-20）
> 目标：在 AI 报告助手中，根据用户上传的资料完成解析、证据抽取、覆盖度分析、提纲规划、证据约束写作、引用核验与章节落库；**独立于现有 ai_flow（LiteFlow）山洪报告流程**。
> 范围：仅新增资料报告 Agent 链路；现有 7 章 LiteFlow 流程、正常报告生成、审核/导出保持兼容。

---

## 1. 边界与设计决策

### 1.1 独立部分（不与 ai_flow 共用）

| 能力 | 现有 ai_flow 山洪报告流程（保留不动） | 资料报告 Agent（新增） |
|---|---|---|
| 编排引擎 | LiteFlow `airag_flow` 7 个章节子流程 + 总调度 | 独立 LangGraph4j 图 `MaterialReportAgentRunner` |
| 入口 | `ShReportGenerateService` → `ShReportGraphRunner` → `writeViaFlow` | 独立 `MaterialReportAgentService` → `MaterialReportAgentRunner` |
| 写作调用 | `ShReportGenerateService.runChapterFlow()` → `airagFlowService` | `MaterialChapterWriter` 直接调用 `AIChatHandler` |
| 模型选择 | `ShReportModelVariant` 覆盖流程 LLM 节点 | 直接传 `modelId` 给 `AIChatHandler` |
| 提示词 | `airag_flow.design` 内流程提示词 | classpath `shreport/material-agent/prompts/*.txt`，独立版本 |
| 版本追踪 | `flow_ver = 流程名@设计时间` | `gen_engine = material_agent`、`agent_ver = material-agent@v1`、`prompt_ver` |
| 图拓扑 | `ShReportGraphTopology` / `/sh/report/graph/schema` | `MaterialReportAgentTopology` / `/sh/report/material-agent/schema` |
| 数据来源 | 流程 SQL 节点 + Java 数据包 + 资料补充 | 资料证据库为主 + Java 数据包（可配置关闭） |
| SQL/流程表 | 读写 `airag_flow` | 不新增、不读取、不修改 `airag_flow` |

### 1.2 复用的报告域底座

- 章节表 `sh_report_chapter`、资料表 `sh_report_material`；
- 审核、驳回重生成、导出 Word、工作台章节面板；
- `ShReportBatchLock`、`ShReportConcurrencyLimiter`、`ShReportSessionStore`、统一 SSE、`ShReportUsageTracker`；
- 纯 Java 校验/工具：`ShReportQualityChecker`、`ShReportConsistencyChecker`、`ShReportMetricService`、`ShReportTextChecker`；
- `ShReportConstants.ShReportDataPacketService`（Java 数据包，可选依赖，非 ai_flow）。

### 1.3 非目标

- 不修改现有 7 章 LiteFlow 流程和 `ai_flows/*.jeecgai`；
- 不替换普通报告生成流程；
- 不自动通过章节审核；
- 首期不做向量检索，采用结构化分块 + 章节/关键词/置信度排序，后续可接 embedding。

---

## 2. 目标架构

```text
工作台「流域资料」面板【根据资料生成报告】
统一 AI 对话框“根据上传的资料生成报告”
POST /airag/chat/send routeCode=flood_report_agent action=generate_from_materials
        │
        ▼
ShReportRouteExecutor（新增 action 分派、AGENT_ACTION、SSE 桥接）
        │
        ▼
MaterialReportAgentService（任务、并发、批次锁、取消、用量、心跳）
        │
        ▼
MaterialReportAgentRunner（独立 LangGraph4j 图）
  prepare → analyze → coverage → plan → (write_ch7) → draft → verify → consistency → repair → persist
        │
        ├─ MaterialEvidenceService（分块、证据抽取、缓存）
        ├─ MaterialCoverageService（覆盖度、缺口、冲突、增强提纲）
        ├─ MaterialChapterWriter（直连 AIChatHandler 写作）
        ├─ ShReportCitationVerifier（引用/数字核验）
        ├─ MaterialChapterStore（章节/质检落库）
        └─ ShReportDataPacketService（可选实测数据包）
        │
        ▼
统一 SSE + 工作台章节审核 / 导出
```

---

## 3. 数据模型

启动时幂等建表/补列（`MaterialReportSchemaInitializer`，`ApplicationReadyEvent`）：

```sql
CREATE TABLE IF NOT EXISTS sh_report_material_chunk (
  id BIGSERIAL PRIMARY KEY,
  material_id BIGINT NOT NULL,
  chunk_no INT,
  page_no INT,
  sheet_name TEXT,
  char_start INT,
  char_end INT,
  content TEXT,
  token_estimate INT,
  create_time TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sh_report_material_evidence (
  id BIGSERIAL PRIMARY KEY,
  material_id BIGINT NOT NULL,
  chunk_id BIGINT,
  chapter_nos TEXT,
  fact_type TEXT,
  fact_key TEXT,
  fact_value TEXT,
  unit TEXT,
  year INT,
  quote TEXT,
  source_anchor TEXT,
  confidence DOUBLE PRECISION,
  content_hash TEXT,
  create_time TIMESTAMP DEFAULT now()
);

ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_status TEXT DEFAULT 'pending';
ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_version TEXT;
ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analyzed_at TIMESTAMP;

ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS gen_engine TEXT;
ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS agent_ver TEXT;
ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS citation_json TEXT;
```

索引：

```sql
CREATE INDEX IF NOT EXISTS idx_sh_material_chunk_material ON sh_report_material_chunk(material_id);
CREATE INDEX IF NOT EXISTS idx_sh_material_evidence_material ON sh_report_material_evidence(material_id);
```

---

## 4. 后端模块与职责

新包：`org.jeecg.modules.airag.shreport.materialagent`

| 类 | 职责 |
|---|---|
| `MaterialReportAgentState` | 图状态：上下文、资料统计、覆盖度、计划、章节、引用、质检、重试、取消、成功标记 |
| `MaterialReportAgentTopology` | 图拓扑单一真源（节点/坐标/边/条件边/schema） |
| `MaterialReportAgentListener` | 节点事件抽象（text/progress/refresh/graph/outline/coverage/usage/cancel） |
| `MaterialReportSchemaInitializer` | 幂等建表/补列/索引 |
| `MaterialEvidenceService` | ready 资料加载、结构化分块、LLM/规则证据抽取、缓存、按章证据检索、资料版本 |
| `MaterialCoverageService` | 章节覆盖度、缺口、冲突检测、资料增强提纲、摘要文本 |
| `MaterialReportPrompts` | 独立提示词加载（classpath），不读取 airag_flow |
| `MaterialChapterWriter` | 资料证据 + 可选数据包 → 直接调用 `AIChatHandler` 写作，返回内容/引用/资料版本 |
| `ShReportCitationVerifier` | 引用来源存在性、数字/年份依据核验（纯规则可单测） |
| `MaterialChapterStore` | 章节落库（含 `gen_engine/agent_ver/citation_json`）、质检问题落库、取消标记、读取已落库章节 |
| `MaterialReportAgentNodes` | 图节点：prepare/analyze/coverage/plan/draft/verify/write_ch7/consistency/repair/persist |
| `MaterialReportAgentRunner` | 编译与运行 StateGraph、轨迹结束推送 |
| `MaterialReportTraceStore` | 资料 Agent 运行轨迹（独立于原报告图轨迹） |
| `MaterialReportAgentService` | 后台任务启动、批次锁/并发/心跳/取消、事件适配、用量、上下文摘要、分析快照 |
| `MaterialReportAgentController` | `/sh/report/material-agent/schema|trace|analysis|analyze|generate` |

---

## 5. Agent 图流程

### 5.1 节点

| 节点 id | 名称 | 职责 |
|---|---|---|
| `prepare` | 准备/校验 | 读取流域/批次/资料状态；无 ready 资料时提示并结束；标记待生成章节状态 |
| `analyze` | 资料分析 | 对 ready 资料分块并抽取结构化证据（LLM 优先，失败规则兜底，按版本缓存） |
| `coverage` | 覆盖度评估 | 7 章覆盖度、缺口、资料 vs 数据包冲突（`data_override` 优先），推送 `REPORT_MATERIAL_ANALYSIS` |
| `plan` | 提纲规划 | 内置标准提纲 + 覆盖度说明；支持 `planOnly` 仅出计划；推送 `REPORT_OUTLINE` |
| `draft` | 章节写作 | 1～6 章并行（受并发限制），每章证据束 + 数据包 + 提纲 + 引用规则；每章写完即落库待审核 |
| `verify` | 引用核验 | 质检规则 + 引用来源/数字/年份核验，输出结构化问题 |
| `write_ch7` | 写第7章 | 前六章完成后汇总写第 7 章 |
| `consistency` | 跨章一致性 | `ShReportConsistencyChecker` 核对关键数字 |
| `repair` | 定向修订 | 仅重写有阻断问题的章节，带问题清单与上一稿，重试受限（默认 2 次） |
| `persist` | 保存汇报 | 最终状态落库（待审核/失败）、质检问题落库、指标锁定、推送汇总与 refresh |

### 5.2 条件边

- `prepare`：`blocked -> end`，`ready -> analyze`；
- `plan`：`planOnly -> end`，否则 `draft`；
- `verify`：有阻断且可重试 -> `repair`；否则需写第 7 章 -> `write_ch7`；否则 `consistency`；
- `consistency`：有矛盾且可重试 -> `repair`；否则 `persist`；
- `repair -> draft`。

---

## 6. 证据与写作规则

1. 证据抽取：
   - Excel 按 `### 文件 / Sheet` 分段；文档按段落/长度分块（默认约 1200 字/块，单文件默认最多 8 块）；
   - 每条证据含：`fact_type/fact_key/fact_value/unit/year/quote/source_anchor/chapter_nos/confidence`；
   - 证据抽取按 `material_id + content_hash` 缓存，`reparse`/上传变化后失效；
   - LLM 不可用或返回非法时使用规则兜底（年份、数值+单位、关键句），不阻塞整体流程。
2. 章节证据选择：按章节标签命中 → 全文兜底（每章 TopK + 字符预算），`data_override`、批次专属、置信度、新时间为排序因素。
3. 写作提示词规则：
   - 具体数字、年份、灾情、地点必须标注来源，如 `[来源:文件名#第X页/Sheet]`；
   - 与实测数据包冲突：`data_override=1` 优先，否则以数据包为准并提示冲突；
   - 资料和数据包均无的数据写「暂无调查数据」，严禁编造；
   - 输出仅本章内容、Markdown 表格体例。
4. 核验：
   - 引用来源文件不在本章资料清单中 → BLOCK；
   - 数字/年份未在资料证据或数据包中出现 → HINT（不无限阻断）；
   - 复用现有 `ShReportQualityChecker` 与 `ShReportConsistencyChecker`。

---

## 7. 接口与事件

### 7.1 统一对话路由

- `flood_report_agent` 新增 action：`generate_from_materials`；
- 参数：`watershed/watershedCode/chapterNo/requirement/outline/batchNo` + 新增 `planOnly(boolean)`；
- 前端工作台按钮调用：
  `sendUnifiedRouteAction(conversationId, 'flood_report_agent', { action: 'generate_from_materials', ... }, '根据上传的资料生成报告')`；
- SSE 复用：`MESSAGE/THINKING/REPORT_PROGRESS/REPORT_GRAPH/REPORT_OUTLINE/REPORT_WATERSHED/REPORT_REFRESH/AGENT_ACTION/USAGE/MESSAGE_END/ERROR`；新增 `REPORT_MATERIAL_ANALYSIS`。

### 7.2 资料 Agent 独立接口

- `GET /sh/report/material-agent/schema`：新图拓扑；
- `GET /sh/report/material-agent/trace?batchNo=`：新图轨迹；
- `GET /sh/report/material-agent/analysis?conversationId=&lybm=&batchNo=`：资料解析/分析状态 + 覆盖度；
- `POST /sh/report/material-agent/analyze`：触发资料分析；
- `POST /sh/report/material-agent/generate`：HTTP 触发（内部复用同一 Service）。

---

## 8. 前端改造

- `ShMaterialPanel.vue`：
  - 工具栏新增【分析资料】【根据资料生成报告】；
  - 展示资料解析/分析状态与 7 章覆盖度摘要、缺口、冲突；
  - 根据资料生成报告走统一路由动作，复用工作台事件刷新；
- `ShReportAssistant.api.ts`：资料字段补充 `analysisStatus/analyzedAt`，新增分析/Agent schema/trace API；
- `unifiedChatBridge.ts` / `reportEventBus.ts`：消费 `REPORT_MATERIAL_ANALYSIS`；
- `GraphBoard/GraphFloat/ShReportAssistant`：支持 `flowType=material` 加载新拓扑，展示资料 Agent 节点；
- `ChapterPanel`：展示章节引用依据信息（`citationJson`）。

---

## 9. 并发、取消与权限

- 与普通生成共用 `ShReportBatchLock(batchNo+lybm)`，避免同批次章节互相覆盖；
- 任务名额复用 `ShReportConcurrencyLimiter`；LLM 调用走 `withLlmPermit`；
- 取消：`/airag/chat/stop/{requestId}` 写会话 cancelled 并标记生成中章节失败，节点检查取消短路；
- 心跳 15 秒；长任务后台线程执行；
- 权限沿用报告菜单权限和资料 `lybm` 隔离；分析/写作只读当前流域资料。

---

## 10. 分阶段实施

| 阶段 | 内容 |
|---|---|
| 1 | 数据表/补列、资料分块与证据抽取、覆盖度/冲突、增强提纲 |
| 2 | 独立 State/Topology/Runner/Nodes、直连写作器、引用核验、章节落库 |
| 3 | 路由 action、SSE 事件、控制接口、Flyway 路由配置 |
| 4 | 前端资料面板按钮、覆盖度展示、新图拓扑、引用展示 |
| 5 | 单测、构建回归、验收 |

---

## 11. 验收

1. 上传 PDF/Word/Excel/图片并解析 ready；
2. 工作台点击【根据资料生成报告】或对话说“根据上传的资料生成报告”；
3. 展示资料覆盖度/缺口/冲突，生成 7 章，引用资料带来源；
4. 无证据处写“暂无调查数据”，不编造；`data_override` 冲突优先采用；
5. 章节落库待审核，可审核/重生成/导出；停止可取消；
6. 现有普通 ai_flow 报告生成、对话路由、审核导出不受影响；
7. 资料 Agent 代码不调用 `IAiragFlowService`、`FlowBus`、`ShReportModelVariant`、`ShReportLlmChapterWriter`。

---

## 12. 风险

| 风险 | 缓解 |
|---|---|
| 资料证据抽取成本高 | 分块上限、按版本缓存、可配置分析模型、规则兜底 |
| LLM 编造/引用错误 | 证据约束提示、引用核验、重试上限、人工审核 |
| 长文档信息丢失 | 结构化分块证据库，不依赖 `extracted_text` 截断 |
| 与普通生成互相覆盖 | 共用批次锁、并发闸门 |
| 独立写作数据缺失 | Java 数据包可选复用；无数据包时仅用资料证据并明确写暂无调查数据 |

---

## 13. 实施落地清单（已完成）

### 13.1 后端新增（package `org.jeecg.modules.airag.shreport.materialagent`）

- 状态/拓扑/运行：`MaterialReportAgentState`、`MaterialReportAgentTopology`、`MaterialReportAgentRunner`、`MaterialReportAgentNodes`、`MaterialReportAgentListener`
- 资料分析：`MaterialEvidenceService`（分块 + LLM 证据抽取 + 规则兜底 + 版本缓存 + 章节证据束）、`MaterialCoverageService`（覆盖度/缺口/冲突/增强提纲）、`MaterialReportPrompts` + `resources/shreport/material-agent/prompts/{extract,chapter}.txt`
- 写作与核验：`MaterialChapterWriter`（直连 `AIChatHandler`，不经过 LiteFlow）、`ShReportCitationVerifier`、`MaterialTextSupport`
- 存储与入口：`MaterialReportSchemaInitializer`（建表/补列）、`MaterialChapterStore`（写 `sh_report_chapter`/`sh_report_qc_issue`，`gen_engine=material_agent`）、`MaterialReportAgentService`（批次锁/并发/心跳/取消/会话摘要）、`MaterialReportAgentController`（`/sh/report/material-agent/**`）、`MaterialReportTraceStore`

### 13.2 现有文件接入

- `ReportEventSink`：新增 `materialCoverage` 默认方法
- `ShReportRouteExecutor`：新增 `generate_from_materials` 动作、`REPORT_MATERIAL_ANALYSIS` 事件、资料 Agent 任务与取消联动
- `ShReportMaterialService`：资料列表/详情补充 `analysisStatus/analyzedAt`，重解析重置分析状态
- `ShReportGenerateService`：章节列表补充 `gen_engine/agent_ver/citation_json`，启动补列兜底
- Flyway：`V3.9.6_9__material_report_agent.sql`（路由 action/paramSchema/示例/规则/提示词）
- 配置：`application-dev.yml` 新增 `shreport.material-agent.*`
- 前端：`ShMaterialPanel.vue` 新增【分析资料】【根据资料生成报告】与覆盖度展示；`ShReportAssistant.api.ts`、`unifiedChatBridge.ts`、`reportEventBus.ts`、`chat.vue`、`GraphBoard/GraphFloat/ShReportAssistant`（资料 Agent 图）、`ChapterPanel.vue`（引用依据展示）

### 13.3 验证

- 后端：`mvn -pl jeecg-boot-module/jeecg-boot-module-airag test` 全部通过（含新增 `MaterialReportAgentFlowTest`、`MaterialEvidenceAndVerifierTest`、`ShReportRouteExecutorTest` 新动作别名用例）
- 前端：`jest tests/shreport` 18 个用例通过；`GraphFloat.spec.ts` 中「拖左上角放大」为仓库原有失败（改动前后一致，与本次无关）

---

## 14. 补充：第 3 章外业调查成果 Excel 原表写入

### 14.1 需求

第 3 章「外业调查成果」必须包含流域资料 Excel 中的以下原表，不得漏表、漏行、漏关键列，并为每张表预留「现场照片」列（照片暂不上传，后期人工粘贴）：

- 表3.2-2 小流域前期排查潜在隐患清单
- 表4.1-1 跨沟道路、桥涵和塘（堰）坝调查成果表
- 表4.2-1 沟滩占地情况汇总表
- 表4.3-1 多支齐汇情况调查表
- 表4.4-1 其他隐患类型调查成果表
- 表4.5-1 潜在隐患点外业调查成果

### 14.2 实现方式（确定性，不依赖模型输出表格）

- 新增 `MaterialTableService`：
  - 读取流域资料中已解析的 Excel 原文件（`ShReportMaterialService.readMaterialBytes`），按工作表名匹配目标表（表号 + 关键词）；
  - 展开合并单元格（类型等纵向合并列逐行填充）、合并两行表头（如 `沟宽`+`（m）` → `沟宽（m）`、`所在`+`沟道` → `所在沟道`）、推断无表头辅助列（是否需进行隐患分析/隐患分析意见/排查结论）、重复表头编号去重；
  - 保留全部数据行（如 3.2-2 共 228 行、4.1-1 共 153 行），每张表末尾追加 `现场照片` 列（每行占位 `（待粘贴照片）`）；
  - 找到任一目标表时，缺失类别自动用标准表头占位，保证类别不遗漏；
  - 生成 Markdown 表格追加到第 3 章正文末尾（`## 外业调查成果表`），幂等不重复。
- 第 3 章写作提示词只注入表格清单与写作要求（要求逐表说明、禁止重复手绘/编造表格），整表由代码在写作返回后确定性追加，避免长表进入模型上下文导致漏行；
- 同步接入旧 ai_flow 单章生成路径：`ShReportGenerateService.buildChapterFlowInput` 注入表格指引，`ShReportLlmChapterWriter` 写完后追加原表，保证工作台「重新生成」第 3 章也能得到完整表格；
- `ReportWordBuilder`：含 `现场照片` 列的外业调查表自动使用横版页，避免 13~19 列宽表在竖版页挤压；
- 覆盖度摘要（`MaterialCoverageService`）对第 3 章展示「原表 N 张」，资料面板覆盖度不再误报第 3 章缺失。

### 14.3 验证

- 使用真实上传文件「报告中相关表格-青海2025-大通（北川河020小流域）0916.xlsx」验证解析：
  - 3.2-2 228 行、4.1-1 153 行、4.2-1 12 行、4.3-1 1 行、4.4-1 65 行、4.5-1 30 行；
  - 六张表均含 `现场照片` 列，合并单元格类型列已逐行展开；
- 单测 `MaterialTableServiceTest` 覆盖表头合并/单位行/合并单元格/无表头列推断/现场照片列/重复表头。