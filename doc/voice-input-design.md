# 通用 AI 对话窗口「语音输入」详细设计文档

> 状态：待评审 / 可直接实施
> 适用工程：JeecgBoot（`jeecgboot-vue3` + `jeecg-boot-module-airag`）
> 关联入口：通用 AI 对话窗口（悬浮助手与 `/ai` 页面共用 `chat.vue`）

---

## 0. 评审结论（已确认）

| 序号 | 决策 | 说明 |
|---|---|---|
| D1 | **仅使用火山方舟语音模型，系统配置生效即用** | 不在前端提供模型选择；后端直接读取当前已激活的语音模型配置（`airag_model`，`model_type='VOICE'`，`activate_flag=1`），识别用其中的 ASR 能力。前端通过能力探测接口决定按钮可用性。 |
| D2 | **整段识别 + 追加语义 + 整段纠错** | 语音会话内保留完整音频；每次停止录音都上传「当前会话完整音频」，由模型整段重新识别，用最新完整结果**替换**输入框中该语音会话占用的文本区间，从而同时实现追加语义与整段纠错。前端取消自动发送。 |
| D3 | **先加限制** | 单次录音 ≤ 60s、单会话累计 ≤ 120s、单文件 ≤ 10MB、输入框上限 4000 字、每用户识别频控 10 次/分钟、短按 < 300ms 丢弃。 |
| D4 | **保留撤销与重试** | 回填成功后 5s 内提供「撤销」；识别失败保留本次音频 Blob，支持一次内存重试（30s 有效）。 |

---

## 1. 需求分析

### 1.1 功能点

| 编号 | 功能点 | 说明 |
|---|---|---|
| F1 | 语音按钮 | 位于输入工具栏发送按钮前；点击开始/停止录音 |
| F2 | 语音采集 | 浏览器麦克风采集 16kHz 单声道 PCM，实时音量反馈与计时 |
| F3 | 整段语音识别 | 每次停止录音上传当前会话完整音频，服务端调用火山 ASR 模型返回整段文本 |
| F4 | 追加语义 | 同一语音会话内可多次续说，音频与文本持续累积，生成一段连续文本 |
| F5 | 整段纠错 | 每次重识别基于完整音频重新出字，替换会话区间文本，修正前序识别错误；并支持手动触发「整段纠错」 |
| F6 | 文本回填 | 用识别结果替换输入框中该语音会话的文本区间；不自动发送；自动聚焦、光标定位 |
| F7 | 状态与反馈 | 待机 / 请求权限 / 录音中 / 识别中 / 成功 / 失败，录音条展示波形、计时、操作提示 |
| F8 | 权限与降级 | 无权限、无设备、非 HTTPS、浏览器不支持、ASR 模型未配置时降级为纯文字输入 |
| F9 | 取消与清理 | Esc/取消、切会话、关悬浮窗、路由离开、组件卸载时停止采集并 aborted 在途请求 |
| F10 | 撤销与重试 | 回填后 5s 撤销；识别失败一次内存重试（30s 有效） |

### 1.2 主交互流程

1. 用户点击麦克风 → 检查安全上下文、浏览器能力与 ASR 可用状态。
2. 请求麦克风权限并建立音频采集（`AudioContext` + `AudioWorklet`，16kHz 单声道）。
3. 进入录音态：按钮变强调色并呼吸，录音条显示波形、计时与「点击停止 / Esc 取消」。
4. 用户再次点击或达到单次 60s 上限 → 停止采集，将**本次语音会话的完整 PCM 音频**编码为 WAV。
5. 上传 `POST /airag/voice/recognize`（multipart），按钮/录音条显示「识别并纠错中…」。
6. 后端按生效语音模型配置调用火山方舟 ASR（`bigmodel_nostream`）整段识别，返回整段文本。
7. 前端校验语音会话文本区间未被用户手改后，用返回文本替换该区间；光标移至末尾并聚焦；按钮回待机。
8. 用户可继续点击麦克风续说（同一会话，追加语义 + 整段纠错），或手工编辑后发送。

### 1.3 关键边界摘要

短按误触、静音/识别为空、单次超 60s、会话累计超 120s、识别超时、权限拒绝/撤回、无麦克风/设备被占用、非 HTTPS、旧浏览器、iframe 未授权、AI 回复中（`loading` / 输入框 readonly）、录音或识别中切会话/关窗/卸载、连续点击、识别期间用户发送消息或手改文本、输入框已有选区/超长、ASR 模型未配置、上游报错/限流。

---

## 2. 功能概述

**目标**：在通用 AI 对话窗口发送按钮前新增语音按钮，基于**系统已生效的火山方舟语音模型**完成「语音采集 → 整段识别 → 追加与纠错 → 文本回填」闭环。

**范围**：
- 前端改动：
  - `jeecgboot-vue3/src/views/super/airag/aiapp/chat/chat.vue`：工具条按钮、录音反馈条、回填与撤销、状态接线
  - 新增 `jeecgboot-vue3/src/views/super/airag/aiapp/chat/useVoiceInput.ts`：权限、采集、会话音频、状态机、上传、取消
  - 新增 `jeecgboot-vue3/src/views/super/airag/aiapp/chat/voice.api.ts`：识别接口、能力探测
  - `jeecgboot-vue3/src/views/dashboard/ai/aiAssistantTheme.less`：悬浮窗玻璃风格与紧凑模式样式
- 后端改动：
  - `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/voice/`：
    - `VoiceController` 新增 `/airag/voice/recognize`、`/airag/voice/asr/status`
    - 新增 `vo/VoiceRecognizeResultVo`、`SpeechRecognizer` 适配器接口、`VolcengineAsrAdapter`
    - `VoiceServiceImpl` 新增整段识别与模型解析逻辑；`VoiceApiHelper` 或新增 `AsrApiHelper` 承载火山 ASR 调用
- 复用现有：`AiragDefaultModelService`、`LLMConsts.MODEL_TYPE_VOICE`、`airag_model` 模型配置、现有登录鉴权与 `Result` 响应。

**非目标**：实时流式出字（`bigmodel_async` 边录边显）、语音直接发送消息、前端选模型、TTS 回放对话。

---

## 3. 界面与交互设计

### 3.1 按钮位置与样式

- 位置：`chat.vue` 输入工具栏 `.right-actions` 中，**紧挨发送按钮之前**（模型芯片/Token 圆环/停止按钮之后）。
- 使用独立类名 `voice-btn`，不要复用 `sendBtn`（悬浮窗主题 `.right-actions .sendBtn` 会把发送按钮渲染成实心主按钮，语音按钮应保持次级图标风格）。
- 规范：28–30px 命中区域、图标 16–18px、圆角 8px、hover 浅底；与 `webSearchBtn`/图片按钮风格一致；悬浮窗使用玻璃色系。
- 图标与提示：
  - idle：麦克风图标，tooltip「语音输入」
  - recording：麦克风激活图标 + 红色/主题强调色，tooltip「停止录音」
  - processing：加载图标，tooltip「识别中…」
  - disabled：置灰，tooltip 说明原因（`AI 回复中` / `语音识别未配置` / `当前环境不支持语音输入`）
- 多尺寸一致：
  - 悬浮窗紧凑模式（`.ai-assistant-float.ai-assistant-theme--compact`）与 `.toolbar-compact` 下仅显示图标、尺寸 26–30px，不新增换行、不溢出；
  - 最大化与 `/ai` 页一致；主题覆盖写在 `aiAssistantTheme.less` 的 `.textarea-action-bar` 段。
- 禁用条件：`loading`（输入框 `readonly`）、`!supported`、`!asrAvailable`；录音中禁用发送按钮（`processing` 时可发送）。

### 3.2 状态机

```
idle ──click──▶ requesting ──ok──▶ recording ──stop / 60s──▶ processing ──ok──▶ idle（替换会话文本）
                    │                  │                         │
                    └─deny/err─▶ idle  ├─Esc/取消─▶ idle        └─error─▶ idle（提示 / 可重试）
                                       └─cut─▶ idle
```

| 状态 | 语音按钮 | 发送按钮 | 输入框 | 反馈 |
|---|---|---|---|---|
| `idle` | 麦克风，hover 浅底 | 正常（`!prompt` 禁用） | 正常 | tooltip「语音输入」 |
| `requesting` | 加载中，禁用 | 正常 | 正常 | 首次授权等待 |
| `recording` | 强调色/红色 + 呼吸圈，`aria-pressed=true` | **禁用**（避免半截输入） | 可编辑（建议允许，编辑会结束当前语音会话） | 录音条：波形 + `00:12 / 01:00` + 「点击停止，Esc 取消」 |
| `processing` | 加载中，禁用 | 可正常使用 | 可编辑 | 录音条/按钮旁「识别并纠错中…」；本次音频保留用于一次重试 |
| `success` | 回到 idle | 正常 | 自动聚焦、光标置于插入文本末尾 | 5s 内「撤销」Toast |
| `error` | 回到 idle | 正常 | 不变 | 明确错误提示；可重试一次（使用保留的 Blob） |

**交互细则**
- 点击切换录音；`Esc` 取消（不调用接口、丢弃本次采集内容）；键盘 `Enter/Space` 可操作；焦点外框保留。
- 录音时长 < 300ms 视为误触：提示「说话时间太短」，不上传。
- 录音进行中用户点击发送按钮：按钮禁用，并 tooltip「请先结束录音」。
- 识别期间用户发送了消息（`prompt` 被清空）：结果不再回填此输入框，转为追加到新的输入框末尾（不打断发送），并提示一次。
- 用户手动修改了语音区间的文本、切换会话、关闭悬浮窗、路由离开、组件卸载、页面隐藏：结束/冻结当前语音会话，停止麦克风，`abort` 在途请求并丢弃结果。
- `visibilitychange` 到 hidden：取消录音并释放设备（避免后台长期占用麦克风）。

### 3.3 录音反馈与无障碍

- 录音反馈条（位于输入框上方或工具栏上方浮层，不挤压输入框高度）：
  - 红色录音点 + 实时波形（由采集音量 RMS 驱动 CSS 变量；`prefers-reduced-motion` 时关闭动画）
  - 计时 `mm:ss`，上限提示 `60s`；已累计会话时长时显示「本次会话已录 xx 秒 / 120 秒」
  - 操作：「取消」（Esc）、「停止并识别」（主按钮）
  - 有语音会话文本时提供「整段纠错」按钮（重新上传会话完整音频并整段识别）
- 无障碍：`aria-label`、`aria-pressed`、`aria-live="polite"` 播报「开始录音 / 识别中 / 已插入文本 / 识别失败」。
- 视觉：录音中按钮不得只靠颜色表达状态，需叠加波形/脉冲或图标变化。

---

## 4. 语音识别模型接入方案（火山方舟）

### 4.1 模型配置来源（系统配置，无界面选择）

- 复用 `airag_model` 表与模型管理页面已预置的 `VOLCENGINE_VOICE` 配置：
  - 模型类型 `VOICE`，ASR 模型：`doubao-seed-asr-2.0`（`type=asr`）
  - `baseUrl`：`wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_async`
  - 凭证中 `resourceId=volc.seedasr.sauc.duration`、`apiKey`（Agent Plan 专属 API Key）
  - 说明文案见 `jeecgboot-vue3/src/views/super/airag/aimodel/components/model.json` 与 `model.data.ts`
- **整段识别使用同协议的非流式接口**：`wss://openspeech.bytedance.com/api/v3/plan/sauc/bigmodel_nostream`（与 `bigmodel_async` 同域名/同鉴权，仅路径不同）；若模型中 baseUrl 指向 `bigmodel_async`，后端按 `bigmodel_nostream` 转换。
- 后端 ASR 模型选择规则（按优先级）：
  1. 生效的默认语音模型中带 ASR 能力者（`modelName` 含 `asr` / 凭证 `resourceId` 含 `seedasr` / 参数 `type=asr`）；
  2. 若默认语音模型只有 TTS（如 `doubao-seed-tts-2.0`），则在已激活 `VOICE` 模型中找 ASR 能力模型；
  3. 找不到 → 返回 `40401 ASR_NOT_CONFIGURED`；前端隐藏/置灰按钮并提示管理员配置。
- 新增 `GET /airag/voice/asr/status`：返回 `{ enabled, provider, maxDurationSec, maxSessionSec, maxSizeMB, maxTextLength, rateLimitPerMin }`，前端初始化与切换窗口时探测（缓存 5 分钟），决定按钮是否可用与限制常量。
- 不在前端新增任何模型选择器；模型变更只影响后端下一次识别调用。

### 4.2 音频采集与编码（前端）

为保证「整段重新识别 + 整段纠错」，前端不再使用 MediaRecorder 片段拼接，而是采集**原始 PCM**并自行编码 WAV：

1. `getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } })`；`OverconstrainedError` 时降级 `{ audio: true }`。
2. 创建 `AudioContext({ sampleRate: 16000 })`（不支持时用默认采样率并重采样到 16000）；`AudioWorkletNode` 接收 `Float32Array`（旧 Safari 退回 `ScriptProcessorNode`）。
3. 每帧转 Int16、按会话累积到 `sessionChunks: Int16Array[]`，同时计算 RMS 用于音量反馈。
4. 停止录音时：将当前**语音会话全量 PCM**（含本次）拼成 16kHz/16bit/单声道 WAV（44 字节头 + 数据），生成 Blob（`audio/wav`）。
   - 60s ≈ 1.92MB，120s ≈ 3.84MB，满足 10MB 上限；
   - 若浏览器无法使用 AudioWorklet/ScriptProcessor，则降级为 MediaRecorder（webm/ogg/mp4），此时仅支持单段识别 + 追加，不提供整段纠错，并在 UI 提示「当前浏览器仅支持单段语音识别」。
5. 释放：停止/取消/出错/卸载时 `stream.getTracks().forEach(t => t.stop())`、断开节点、`audioContext.close()`、清空 `sessionChunks`。
6. 上传：`multipart/form-data`，携带现有鉴权头（`getHeaders()`），`timeout=45000ms`，`AbortController` 支持取消。

### 4.3 语音会话模型（追加语义 + 整段纠错）

前端维护语音会话对象：

```ts
interface VoiceSession {
  id: string;
  start: number;      // 会话文本在 prompt 中的起始下标
  end: number;        // 结束下标
  text: string;       // 最近一次整段识别结果（= prompt.slice(start, end)）
  durationMs: number; // 已累计音频时长
  segmentCount: number;
}
```

规则：
- **开始**：`idle` 点击录音时，若不存在可延续会话，则记录当前光标/选区位置作为会话起点；选区存在时替换选区（`start=selectionStart, end=selectionEnd`，原选区文本作为被替换内容）。
- **追加语义**：同一会话内再次点击录音，音频继续累积在 `sessionChunks`；停止后上传**会话全部音频**，返回完整文本。
- **整段纠错**：每次识别返回的整段文本替换 `prompt[start, end]`（前提前述文本未被人为修改），因此新一次识别会基于完整上下文修正前序错误；手动点击「整段纠错」也会重新上传会话完整音频重识别并替换。
- **会话延续条件**（满足全部才续用同一会话）：
  1. `prompt.slice(start, end) === session.text`（语音区间未被用户手改）；
  2. 会话累计时长未超 120s；
  3. 用户未发送消息、未切换会话、未关闭窗口。
- **会话冻结**：用户手改语音区间文本、输入框清空（发送）、切换会话、超累计时长后，`sessionChunks` 清空、会话置空；下次录音从当前光标开始新会话（新结果仅追加，不覆盖旧文本）。
- **容量与成本控制**：单次 ≤ 60s、会话累计 ≤ 120s；达到会话上限时提示「单次语音输入累计已达 2 分钟，请先发送或清空后重新开始」并禁用继续续说，仅可新开会话。
- 可选增强（取决于火山接口支持）：请求中透传 `context`（前一次整段文本/热词），辅助同音字与专有名词纠错；后端适配器以 `context` 字段透传，不支持时忽略。

### 4.4 后端接口契约

#### 4.4.1 整段识别
`POST /airag/voice/recognize`，`Content-Type: multipart/form-data`，需登录鉴权。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `file` | File | 是 | 当前会话完整音频（WAV；降级模式为 webm/ogg/mp4），≤10MB |
| `format` | string | 否 | `wav` / `webm` / `ogg` / `mp4`，后端以扩展名+MIME+魔数综合校验 |
| `language` | string | 否 | 默认 `zh` |
| `context` | string | 否 | 会话已有文本/热词，用于纠错上下文（可选） |
| `sessionId` | string | 否 | 语音会话 ID（日志追踪） |
| `segmentIndex` | number | 否 | 第几次续录（日志追踪） |
| `appId` / `conversationId` | string | 否 | 业务上下文 |
| `clientRequestId` | string | 否 | 链路追踪/幂等 |

响应：
```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "text": "帮我生成大崖沟流域的整份调查报告",
    "durationMs": 4600,
    "language": "zh",
    "model": "doubao-seed-asr-2.0",
    "requestId": "asr-20261221-xxxx"
  }
}
```

#### 4.4.2 能力与限制探测
`GET /airag/voice/asr/status` → `Result<AsrStatusVo>`：
```json
{
  "success": true,
  "code": 200,
  "result": {
    "enabled": true,
    "provider": "VOLCENGINE_VOICE",
    "model": "doubao-seed-asr-2.0",
    "maxDurationSec": 60,
    "maxSessionSec": 120,
    "maxSizeMB": 10,
    "maxTextLength": 4000,
    "rateLimitPerMin": 10,
    "formats": ["wav", "webm", "ogg", "mp4"]
  }
}
```
`enabled=false` 时前端隐藏语音按钮或置灰并在 tooltip 说明「未配置语音识别模型」。

#### 4.4.3 错误码

| code | 含义 | 前端提示 |
|---|---|---|
| 40001 | 音频格式/魔数不合法 | 录音格式不支持，请重新录制 |
| 40002 | 音频为空/过短/超过时长限制 | 录音无效或过长，请重新录制 |
| 40003 | 识别结果为空 | 未识别到有效语音，请靠近麦克风重试 |
| 40401 | 未配置 ASR 模型 | 语音识别暂未配置，请使用文字输入 |
| 41301 | 文件过大 | 录音过大，请缩短时长 |
| 42901 | 频率超限 | 操作过于频繁，请稍后再试 |
| 50201 / 50401 | 上游失败 / 超时 | 语音识别服务暂不可用，请重试或文字输入 |

### 4.5 火山方舟 ASR 适配器

`SpeechRecognizer` 接口：`recognize(byte[] audio, String format, String language, String context)` → `RecognizeResult(text, durationMs, requestId, rawModel)`。

`VolcengineAsrAdapter` 实现要点：
- 读取生效 ASR 模型的 `apiKey`、`resourceId`、`modelName`；WS 地址使用 `bigmodel_nostream`（若配置为 `bigmodel_async` 则替换路径末段）。
- 连接头：`X-Api-Key: {apiKey}`（实测：Agent Plan 语音接口使用 `Authorization: Bearer` 会在握手阶段返回 HTTP 400，必须用 `X-Api-Key`）、`X-Api-Resource-Id: {resourceId}`（`volc.seedasr.sauc.duration`）、`X-Api-Request-Id: {uuid}`。
- 协议：WebSocket 二进制协议——建立连接后发送 full client request（JSON 初始配置：音频格式/采样率/声道、模型名、结果类型等；音频为 WAV 时后端剥离 44 字节头后按 PCM 16k 发送或按供应商要求直接发 WAV，以实测为准），随后按 8–16KB 分帧发送音频，最后发送结束帧；读取服务端响应帧（gzip 解压）并解析 `result.text`，拼接最终整段文本；正常关闭连接。
- 超时：连接 10s、总请求 45s；对网络抖动重试 1 次（不重试业务错误）；完整错误日志记录 `requestId`，不记录音频正文。
- 音频规范化：优先直接发送 wav；若降级模式为 webm/ogg/mp4 或供应商要求 pcm/ogg，使用项目已有 FFmpeg 能力转 16k/单声道 WAV/PCM；临时文件只在临时目录生成并在 `finally` 删除，不落 `upload/voice` 业务目录。
- 隐私：音频不持久化、不做二次训练用途；`requestId` 仅用于排障。

### 4.6 识别结果处理

- 规范化：`trim()`、合并连续空白、去除首尾异常控制字符；保留标点；中文不额外补空格；
- 空结果 → `40003`，前端不改输入框；
- 超长：结果 > 4000 字时截断并返回 `truncated=true`，前端提示；
- 多语言：支持中文、英文、中英混合；不强制大小写；
- 识别文本只作为普通文本回填，不自动发送、不解析其中的指令。

---

## 5. 输入框文本回填逻辑

### 5.1 会话区间替换
1. 录音开始时记录 `start/end`（选区起点；无选区则为当前光标位置，起止相同）。
2. 返回整段文本 `newText` 后：
   - 若 `prompt.slice(start, end) === session.text`（或首次插入时区间为空/原选区文本）→ 用 `newText` 替换 `prompt[start, end]`，更新 `session.end = start + newText.length`、`session.text = newText`；
   - 若区间已被手改（watch 检测到非回填写入）→ 不覆盖用户编辑；将旧会话冻结，新文本追加到光标/末尾（视作新会话起点）；
   - 若识别期间用户发送导致 `prompt` 被清空 → 结果追加到新输入框末尾并提示一次；
   - 若开始时有选区但用户已改/已发送 → 退化为末尾追加。
3. 智能拼接（仅新会话追加时）：插入点与相邻英文/数字之间无空白时补一个空格；中文标点不补。
4. 回填后：光标置于插入文本末尾、`nextTick` 聚焦 `a-textarea`、触发 autoSize 重新计算；不触发 `handleSubmit`。

### 5.2 撤销
- 每次回填前保存 `prompt` 与选区快照；成功后弹出 5s Toast「已填入语音识别结果」+「撤销」按钮（`message.info({ duration: 5, btn: '撤销' })`）。
- 点击撤销恢复上一状态并同步更新/清空 `VoiceSession` 区间；超时不处理。

### 5.3 输入限制与 IME
- 输入框总长上限 4000 字（与后端口径一致）；插入后超限截断并提示「已达到输入长度上限，部分内容未插入」。
- 输入法组词中（`compositionstart` 至 `compositionend`）延迟到结束后再回填，避免打断输入。
- `loading` 时按钮禁用；若极端情况下有返回结果，不自动回填并丢弃。

---

## 6. 权限与降级策略

### 6.1 前置检测

| 检测项 | 判定 | 处理 |
|---|---|---|
| 安全上下文 | `window.isSecureContext` | 不满足：按钮禁用，tooltip「语音输入需要 HTTPS 环境」 |
| 采集能力 | `navigator.mediaDevices?.getUserMedia` + (`AudioWorklet` 或 `ScriptProcessor`，可降级 `MediaRecorder`) | 都不满足：隐藏/禁用 +「当前浏览器不支持语音输入」 |
| 服务端 ASR | `GET /airag/voice/asr/status` | `enabled=false`：隐藏或禁用，tooltip「未配置语音识别模型」 |
| iframe 策略 | 父级 `allow="microphone"` | 授权失败按权限错误提示 |

### 6.2 `getUserMedia` 错误映射

| 错误 | 原因 | 提示 | 处理 |
|---|---|---|---|
| `NotAllowedError` | 拒绝/策略禁止 | 请在地址栏允许麦克风权限后重试 | 回 idle，像素级保留输入 |
| `NotFoundError` | 无麦克风 | 未检测到可用麦克风 | idle |
| `NotReadableError` | 设备被占用/异常 | 麦克风被其他程序占用或无法访问 | idle |
| `OverconstrainedError` | 约束过严 | 自动放宽约束重试 | 重试 |
| `SecurityError` | 非安全环境/策略 | 需要 HTTPS 或允许权限 | idle |
| `AbortError` | 系统中断 | 录音被中断，请重试 | idle |

### 6.3 降级总原则
- 任何失败均不破坏输入框已有内容与文字发送能力；
- 录音中权限被收回/设备拔出：监听 `track.onended`/`onmute`，立即停止并提示；
- 不支持 AudioWorklet 的旧浏览器降级为 MediaRecorder 单段模式（追加可用、整段纠错不可用并提示）；
- 不引入浏览器原生 SpeechRecognition 作为默认降级（企业内网外部依赖与隐私风险）。

---

## 7. 异常与边界场景处理

| 场景 | 处理 |
|---|---|
| 短按（<300ms） | 本地丢弃，不请求接口，提示「说话时间太短」 |
| 静音/识别为空（40003） | 不改输入框，提示「未识别到有效语音」 |
| 单次录音达 60s | 自动停止并上传整段音频 |
| 会话累计达 120s | 禁止继续续录，提示先发送/清空再新开会话 |
| 录音中 Esc / 取消 / 关闭录音条 | 停止并丢弃本次采集，不调用接口 |
| 录音中切会话/关悬浮窗/路由离开/卸载 | 停止 track、abort 上传、清空会话、丢弃结果 |
| 标签页切后台（hidden） | 取消录音并释放设备 |
| `loading=true`（AI 回复中） | 语音按钮禁用；若正在录音则取消 |
| 录音中点击发送 | 发送按钮禁用 |
| 识别中点击发送/切换会话 | 校验会话与区间，结果按 5.1 退化处理或丢弃 |
| 用户手改语音区间文本 | 语音会话冻结，下次录音新开会话追加；整段纠错不再覆盖手改内容 |
| 连续快速点击麦克风 | 仅 `idle` 可进入 `requesting/recording`，其余忽略（防抖） |
| 多标签页同时录音 | 依赖系统麦克风互斥，另一侧报 `NotReadableError` 提示 |
| 网络断开/上传中断 | 保留 Blob 支持一次 30s 内存重试，提示可重试 |
| 401/403 | 提示登录失效，回 idle |
| 429 | 提示稍后再试，按钮 30s 内禁用 |
| 5xx/超时（50401） | 提示服务不可用，可重试或文字；记录 requestId |
| ASR 模型未配置/被删 | 按钮隐藏/置灰，不出现点击后报错 |
| 识别结果异常字符 | 仅纯文本写入 textarea，不执行；提交沿用原有链路 |
| 已有选区/超长输入 | 选区替换；超 4000 字截断并提示 |
| IME 组词中 | 等 `compositionend` 后再回填 |
| Safari/iOS | `getUserMedia` 必须在用户手势内触发；AudioContext 采样率不支持时重采样到 16k |
| 悬浮窗窄模式/小屏 | 仅图标按钮、命中区域 ≥26px；录音条自适应不撑破输入区 |

---

## 8. 限制与配置

| 项 | 默认值 | 说明 |
|---|---|---|
| 单次录音时长 | 60s | 到时自动停止并识别 |
| 会话累计时长 | 120s | 超限禁止续录，提示新开会话 |
| 单文件大小 | 10MB | 前端预检 + 后端校验 |
| 输入框上限 | 4000 字 | 与现有输入、回填统一 |
| 频率限制 | 10 次/分钟/用户 | Redis `airag:voice:asr:rate:{userId}`，超限 42901 |
| 短按阈值 | 300ms | 小于则本地丢弃 |
| 前端上传超时 | 45s | `AbortController` |
| 后端上游超时 | 连接 10s / 总 45s | 网络类错误重试 1 次 |
| 重试窗口 | 30s | 仅保留本次 Blob 在内存中 |
| 撤销窗口 | 5s | Toast 按钮 |

限制值由 `/airag/voice/asr/status` 下发（前端不写死或仅作兜底常量），后续调整无需发版。

---

## 9. 测试要点

### 9.1 单元测试（前端）
- `useVoiceInput` 状态机合法/非法迁移（重复点击、录音中发送、取消、卸载、hidden）。
- PCM→WAV 编码正确性（头信息、16k/单声道/16bit、时长计算）；AudioContext 重采样误差。
- 语音会话：区间替换、续录累积、整段纠错替换、手改检测冻结、发送后追加、选区替换、IME 等待。
- 撤销快照/恢复；错误码→提示映射；单次/会话超时自动停止；限制常量读取。

### 9.2 组件与交互测试（mock 采集与接口）
- 按钮位置在发送按钮前；idle/requesting/recording/processing/error 展示与禁用态；`aria` 属性。
- 录音条计时、波形、取消、整段纠错、Esc、键盘操作。
- `loading` 禁用、compact/最大化布局不换行不溢出、玻璃主题样式一致。
- 成功回填聚焦不自动发送；失败不动原文本；撤销 Toast 生效。

### 9.3 后端与接口测试
- 鉴权、格式/魔数校验、大小/时长校验、空音频、非 WAV 降级格式、限流、并发请求。
- 模型选择：默认语音模型为 ASR / 仅 TTS 时回退查找 ASR / 无 ASR 时 40401 / 模型停用。
- 火山适配器桩：成功（中文/英文/混合/带标点）、鉴权失败、超时、畸形包、gzip 解析、上下文透传。
- 临时文件清理、日志不含音频正文、`requestId` 全链路透传。

### 9.4 端到端（Playwright/人工）
- 全流程：授权→录音→第一次识别→续说→整段纠错→手改→再录→发送。
- 边界：短按、60s 自动停、120s 会话上限、Esc、切会话、关窗、卸载、离线、429、5xx、权限拒绝/撤回、无麦克风、非 HTTPS、iframe 权限、旧浏览器降级、多标签页。
- 跨端：Chrome/Edge/Firefox/Safari、iOS Safari、Android Chrome、桌面/悬停窗/最大化/小屏。

### 9.5 无障碍、性能与回归
- 键盘全流程、屏幕阅读器播报、`prefers-reduced-motion`、状态不只靠颜色。
- 连续 10 次续录无内存/设备泄漏；识别 p95 时延；流式回复期间不卡顿。
- 回归：发送/停止、上传图片文件、模型芯片/弹层、Token 圆环、历史会话样式与动画。

---

## 10. 实施清单（供新对话直接执行）

### 10.1 前端
1. 新增 `voice.api.ts`：`getAsrStatus()`、`recognizeSpeech(blob, { format, language, context, sessionId, segmentIndex, appId, conversationId, clientRequestId }, signal)`（multipart + `getHeaders()`，`timeout=45s`）。
2. 新增 `useVoiceInput.ts`：能力检测、权限、PCM 采集（AudioWorklet→ScriptProcessor→MediaRecorder 降级）、WAV 编码、音量、计时、上限、状态机、会话音频、上传/取消/重试、资源释放。
3. `chat.vue`：
   - 模板：`.right-actions` 发送按钮前新增 `.voice-btn`；输入区新增录音反馈条（波形/计时/取消/停止/整段纠错）。
   - 脚本：接入 `useVoiceInput`；`handleSubmit` 附近增加回填/撤销与 `loading` 联动；监听 `prompt` 手改、`visibilitychange`、`onBeforeUnmount`。
   - 样式：`.voice-btn` 与录音条样式、`.toolbar-compact` 适配。
4. `aiAssistantTheme.less`：悬浮窗 `.voice-btn`、录音条玻璃风格与 hover/active 态，保证紧凑模式一致。

### 10.2 后端
1. `VoiceController`：新增 `POST /airag/voice/recognize`（multipart）与 `GET /airag/voice/asr/status`。
2. 新增 `AsrStatusVo`、`VoiceRecognizeResultVo`、`SpeechRecognizer` 接口与 `VolcengineAsrAdapter`。
3. `VoiceServiceImpl`：`recognizeSpeech(...)` — 校验、限流、模型选择、调用适配器、结果规范化、错误映射；临时文件清理。
4. 模型选择复用 `AiragDefaultModelService` / `LLMConsts.MODEL_TYPE_VOICE`，解析 `apiKey`、`resourceId`、`baseUrl`、`modelName`；`bigmodel_async → bigmodel_nostream`。
5. 音频格式校验与（如需要）FFmpeg 转码；错误码常量与 `Result.error` 映射。

### 10.3 联调验收
- 生效的火山 ASR 模型可完成整段识别；
- 同一会话续说能追加且整段纠错替换正确；
- 限制、权限降级、错误提示、撤销/重试、清理与回归项全部通过。
