# 资料独立生成报告模式（ReportTask）详细任务计划

> 日期：2026-12-22
> 范围：山洪报告助手中「上传资料 → 独立解析 → 生成报告」流程去流域绑定改造。
> 原则：**资料独立模式不依赖一张图数据维护中的流域完整数据**；原有「绑定一张图流域 + 正常 ai_flow 章节生成」流程保持兼容。
> 本文档是后续开发的执行依据，包含现状分析、目标设计、数据模型、接口/前端改造、分阶段任务清单、验收与风险。

---

## 1. 背景与目标

### 1.1 当前问题

用户上传 `D:\一期数据\报告用表` 目录下的资料（报告用表 Excel，如《报告中相关表格-青海2025-大通（北川河020小流域）0916.xlsx》；历史山洪调查记录 Word，如《西宁四县历史山洪灾害.docx》）时，资料面板首先要求绑定流域，未绑定流域时无法上传/分析/生成报告。

这违背资料报告功能的原始意图：用户希望 Agent 独立解析上传的资料并生成报告，**不要求先在一张图流域库里有对应流域记录，也不依赖一张图的实测数据包**。北川河这类名称应由资料自身识别为报告名/项目标识，而不是先决条件。

### 1.2 目标

1. 打开工作台/资料面板无需绑定流域，可直接上传多份资料（Excel / Word / PDF / 图片）；
2. 首次上传自动创建「资料报告任务 ReportTask」，归属该任务，不依赖 `sh_map_watershed`；
3. Agent 自动识别报告名称/流域名称/区县/年度等信息，可人工修改；
4. 独立解析资料：报告用表 Excel（表格原样保留、表号→章节映射、照片列预留）、历史山洪 Word（证据抽取）、图片转写等；
5. 资料报告任务独立生成 7 章报告，事实全部来自上传资料，缺失写「暂无调查数据」；
6. 章节审核、在线编辑、重新生成、导出 Word 全部按 `reportId` 可用；
7. 一张图流域数据作为**可选增强**：任务可关联已有流域，升级为 hybrid 模式复用实测数据包；不关联则纯资料模式；
8. 原有流域报告模式（绑定流域、ai_flow 正常生成、流域资料补充）不受影响。

### 1.3 已确认的设计决策（按建议默认）

| 决策 | 结论 |
|---|---|
| 默认模式 | 资料上传默认创建/使用「资料独立报告任务」，`mode=material` |
| 一张图流域 | 可选关联；`mode=hybrid` 时启用数据包；不自动静默绑定 |
| 会话与任务 | 一个会话保存 `reportContext.reportId` 指向当前任务；支持「新建资料报告」并在同一会话内切换任务，旧任务保留 |
| 与 ai_flow 边界 | 资料任务仍走独立 `MaterialReportAgent`，不读写 `airag_flow`；普通流域报告仍走旧链路 |
| 章节身份 | 资料任务章节使用 `report_id + batch_no`；`lybm` 可空；兼容旧章节 `lybm + batch_no` |

---

## 2. 现状代码阻断点

### 2.1 前端

| 位置 | 阻断 |
|---|---|
| `jeecgboot-vue3/src/views/super/airag/shreport/components/ShMaterialPanel.vue` | 无 `boundWatershed.lybm` 时显示「未绑定流域」空态，上传/分析/生成按钮不显示；`onUpload`、`runAnalyze`、`generateFromMaterials` 均校验 `boundWatershed`；存在文件名流域识别→切换流域弹窗 |
| `useReportSession.ts` | `boundWatershed` 由 `unifiedChatState.lybm/lymc` 得出；`canExport`、`loadChapters`、`currentLymc`、`restoreContext`、`rebindWatershed` 围绕 `lybm` 工作 |
| `components/ChapterPanel.vue` | 标题、空态、重新生成弹窗、资料查询、导出都依赖 `boundWatershed.lybm` |
| `components/ReportToolbar.vue` | `contextText` 在无流域时显示「未绑定流域」 |
| `unifiedChatBridge.ts` | `unifiedChatState` 只有 `lybm/lymc/batchNo`，没有 `reportId/reportName/reportMode` |

### 2.2 后端

| 位置 | 阻断 |
|---|---|
| `ShReportMaterialService.upload` | `if (lybm == null || isBlank) throw "请先绑定流域再上传资料"`；文件路径 `shreport/material/{lybm}`；`list/requireOwned` 依赖 lybm |
| `ShReportRouteExecutor.executeGenerateFromMaterials` | 入口先调用 `ensureWatershedForAction(...)`，未绑定流域时进入澄清/候选流域流程，而不是资料生成 |
| `MaterialReportAgentService.start` / `MaterialReportAgentNodes.prepare` | 无 `lybm` 直接提示并结束 |
| `MaterialEvidenceService` | `readyMaterials/allMaterialsStatus/countUnready/hasHistoryMaterials/allEvidenceRows` 均按 `COALESCE(lybm,'')` 过滤 |
| `MaterialTableService` | `tablesForChapter3(lybm,batchNo)` 依赖 `readyMaterials(lybm, batchNo)`，按流域取 Excel |
| `MaterialCoverageService` | 按 `lybm` 取材料状态/证据，数据包冲突检测固定调 `ShReportDataPacketService.buildPacket(ch, lybm, lymc, ...)` |
| `MaterialChapterWriter` | `state.lybm` 必须非空；读取数据包、证据束、表格、引用均按 lybm；无流域时无法写作 |
| `MaterialChapterStore` / `ShReportGenerateService` | 章节落库与查询使用 `batch_no + COALESCE(lybm,'')`；`currentBatchNo/resolveBatchNo` 按 lybm 找批次 |
| `ShReportChapterController` | `list/qc/download/save/regenerate` 校验 `lybm/batchNo`；`regenerate` 固定调用旧 `ShReportGenerateService.generateChapter`（ai_flow 路径），资料任务章节点重新生成会失败 |

**结论**：资料 Agent 已与 ai_flow 解耦，但报告身份仍复用「流域 `lybm` + 流域报告章节表」模型；需要引入独立的 `reportId` 域并让其贯穿上传、分析、生成、落库、审核、导出、重新生成。

---

## 3. 目标架构

```text
上传资料（无需绑定流域）
   │  Excel / Word / PDF / 图片（多文件，可来自一个目录）
   ▼
ReportTask（sh_report_task）
   report_id / report_name / watershed_name / mode=material
   conversation_id / active_batch_no / meta_json
   │
   ├─ ReportMetaInferenceService（文件名/Excel/Word 推断报告名、流域名、区县、年度，可编辑）
   ├─ MaterialParser（Excel 按 Sheet 解析 + Word/PDF 解析 + 图片视觉转写）
   ├─ MaterialTableService（表号/Sheet 识别 → 章节映射，完整原表 + 现场照片列）
   └─ MaterialEvidenceService（分块/证据抽取/缓存，按 report_id 取资料）
   │
   ▼
MaterialReportAgent（独立 LangGraph，不经过 ai_flow）
   prepare → analyze → coverage → plan → draft → verify → write_ch7 → consistency → repair → persist
   · mode=material：不调用数据包/流域库；纯资料写作
   · mode=hybrid：可选叠加一张图流域数据包 + 冲突/以此为准规则
   │
   ▼
sh_report_chapter（report_id + batch_no + lymc=report_name，lybm 可空）
   │
   ▼
工作台：按 report_id 展示/审核/编辑/重新生成/导出 Word
```

可选增强：

```text
ReportTask(mode=material) ──关联一张图流域──▶ lybm/lymc 写入任务，mode=hybrid
                                            └─ 取消关联 → mode=material
```

---

## 4. 数据模型设计

### 4.1 新增 `sh_report_task`

PostgreSQL（`@DS("shreport")`，启动幂等建表，沿用 `MaterialReportSchemaInitializer`）：

```sql
CREATE TABLE IF NOT EXISTS sh_report_task (
  id              BIGSERIAL PRIMARY KEY,
  report_id       TEXT NOT NULL UNIQUE,       -- RPT + 短 UUID/时间，报告任务主键
  report_name     TEXT,                       -- 展示报告名，如「北川河020小流域」
  watershed_name  TEXT,                       -- 资料识别出的流域名（不要求流域库存在）
  county_name     TEXT,
  survey_year     INT,
  mode            TEXT DEFAULT 'material',    -- material=纯资料 / hybrid=资料+关联流域
  lybm            TEXT,                       -- 可空；仅 hybrid 时关联 sh_map_watershed.wscd
  lymc            TEXT,                       -- 可空；关联流域名称
  conversation_id TEXT,
  active_batch_no TEXT,                       -- 当前有效批次（资料任务默认 BM... 或 B...）
  status          TEXT DEFAULT 'draft',       -- draft/parsing/ready/generating/reviewing/done
  meta_json       TEXT,                       -- 识别置信度、表格清单、原始推断依据等 JSON
  create_by       TEXT,
  create_time     TIMESTAMP DEFAULT now(),
  update_time     TIMESTAMP DEFAULT now(),
  deleted         INT DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_sh_report_task_conv ON sh_report_task (conversation_id);
CREATE INDEX IF NOT EXISTS idx_sh_report_task_owner ON sh_report_task (create_by);
```

### 4.2 已有表增量字段

```sql
ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS report_id TEXT;
CREATE INDEX IF NOT EXISTS idx_sh_report_material_report ON sh_report_material (report_id);

ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS report_id TEXT;
CREATE INDEX IF NOT EXISTS idx_sh_report_chapter_report ON sh_report_chapter (report_id, batch_no, chapter_no);

ALTER TABLE sh_report_qc_issue ADD COLUMN IF NOT EXISTS report_id TEXT;
ALTER TABLE sh_report_metric ADD COLUMN IF NOT EXISTS report_id TEXT;
```

- `sh_report_material` 新上传资料：写 `report_id`；`lybm/lymc` 可为空（仅 hybrid/旧模式写入）；`batch_no` 继续可空（流域公共资料语义保留）。
- `sh_report_chapter`：资料任务写 `report_id`、`batch_no`、`lymc=report_name`、`lybm=NULL`；旧流域章节保留 `lybm/batch_no` 不动。
- `sh_report_qc_issue` / `sh_report_metric`：新写入带 `report_id`；旧查询按 `COALESCE(lybm,'')` 兼容。
- `sh_report_material_chunk` / `sh_report_material_evidence` 已按 `material_id` 关联，无需加 report_id；通过 join material 的 `report_id` 取任务资料。

### 4.3 兼容规则

1. `report_id`、`lybm` 均可空，章节/资料查询支持两种身份：
   - 资料任务：`report_id = ?`（或 `batch_no = ?`）；
   - 旧流域模式：`lybm = ?` + 可选 `batch_no`；
2. 旧接口保留 `lybm` 参数；新接口传 `reportId`/`conversationId`；
3. 旧会话 `reportContext` 无 `reportId` 时按原流域逻辑运行；新上传若创建资料任务则写入 `reportContext.reportId/reportName/reportMode`；
4. 可选数据回填：不强制迁移历史章节/资料；旧数据保持可读，新任务不复用旧流域批次。

---

## 5. 后端详细改造

### 5.1 ReportTask 服务与接口

新增 `org.jeecg.modules.airag.shreport.task`（或放在 `materialagent` 旁）：

- `ReportTask` 实体/DTO；
- `ReportTaskService`：
  - `ensureForConversation(conversationId, userId, reportName?)`：按会话取当前 task；没有则创建 `report_id = RPT...` 并初始化 `active_batch_no = BM...`；
  - `createTask(conversationId, userId, name?)`：新建独立任务（旧任务保留），更新会话当前 task；
  - `switchTask(conversationId, reportId)`：切换当前任务，同步 `reportContext`；
  - `get(reportId)` / `listByConversation(conversationId)`；
  - `updateTask(reportId, reportName/watershedName/county/surveyYear)`；
  - `linkWatershed(reportId, lybm, lymc)` → `mode=hybrid`；`unlinkWatershed(reportId)` → `mode=material`，清空 lybm/lymc；
  - `resolveBatchNo(reportId, batchNo)`：task.active_batch_no 优先，必要时新建批次。

接口（`ReportTaskController`）：

| 接口 | 说明 |
|---|---|
| `GET /sh/report/task/current?conversationId=` | 当前会话资料任务（不存在返回空） |
| `POST /sh/report/task/ensure` | 确保当前会话存在资料任务（可传 reportName） |
| `POST /sh/report/task/create` | 新建资料报告任务并设为当前 |
| `POST /sh/report/task/switch` | 切换当前任务，返回 reportId/reportName/batchNo |
| `POST /sh/report/task/update` | 修改报告名/识别字段 |
| `POST /sh/report/task/linkWatershed` | 可选关联一张图流域（校验 wscd 存在） |
| `POST /sh/report/task/unlinkWatershed` | 取消关联回到纯资料模式 |
| `GET /sh/report/task/list?conversationId=` | 当前会话/用户的资料任务列表（切换/历史用） |

会话上下文 `reportContext` 新增字段：`reportId`、`reportName`、`reportMode`（`material`/`hybrid`/`watershed` 兼容旧）、`activeBatchNo`（或沿用 `batchNo`）。

### 5.2 上传/资料查询去流域化

#### `ShReportMaterialService`

- `upload(file, conversationId, reportId?, lybm?, lymc?, batchNo?, category?, chapterNos?)`：
  1. 优先使用 `reportId`；未传时按 `conversationId` 调 `ReportTaskService.ensureForConversation` 自动创建任务；
  2. **不再要求 `lybm`**；如传了 `lybm` 且任务为 hybrid/旧流域模式，可按兼容逻辑记录；
  3. 文件落盘路径：`shreport/material/task/{reportId}/...`；旧路径 `shreport/material/{lybm}/...` 继续可读；
  4. 写 `sh_report_material(report_id, lybm?, lymc?, batch_no?, ...)`；
  5. 解析逻辑不变，解析完成后可触发 `ReportMetaInferenceService`（异步或由分析接口触发）；
  6. 返回结果补充 `reportId`、`reportName`（前端绑定）。
- `list(conversationId?, reportId?, lybm?, batchNo?)`：
  - 有 `reportId` 按 `report_id` 查；否则按旧 `lybm` 查；
  - 无 `reportId/lybm` 返回空或当前会话任务资料（建议优先 `reportId`）。
- `updateTags/delete/reparse/preview/readMaterialBytes`：
  - `requireOwned` 增加按 `reportId` 校验归属：资料必须属于当前任务/当前用户会话；
  - `readMaterialBytes(id, reportIdOrLybm)` 校验任务归属；Excel 原表抽取与预览继续可用。
- `requireOwned` 兼容旧 `conversationId + lybm` 校验。

#### 资料面板统计/覆盖度接口

- `MaterialReportAgentService.readyMaterialCount/unreadyMaterialCount/analysisSnapshot/analyzeNow` 增加 `reportId` 参数版本；无 `lybm` 时按资料所属任务查询；
- `GET /sh/report/material-agent/analysis?reportId=&conversationId=`；
- `POST /sh/report/material-agent/analyze` body 支持 `reportId/conversationId`；
- `POST /sh/report/material-agent/generate` 支持 `reportId`。

### 5.3 报告元信息识别（不依赖流域库）

新增 `ReportMetaInferenceService`：

1. **文件名规则**：
   - 提取括号内/全名中的 `XX小流域`/`XX流域`；
   - 提取区县（如“大通”）、年度（`2025`）；
2. **Excel 规则**：
   - 遍历 Sheet 名称与首行/前若干行；
   - 表号识别：`表\d+(\.\d+)?(-\d+)?`；
   - 抽取水系/流域名/村庄/乡镇/统计年度；标题中“北川河020小流域”优先；
3. **Word 规则/LLM**：
   - 文档标题、首段、页眉文字；历史山洪记录中的地名/年份；
4. **LLM 兜底（可选）**：把文件名+关键单元格/标题片段交给模型返回 JSON：`{reportName, watershedName, countyName, surveyYear, confidence, evidence}`；
5. 结果写入 `sh_report_task.report_name/watershed_name/county_name/survey_year/meta_json`；
6. 未识别 fallback：`资料报告_yyyyMMdd_HHmm`；界面允许修改；
7. 只匹配/提示 `sh_map_watershed` 候选作为可选关联，不自动绑定。

### 5.4 Excel 报告用表解析与章节表格 registry

扩展现有 `MaterialTableService`：

- 查询入口 `tablesForTask(reportId, chapterNo?)` / `tablesForChapter3(reportId)`：按 `report_id` 取已解析 Excel 资料，不再要求 `lybm`；
- 表格规范注册表从第 3 章扩展到通用 `TableSpec`：
  - 字段：`tableNo`（如 `3.2-2`/`4.1-1`）、`title`、`chapterNo`、匹配关键词/表号、`fallbackHeaders`、是否自动追加原表、是否要求照片列；
  - 第 3 章保留：`3.2-2`、`4.1-1`、`4.2-1`、`4.3-1`、`4.4-1`、`4.5-1`，原样保留全表数据并追加 `现场照片` 列（占位 `（待粘贴照片）`）；
  - 其他章节识别到的表（如 2.1-1、3.1-1、5.2-1 等）先作为「表格清单/表头摘要」进入提纲和写作提示词；是否整表追加可按表号配置/后续扩展；
- 提供 `tableSummaries(reportId)` 给覆盖度和面板展示；
- 原表精确解析逻辑复用：合并单元格展开、双行表头合并、无表头列推断、重复表头编号、保留全部数据行、Markdown 生成、幂等追加。

### 5.5 MaterialReportAgent 去流域化

#### 状态 `MaterialReportAgentState`

- 新增：`REPORT_ID`、`REPORT_NAME`、`REPORT_MODE`、`LINKED_LYBM`（可选）、`LINKED_LYMC`；
- 原 `LYBM/LYMC` 保留兼容但语义改为显示/可选关联：资料模式下 `lymc=reportName`，`lybm` 可空；
- 去掉「`lybm` 为空即阻塞」的约束。

#### 节点调整

| 节点 | 改造 |
|---|---|
| `prepare` | 优先按 `reportId` 校验任务并加载 ready 资料；无 `lybm` 不再阻塞；未传 reportId 时按会话确保 task；记录显示名称 `reportName`；`mode=hybrid` 才锁定数据指标，`material` 跳过 `ShReportMetricService.lockDataMetrics` |
| `analyze` | `evidenceService.analyzeAll(reportId,...)`；解析后触发/更新元信息识别（如尚未识别报告名） |
| `coverage` | `coverageService.buildCoverage(reportId,...)`；`material` 模式跳过数据包冲突检测，摘要标注「资料独立模式」；`hybrid` 模式保留冲突检测 |
| `plan` | 使用标准 7 章提纲 + 资料覆盖度/表格清单；不需要流域库 |
| `draft` | `MaterialChapterWriter` 接收 reportId/reportName/linkedLybm 可选；`material` 模式不建数据包，prompt 改为「本报告为资料独立模式，无一张图实测数据包，所有事实必须来自上传资料」；第 3 章仍确定性追加原表+照片列 |
| `verify` | 引用来源清单、证据束按 reportId；数据包仅 hybrid 注入 |
| `write_ch7` | 汇总前六章，不依赖流域 |
| `persist` | `MaterialChapterStore` 写 `report_id + batch_no + lymc=reportName`，`lybm=linkedLybm`（可空）；质检问题/指标带 reportId；推送 refresh 带 reportId/reportName |

#### 服务 `MaterialReportAgentService`

- `start(...)`：
  - 去掉 `lybm` 非空强制；必需条件改为 `reportId + 有 ready 资料`；
  - 锁 key 改为 `batchLock.tryLock(batchNo, reportId)`（或兼容 `lybm` 参数，统一业务 key）；
  - `materialCountReady`/`unready` 按 reportId；
  - 会话上下文写入 `materialAgent` 时带 `reportId/reportName`；
  - 支持 `chapterNo` 单章模式（用于工作台重新生成资料章节）；
- `analysisSnapshot/analyzeNow/markCancelled/readyMaterialCount/unreadyMaterialCount` 增加 reportId 版本；
- `cancel` 标记按 reportId/batchNo 取消。

#### 存储服务

- `MaterialEvidenceService`：所有资料/证据查询增加 `reportId` 分支；无 reportId 时旧 `lybm` 兼容；
- `MaterialCoverageService`：按 reportId/任务统计；
- `MaterialTableService`：按 reportId 取 Excel；
- `MaterialChapterStore`：saveChapter 接收 reportId，写/更新按 `report_id + batch_no + chapter_no`（旧流域调用按 `lybm + batch_no` 保留 overload）；QC issue/consistency 带 reportId；`loadChapterContents` 按 reportId/batch；`cancelGenerating` 同；
- `MaterialChapterStore` 的“重新生成单章”支持 `rewriteChapter(reportId, chapterNo, requirement)`，供章节面板调用。

#### 写作提示词

- 新增/调整 prompt 占位：
  - `materialModeNotice`：资料独立模式无数据包，禁止写不存在的数据包内容；
  - `hybridModeNotice`：资料 + 实测数据包，保持原有冲突规则；
  - `reportName` 替换原 `lymc` 展示；
- `RESOURCE` 第 3 章表清单与照片列要求保持。

### 5.6 路由与统一对话

`ShReportRouteExecutor`：

- `executeGenerateFromMaterials`：
  - 删除前置 `ensureWatershedForAction`；
  - 解析 `reportId`：`args.reportId` → `ctx.reportId` → 若 `conversationId` 存在则 `ReportTaskService.ensureForConversation`（自动基于已上传/待上传资料创建）；
  - 无 ready 资料 → 提示上传资料（不再提示选择流域）；
  - 批次：资料任务使用独立 `BM...` 批次（或 task.activeBatchNo），与旧 ai_flow `B...` 隔离；
  - 报告名：`task.reportName || inferredName || "资料报告"`；
  - 发送 `REPORT_REPORT_CONTEXT`（或扩展 `REPORT_WATERSHED` data）携带 `reportId/reportName/reportMode`；
  - `AGENT_ACTION` 携带 `reportId/batchNo/reportName`；
- `bindFromArgs`：资料模式不再要求 `watershedCode/watershed`；
- 路由参数 schema（Flyway）：
  - `flood_report_agent` `param_schema` 增加 `reportId`（string，可选）、说明 `generate_from_materials` 可不填 watershed；
  - `when_to_use`/`examples` 增加“根据上传资料生成报告（不指定流域）”；
  - 旧的 `watershed` 参数仅用于流域模式/显式关联；
- `report_material` 动作（list/delete/reparse/update）支持 reportId/当前任务上下文；
- `executeStatus/export/modify` 等如需操作资料任务章节，按 reportId/batchNo 解析，不强制 lybm。

会话上下文：
- `reportContext` 增加 `reportId/reportName/reportMode`；
- `applyBoundWatershed` 在切换到流域模式时保持旧行为；新建资料任务时清理旧流域字段（或仅切换 reportMode），避免两模式字段同时生效。

### 5.7 章节域接口与重新生成

`ShReportChapterController` / `ShReportGenerateService`：

- `list`：`batchNo` 或 `lybm` 或 `reportId` 至少一个；`report_id` 优先；返回字段增补 `reportId`；
- `qc/issues`：同；
- `download`：支持 `reportId`（或 `batchNo`），不要求 `lybm`；文件名使用报告的 `lymc/reportName`；
- `save`：支持 `reportId`/`batchNo`，`lybm` 可空；按 reportId 找 active batch；
- `regenerate`：
  - 读取目标章节记录（`gen_engine`）；
  - 若 `gen_engine=material_agent` 或 task.mode=material/hybrid → 走 `MaterialReportAgentService` 单章重写（按 reportId、chapterNo、auditNote，资料证据+原表+可选数据包）；
  - 否则保留旧 `ShReportGenerateService.generateChapter`（ai_flow）；
  - 同步处理 `batchLock`/并发控制；返回提示。
- `ShReportGenerateService.resolveBatchNo/currentBatchNo/listChapters/listQcIssues/saveChapter`：增加 `reportId` 分支或重载，保留旧 lybm 分支；
- `ShReportMaterialService.list` 供 ChapterPanel 重新生成弹窗使用时支持 reportId。

### 5.8 可选关联流域（hybrid）

- `linkWatershed(reportId, lybm, lymc)`：仅校验 `lybm` 存在与否按需，任务 `mode=hybrid`，任务写 lybm/lymc；
- 后续生成：`coverage`/`draft`/`verify` 启用数据包注入与冲突检测，`data_override` 规则不变；
- `unlinkWatershed(reportId)`：`mode=material`，清空 lybm/lymc；已生成章节不删除，重新生成按纯资料模式；
- UI 在任务头部提供「关联一张图流域（可选）」入口和模式徽标。

---

## 6. 前端详细改造

### 6.1 统一状态 `unifiedChatBridge.ts`

`UnifiedChatState` 增加：

```ts
reportId: string;
reportName: string;
reportMode: 'material' | 'hybrid' | 'watershed' | '';
```

- `applyReportContext` 支持下述字段；旧字段 lymb/lymc 保留；
- `applySessionMeta` / `restoreContext` 同步恢复；
- `AGENT_ACTION`/`REPORT_REPORT_CONTEXT` 更新状态；
- 新任务切换或会话切换时正确恢复/清空，避免旧流域信息残留。

### 6.2 `useReportSession.ts`

- 新增 `reportId`、`reportName`、`reportMode` 计算属性/状态；
- `boundWatershed` 仅作为 hybrid/流域兼容信息，不再作为资料模式前置条件；
- `canExport`：有章节且有 `reportId/batchNo`（或旧 lybm）即可；
- `loadChapters`：优先按 `reportId`（或 `batchNo`）查，后端返回 `reportName`；旧流域分支保留；
- `currentLymc()` → 优先 `reportName`，再 `boundWatershed.lymc` / 章节 lymc；
- `restoreContext`：恢复 `reportId/reportName/reportMode`，无 reportId 时保持旧 lybm 行为；
- 新增 `ensureMaterialTask` / `createMaterialTask` / `switchReportTask` 调用接口封装；
- 新增任务切换后的状态清空（chapters/issues/analysis），避免不同资料任务混显。

### 6.3 `ShMaterialPanel.vue`

- **移除「当前流域/未绑定流域」阻断栏**；改为「当前资料报告」头部：
  - 报告名显示（可编辑，保存后调用 task update）；
  - 模式徽标：`资料独立模式` / `已关联流域：XX（可选）`；
  - 按钮：`新建资料报告`（创建新任务，隔离不同项目）、可选 `关联一张图流域`；
- 空态：直接显示上传按钮/拖拽区；无报告任务时首次上传自动 `ensure` 创建；
- 上传按钮始终可用（无需绑定流域）；
  - 多文件上传全部归当前 reportId；上传响应回填 reportId/reportName；
  - 不再弹出流域切换/文件名匹配流域弹窗；如文件可识别流域名，仅提示/填入任务名称；
  - 支持文件/目录多选（沿用多选上传；可后续加目录选择）；
- 分析：
  - `GET analysis?reportId=...`；`POST analyze {reportId,...}`；
  - 覆盖度面板展示资料证据、表格命中（3.2-2、4.1-1～4.5-1）、缺口；不再显示流域未绑定；
  - 显示识别出的报告名/区县/年度（可编辑）；
- 生成：
  - `generateFromMaterials` 只校验 `readyCount` 与 reportId；确认框显示报告名，不显示流域；
  - 发送 `reportId` 作为 routeArgs，不传 `watershed/watershedCode`（hybrid 可选传 linked）；
  - 监听 `REPORT_REPORT_CONTEXT`/`REFRESH`/`materialAnalysis`；
- 资料卡片/标签/删除/重新解析全部带 reportId（或依赖当前任务）。

### 6.4 工作台其他组件

- `ReportToolbar.vue`：
  - 上下文显示 `reportName || boundWatershed?.lymc || '资料报告'`；去掉「未绑定流域」默认文案；
  - 显示任务切换/新建入口（可选）；
- `ChapterPanel.vue`：
  - 标题/空态/进度条显示优先 `reportName`；
  - `loadQcIssues/getChapterList/download/regenerate/save` 按 `reportId` 或 `batchNo`；
  - 重新生成弹窗和资料列表使用 reportId；
  - 缺失流域时不再禁用任何操作（章节存在即可）；
  - 导出 Word 按钮可见可用条件改为可导出章节存在；
- `AiChat / 悬浮窗`：
  - 显示报告任务名/模式（如需要）；
  - `REPORT_REPORT_CONTEXT`、`REPORT_PROGRESS`、`AGENT_ACTION` 处理新字段；
  - 对话“根据上传资料生成报告”不再要求流域。
- 旧流域模式 UI：仍可在 `boundWatershed` 存在时展示流域信息与旧操作，不影响资料任务。

---

## 7. 文件级改造清单

### 7.1 后端新增
- `org.jeecg.modules.airag.shreport.task.ReportTask` / `ReportTaskService` / `ReportTaskController`
- `org.jeecg.modules.airag.shreport.materialagent.ReportMetaInferenceService`（或放 task/material）
- 可能的 `MaterialReportAgentService.rewriteChapter(...)`

### 7.2 后端修改
- `ShReportMaterialService.java`：upload/list/update/delete/reparse/preview/readMaterialBytes 支持 reportId、lybm 可空、文件路径/归属校验
- `MaterialEvidenceService.java`：查询按 reportId 分支，保留 lybm 兼容
- `MaterialCoverageService.java`：按 reportId 统计；material 模式跳数据包冲突
- `MaterialTableService.java`：按 reportId 取 Excel；TableSpec 扩展至通用表→章节映射；`tableSummaries`
- `MaterialChapterWriter.java`：可选 linkedLybm；material 模式无数据包 prompt；reportName
- `MaterialChapterStore.java`：reportId 持久化/查询/单章重写保存/QC/指标
- `MaterialReportAgentState.java` / `Nodes.java` / `Runner.java` / `Service.java` / `Controller.java`：去 lybm 前置，reportId 贯穿，支持单章重写
- `ShReportRouteExecutor.java`：generate_from_materials 不走流域前置；reportId 参数/自动任务；SSE 新字段；history/route schema
- `ShReportChapterController.java`、`ShReportGenerateService.java`：reportId 支持、download/save/regenerate 分发
- `ShReportAgentService.java`（如有 contextSnapshot/ensureWatershed 联动）
- `MaterialReportSchemaInitializer.java`：新建表/加列/索引
- Flyway：下一个版本（如 `V3.9.6_12__material_report_task.sql`）更新 `ai_agent_route` 参数/示例/提示词
- 配置：`application-dev.yml` 可加 `shreport.material-task.enabled`（灰度/回滚）

### 7.3 前端修改
- `unifiedChatBridge.ts`
- `useReportSession.ts`
- `components/ShMaterialPanel.vue`
- `components/ChapterPanel.vue`
- `components/ReportToolbar.vue`
- `ShReportAssistant.vue`（事件/任务上下文/报告名）
- `ShReportAssistant.api.ts`（task API、analysis/upload/chapter/download 新参数）
- `views/super/airag/aiapp/chat/chat.vue` / `AiChat`（新事件/reportId 上下文）
- `reportEventBus.ts`（新增 reportContext/task 事件类型）

### 7.4 测试
- `MaterialTableServiceTest`（保留并扩展多章节表/无流域）
- 新增 `ReportTaskServiceTest`、`MaterialReportAgentNoWatershedTest`、`ReportMetaInferenceServiceTest`
- `ShReportRouteExecutorTest` 增加无流域 generate_from_materials / reportId 用例
- 前端测试：MaterialPanel 无绑定上传/生成、useReportSession reportId 加载/导出、ChapterPanel 报告名/重新生成

---

## 8. 分阶段执行任务清单

### 阶段 0：方案冻结与环境准备（0.5 天）
- [ ] 确认 `reportId` 字段命名、表名 `sh_report_task`、Flyway 版本号；
- [ ] 确认「新建资料报告」在会话内切换、保留旧任务；
- [ ] 确认 `material` 模式不调用数据包/流域指标锁定；
- [ ] 确认旧流域面板上传/补充策略（新前端默认走资料任务，旧 API 兼容 `lybm`）。

### 阶段 1：数据库与报告任务基础（2～3 天）
- [ ] 新增 `sh_report_task` DDL/索引；
- [ ] `sh_report_material`/`sh_report_chapter`/`sh_report_qc_issue`/`sh_report_metric` 加 `report_id` 列；
- [ ] 实现 `ReportTask`/`ReportTaskService`/`ReportTaskController`（ensure/create/switch/update/link/unlink/list/current）；
- [ ] 会话 `reportContext` 持久化 reportId/reportName/reportMode；`ShReportSessionStore`/`UnifiedChatSessionStore` 读取兼容；
- [ ] 单元测试：任务创建/切换/归属校验/旧上下文兼容。

### 阶段 2：资料上传/解析去流域化（2～3 天）
- [ ] `ShReportMaterialService.upload/list/update/delete/reparse/preview/readMaterialBytes` 支持 reportId，`lybm` 可空；
- [ ] 文件落盘 `shreport/material/task/{reportId}` 与旧路径兼容校验；
- [ ] `MaterialEvidenceService`/`MaterialTableService`/`MaterialCoverageService` 按 reportId 查询，兼容旧 lybm；
- [ ] 实现 `ReportMetaInferenceService`（文件名/Excel/Word 规则 + LLM 兜底），任务元信息落库/可编辑；
- [ ] 扩展 TableSpec 注册表：第 3 章六表完整原表+照片列；其他章节表识别/摘要；
- [ ] 测试：无流域上传 Excel/Word → 解析/覆盖度/自动报告名（北川河020小流域）。

### 阶段 3：资料 Agent 与章节域改造（3～4 天）
- [ ] `MaterialReportAgentState/Nodes/Runner/Service` 支持 reportId、无流域、material/hybrid 模式；
- [ ] `MaterialChapterWriter`/`MaterialChapterStore` 支持可选 linkedLybm、无数据包 prompt、reportId 落库；
- [ ] `persist`/QC/metric/一致性按 reportId 工作；
- [ ] `MaterialReportAgentService` 新增单章重写（工作台重新生成）；
- [ ] `ShReportChapterController` list/qc/download/save/regenerate 支持 reportId 与引擎分发；
- [ ] `ShReportGenerateService` reportId 分支（兼容旧 lybm）；
- [ ] 测试：纯资料 7 章生成（无流域库/无数据包）、章节审核/编辑/导出/重新生成资料章节。

### 阶段 4：路由、事件与前端（2～3 天）
- [ ] `ShReportRouteExecutor.generate_from_materials` 移除流域前置、支持 reportId/自动任务、新 SSE 字段；
- [ ] Flyway 更新 route 参数/示例/提示词说明“资料独立报告无需流域”；
- [ ] `unifiedChatBridge`/`useReportSession` 增加 reportId/reportName/reportMode，加载/导出/恢复按 reportId；
- [ ] `ShMaterialPanel` 改造：任务头部、报告名编辑、新建任务、可选关联流域、上传无需绑定、分析/生成按 reportId；
- [ ] `ChapterPanel`/`ReportToolbar`/`chat.vue` 适配无流域显示、导出、重新生成、新事件；
- [ ] 旧流域模式回归验证。

### 阶段 5：端到端验收与文档（1～2 天）
- [ ] 手工 E2E：空工作台 → 上传 `D:\一期数据\报告用表`（Excel+Word）→ 自动识别北川河020小流域 → 生成 7 章 → 第 3 章 6 表+照片列 → 审核/编辑/导出/重新生成；
- [ ] 回归：绑定流域旧流程、普通 ai_flow、多任务切换、会议历史、权限隔离；
- [ ] 更新 `doc/material-report-agent-plan.md`、`doc/material-report-task-plan.md` 实施状态；
- [ ] 可选开关/回滚方案确认。

**总预估：约 10～15 人日**

---

## 9. 验收清单

1. **无流域可用**：新会话/空工作台不显示「未绑定流域」阻断；直接上传 Excel/Word 成功；
2. **任务自动创建**：首次上传自动生成 `reportId`，工作台显示报告名（从资料识别，可改）；
3. **独立解析**：上传《报告中相关表格-...北川河020小流域...xlsx》《西宁四县历史山洪灾害.docx》后：
   - 资料全部 ready；
   - 报告名自动识别为「北川河020小流域」/可选修正；
   - 不依赖 `sh_map_watershed` 中是否有该流域；
4. **独立生成**：点「根据资料生成报告」不弹出流域选择；生成 7 章；
   - 第 3 章包含 3.2-2、4.1-1、4.2-1、4.3-1、4.4-1、4.5-1 完整原表及「现场照片」列；
   - 历史灾害 Word 内容进入第 5 章/相关证据，带来源引用；
   - 无依据数据写「暂无调查数据」，无编造；
5. **工作台闭环**：章节按 reportId 加载；编辑/审核/驳回/重新生成（资料 Agent 路径）/导出 Word 均成功，文件名使用报告名；
6. **任务隔离**：在同一会话新建第二个资料报告任务，切换任务后资料/章节互不混淆；
7. **可选 hybrid**：关联一张图流域后生成可叠加数据包；取消关联恢复纯资料模式；
8. **旧流程回归**：旧流域绑定报告、ai_flow 生成、流域资料上传/补充/重新生成仍正常；
9. **安全**：跨用户/跨任务不能读取/预览/删除资料；文件路径校验有效。

---

## 10. 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| `lybm` 在大量章节 SQL/前端逻辑中根深蒂固 | 改动漏点导致资料任务章节查不到/重新生成失败 | 以 `reportId` 为新主分支、`lybm` 兼容分支逐一改造并补测试；阶段 3 先完成章节域 |
| 资料任务与旧流域批次混用 | 串报告、串章节 | 新任务独立 batch/BM 前缀 + report_id 查询；切换任务清空旧上下文；保留旧数据只读 |
| 自动识别流域/报告名不准 | 报告标题不对 | 规则+LLM 兜底；展示置信度、可编辑；不自动绑定流域库 |
| Excel 模板表结构多样 | 漏表/漏列/图片列缺失 | 复用并扩展表头合并/合并单元格/表号映射；原表确定性追加；无匹配时用标准表头占位/人工标签 |
| 无数据包时部分章节内容变少 | 第 1/4/6 章数据不足 | 纯资料模式明确标注；从 Excel/Word 证据尽量抽取；可选关联一张图流域补充 |
| 资料 Agent 仍引用 ai_flow 或数据包 | 破坏独立性 | 新增 `mode=material` 分支跳过 `ShReportDataPacketService`/`ShReportMetricService`；代码路径检查 |
| 旧接口/旧数据兼容 | 回流风险 | `report_id` 可空；保留 `lybm + batch_no` 查询；旧会话不迁移强改；Flyway 幂等 |
| 文件存储权限/路径 | 资料越权 | `report_id` 归属校验 + `shreport/material/` 路径白名单 + 现有 SSRF/大小/扩展名校验 |

---

## 11. 需要保持兼容的现有能力

- 普通流域报告：`flood_report_agent.generate / modify / outline / confirm_outline / status / export`；
- 流域模式章节生成图 `ShReportGraphRunner` 与 ai_flow 7 章流程，不改动其流程文件；
- 流域资料上传/补充/标签/预览/删除/重解析（旧接口带 `lybm`）；
- 统一会话存储与旧历史迁移；
- 第 3 章原表写入及 `现场照片` 列、Word 横版表渲染；
- 现有报告图拓扑与 SSE 事件兼容（新增字段不破坏旧前端消费）。