# 通用智能体新建对话导航与新手引导 — 开发实现文档

> 状态：已与用户确认方案，待实现
> 适用仓库：`C:\Users\chenhao\.zcode\worktrees\e65a\JeecgBoot`（当前 worktree）
> 关联设计：`doc/agent-intent-router-design.md`、`doc/general-agent-shreport-unified-chat-plan.md`
> 最新 Flyway 版本（实现前需再次确认）：`V3.9.6_9__material_report_agent.sql`，本功能新增 `V3.9.6_10__agent_guide_navigation.sql`

---

## 1. 背景与已确认结论

在通用 AI 对话框（全局悬浮窗 `AiAssistantFloat` 与 `/dashboard/ai`，共用 `AiChat.vue` / `chat.vue`）中，用户新建空对话时目前只看到欢迎语（`prologue`）和底部 `presetQuestion` 快捷指令（来自 `airag_app.quick_command`）。路由目录 `ai_agent_route` 已具备完整的能力描述、示例、参数定义和权限字段，但前端没有一个直观的“常用操作导航 / 新手教程”。

用户已确认的设计决策：

1. **展示位置**：在新建对话的空状态（对话滚动区欢迎区域）展示导航卡片；当 guide 可用且展示时，隐藏底部原有的 `presetQuestion` 快捷指令栏，避免重复。
2. **点击行为**：点击导航项直接发送（符合一键体验），不先填入输入框；后续如需“填入输入框”可作为增强，不在本次范围。
3. **首批命令范围**：先覆盖 6 组：页面导航、知识库问答、调查数据查询、山洪报告、流域资料、普通问答；后续新增 Agent 再扩展配置。
4. **配置维护**：本次不做后台管理 UI；配置通过 Flyway + 数据库表维护，接口按配置表设计，后续可无缝接管理端。
5. **配置驱动红线**：所有分组、标题、说明、图标、示例问法（`prompt`）、路由编码（`route_code`）、结构化参数（`route_args`）、新手提示（`tips`）均存数据库配置，Java / Vue 中不得硬编码路由命令或示例。
6. **只影响通用助手**：普通 AI 应用聊天、分享页聊天、报告工作台不展示此导航；现有 `prologue`、`preset_question`、`quick_command`、旧 `/sh/report/agent/*` 等保持兼容。

---

## 2. 需求分析

本功能不是新增一套意图路由，也不是新增聊天窗口，而是：

> 增加一份配置化的“路由能力导航目录”，由后端按路由启用状态和当前用户权限聚合后提供给前端；通用对话框在“新建空会话”状态将其渲染为分组操作卡片与新手提示；用户点击后复用现有统一对话发送链路（自然语言发送或结构化 `routeCode/routeArgs` 发送），由现有路由与执行器完成实际操作。

核心复用点：

- 路由目录：`ai_agent_route`（`code/name/description/when_to_use/examples/param_schema/required_permission/status/sort_no`）
- 路由加载：`RouteRegistry.load()` 实时读取数据库配置
- 权限解析：`RoutePermissionProvider` + `AgentRouterService.isAllowed(route, permissions)`
- 统一对话发送：`POST /airag/chat/send`，`ChatSendParams` 已支持 `routeCode` + `routeArgs` 结构化直通路由
- 统一对话空状态：`chat.vue` 的 `chatData`（注意欢迎语 `topChat(prologue)` 会生成 `key: 'prologue'` 的消息，不能简单用 `chatData.length === 0` 判断）
- 现有应用快捷指令：`AiChat.vue` 从 `airag_app.quick_command` 读取 `quickCommandData`，非通用助手/非 guide 场景继续保留

---

## 3. 总体架构

```text
Flyway:
  ai_agent_guide_item（分组/命令/route_code/route_args）
  ai_agent_route_config（guide 开关/标题/副标题/tips）
            │
            ▼
AgentGuideService（按路由状态 + 用户权限过滤、分组排序、解析 route_args）
            │  GET /airag/generalAgent/guide
            ▼
AiChat.vue（仅通用助手路径加载 guide，普通 appId 路径不加载）
            │ prop: agentGuide
            ▼
chat.vue（新建空会话且 !loading 时展示）
            ├─ AgentGuidePanel.vue：标题/副标题/tips/分组命令卡片
            ├─ 空会话时隐藏底部 presetQuestion
            └─ 点击项 handleAgentGuideSelect：
                  有 routeCode + 非空 routeArgs → onConversation(prompt, prompt, { routeCode, routeArgs })
                  否则 → onConversation(prompt)
```

---

## 4. 数据库与 Flyway 设计

### 4.1 新表 `ai_agent_guide_item`

放置于主库（MySQL）Flyway SQL，字段如下：

```sql
CREATE TABLE IF NOT EXISTS `ai_agent_guide_item` (
  `id` varchar(36) NOT NULL COMMENT '主键',
  `group_code` varchar(64) NOT NULL COMMENT '分组编码，如 navigate/knowledge/data/report/material/chat',
  `group_title` varchar(100) NOT NULL COMMENT '分组标题',
  `group_desc` varchar(500) DEFAULT NULL COMMENT '分组说明',
  `group_icon` varchar(100) DEFAULT NULL COMMENT '分组图标（Iconify 名称）',
  `group_sort` int DEFAULT 0 COMMENT '分组排序，升序',
  `title` varchar(100) NOT NULL COMMENT '命令标题',
  `description` varchar(500) DEFAULT NULL COMMENT '命令说明（新手可读）',
  `icon` varchar(100) DEFAULT NULL COMMENT '命令图标（Iconify 名称）',
  `prompt` text NOT NULL COMMENT '点击后展示并发送的用户问题文本',
  `route_code` varchar(64) DEFAULT NULL COMMENT '关联 ai_agent_route.code（可选）',
  `route_args` text COMMENT '结构化路由参数 JSON（可选）',
  `required_permission` varchar(200) DEFAULT NULL COMMENT '补充权限约束（可选，可空则继承路由权限）',
  `sort_no` int DEFAULT 0 COMMENT '组内排序，升序',
  `status` varchar(20) DEFAULT 'enable' COMMENT 'enable/disable',
  `create_by` varchar(50) DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `update_by` varchar(50) DEFAULT NULL,
  `update_time` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_agent_guide_item_group` (`group_code`, `sort_no`),
  KEY `idx_ai_agent_guide_item_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通用智能体新建对话导航配置';
```

### 4.2 全局引导配置（`ai_agent_route_config`）

新增以下配置键（`INSERT IGNORE`，幂等）：

| config_key | 示例值 | 说明 |
|---|---|---|
| `agent_guide_enabled` | `true` | 导航总开关；`false` 时接口返回 `enabled=false` |
| `agent_guide_title` | `你好，我是山水安澜智能助手` | 空状态标题 |
| `agent_guide_subtitle` | `可以直接提问，也可以从下面选择常用操作开始` | 空状态副标题 |
| `agent_guide_tips` | JSON 数组字符串 | 新手提示列表，前端逐条展示 |

`tips` 示例（存数据库，不写死 Java/Vue）：

```json
[
  "直接用中文描述需求即可，系统会自动判断是打开页面、查知识库、查调查数据还是生成报告",
  "点击下方常用操作可以直接发起",
  "生成或修改报告会自动打开报告工作台，可在工作台查看章节、进度和审核",
  "流域资料上传在报告工作台的「流域资料」面板完成",
  "输入区可切换思考深度：关闭 / 标准 / 深度"
]
```

### 4.3 首批 6 组种子数据（均通过 Flyway 插入，幂等）

> 以下为建议初始配置；具体标题/图标/文案可在 SQL 中按实际业务调整。`id` 建议使用 `2099990000000000401` 起的连续主键，避免与路由/规则 ID 冲突。

| group_code | group_title | 命令标题 | prompt | route_code | route_args（建议） |
|---|---|---|---|---|---|
| navigate | 页面导航 | 打开一张图 | 打开一张图 | `open_page` | `{"keyword":"一张图"}` |
| navigate | 页面导航 | 打开图像识别 | 打开图像识别 | `open_page` | `{"keyword":"图像识别"}` |
| navigate | 页面导航 | 打开 AI 应用管理 | 打开AI应用管理 | `open_page` | `{"keyword":"AI应用管理"}` |
| navigate | 页面导航 | 打开山洪报告助手 | 打开山洪报告助手 | `open_page` | `{"keyword":"山洪报告助手"}` |
| knowledge | 知识库问答 | 大崖沟一期成果报告摘要 | 大崖沟一期成果报告摘要 | `kb_agent` | `{"question":"大崖沟一期成果报告摘要"}` |
| knowledge | 知识库问答 | 知识库有哪些文档 | 知识库有哪些文档 | `kb_agent` | `{"question":"知识库有哪些文档"}` |
| knowledge | 知识库问答 | 南峪沟原来怎么写 | 南峪沟原来怎么写 | `kb_agent` | `{"question":"南峪沟原来怎么写"}` |
| data | 调查数据查询 | 吕家河有多少隐患点 | 吕家河有多少隐患点 | `survey_data_agent` | `{"question":"吕家河有多少隐患点"}` |
| data | 调查数据查询 | 按县区统计防治对象 | 按县区统计防治对象 | `survey_data_agent` | `{"question":"按县区统计防治对象"}` |
| data | 调查数据查询 | 哪个乡镇隐患点最多 | 哪个乡镇隐患点最多 | `survey_data_agent` | `{"question":"哪个乡镇隐患点最多"}` |
| report | 山洪报告 | 生成整份报告 | 帮我生成大崖沟流域的整份报告 | `flood_report_agent` | `{"action":"generate","watershed":"大崖沟流域"}` |
| report | 山洪报告 | 先出一份大纲 | 先出一份大崖沟流域的报告大纲 | `flood_report_agent` | `{"action":"outline","watershed":"大崖沟流域"}` |
| report | 山洪报告 | 修改第三章 | 修改大崖沟流域第三章：表格再细化 | `flood_report_agent` | `{"action":"modify","watershed":"大崖沟流域","chapterNo":3,"requirement":"表格再细化"}` |
| report | 山洪报告 | 查看当前报告进度 | 查看当前报告进度 | `flood_report_agent` | `{"action":"status"}` |
| report | 山洪报告 | 导出 Word 报告 | 导出Word报告 | `flood_report_agent` | `{"action":"export"}` |
| material | 流域资料 | 当前流域有哪些资料 | 当前流域有哪些资料 | `report_material` | `{"action":"list"}` |
| material | 流域资料 | 上传流域资料入口 | 我要上传流域资料 | `report_material` | `{"action":"upload"}` |
| chat | 普通问答 | 什么是山洪危险区 | 什么是山洪危险区 | NULL | NULL |
| chat | 普通问答 | 流域概况应该怎么写 | 流域概况应该怎么写 | NULL | NULL |

说明：

- `route_code` 为 NULL 的命令，前端只发送 `prompt` 走普通意图路由（适合普通问答）。
- 所有带 `route_code` 的命令建议配置非空 `route_args` 以走结构化直通路由；若 `route_args` 为空/非法 JSON，前端降级为发送 `prompt`。
- 示例中的“大崖沟流域”可在实施前按实际流域库/试点环境调整，或改用通用问法让路由触发流域选择澄清；不影响代码结构。
- `group_desc`、`group_icon`、每条命令的 `icon`/`description` 建议在种子数据中一并填好，全部由前端渲染。

### 4.4 幂等要求

- 建表使用 `CREATE TABLE IF NOT EXISTS`；
- 配置使用 `INSERT IGNORE`；
- 种子数据使用 `INSERT INTO ... SELECT ... FROM DUAL WHERE NOT EXISTS (...)`，保证重复执行不重复插入、不覆盖后续手工调整；
- 参考现有 `V3.9.6_8__unified_report_chat.sql` 的写法；MySQL 文件编码 UTF-8（客户端/Flyway 均为 UTF-8）。

---

## 5. 后端实现设计

### 5.1 类与文件建议

| 文件 | 作用 |
|---|---|
| `router/entity/AgentGuideItem.java` | 对应 `ai_agent_guide_item` 的 MyBatis-Plus 实体（`@TableName("ai_agent_guide_item")`、`@TableId`） |
| `router/mapper/AgentGuideItemMapper.java` | 继承 `BaseMapper<AgentGuideItem>`，提供按 `status='enable'` 排序查询（可用 LambdaQueryWrapper 或 XML） |
| `router/model/AgentGuideVO.java` 等（或返回 JSONObject） | 接口响应 DTO：`enabled/title/subtitle/tips/groups/items` |
| `router/service/AgentGuideService.java` | 加载配置、路由、权限过滤、分组排序、route_args 解析 |
| `app/controller/GeneralAgentController.java` | 新增 `GET /airag/generalAgent/guide` |

> 包位置可按实际模块习惯微调，但建议与路由模块放在一起，复用 `RouteRegistry` 与 `RoutePermissionProvider`。

### 5.2 接口定义

```http
GET /airag/generalAgent/guide
```

权限：沿用系统默认鉴权（不加 `@IgnoreAuth`），前端请求自动带 `X-Access-Token`；未登录/异常时前端静默降级不显示导航。

响应（`Result<AgentGuideVO>`）：

```json
{
  "enabled": true,
  "title": "你好，我是山水安澜智能助手",
  "subtitle": "可以直接提问，也可以从下面选择常用操作开始",
  "tips": ["..."],
  "groups": [
    {
      "code": "navigate",
      "title": "页面导航",
      "description": "打开系统功能页面",
      "icon": "ant-design:compass-outlined",
      "sortNo": 10,
      "items": [
        {
          "id": "2099990000000000401",
          "title": "打开一张图",
          "description": "进入山洪灾害一张图",
          "icon": "ant-design:environment-outlined",
          "prompt": "打开一张图",
          "routeCode": "open_page",
          "routeArgs": { "keyword": "一张图" },
          "sortNo": 10
        }
      ]
    }
  ]
}
```

### 5.3 `AgentGuideService` 处理逻辑

1. 通过 `RouteRegistry.load()` 获取最新 `RouteSnapshot`；每次请求实时查库（配置量小，后台改数据库后下一次请求生效，与现有路由一致），不做重缓存。
2. 读取 `ai_agent_route_config`：
   - `agent_guide_enabled`：若为 `"false"`（忽略大小写）返回 `enabled=false`、`groups=[]`；
   - `title/subtitle`：原样返回，缺失返回空串；
   - `tips`：解析 JSON 数组；解析失败返回空数组并记 warn。
3. 查询 `ai_agent_guide_item`：`status='enable'`，按 `group_sort asc, group_code asc, sort_no asc, id asc`。
4. 解析当前用户权限：
   - 获取当前登录用户名（沿用 `AiragChatServiceImpl.getUsername` 的 token 校验逻辑或等价工具）；
   - `RoutePermissionProvider.resolvePermissions(username)`（`@Autowired(required=false)`）；无 provider/未登录时为空集合；
   - 权限匹配规则与 `AgentRouterService.isAllowed` 一致：`required_permission` 支持 `,` / `|` 分隔，用户权限集合包含任一项即通过。
5. 逐项过滤：
   - 若 `route_code` 非空：
     - `snapshot.route(route_code) == null` 或路由 `status != enable` → 跳过该项；
     - 若 `item.required_permission` 为空，使用路由的 `required_permission` 校验权限；
   - 若 `item.required_permission` 非空，始终校验该权限（覆盖/补充）；
   - 若用户无权限 → 跳过该项。
6. 解析 `route_args`：
   - 为空 → null；
   - 否则尝试 `JSON.parseObject` 成对象；解析失败记 warn，将 `routeArgs` 置 null（前端会退回纯 `prompt` 发送，不阻断整个接口）。
7. 按 `group_code` 分组：
   - 保留组内第一条记录的 `group_title/group_desc/group_icon/group_sort`（种子数据同组保持一致）；
   - 过滤掉没有任何可见 item 的空分组；
   - `groups` 按 `group_sort` 升序、`code` 兜底排序；组内 items 已按 `sort_no` 排序。
8. 返回 VO；异常统一 catch 并返回 `Result.ok` 空导航（`enabled=false/groups=[]`），不要让前端因配置表异常影响对话。

### 5.4 控制器

在 `GeneralAgentController` 增加：

```java
@GetMapping("/guide")
public Result<AgentGuideVO> guide() {
    return Result.OK(agentGuideService.buildGuide());
}
```

- 获取当前用户名的方式建议复用已有工具（`TokenUtils`/`JwtUtil`/`SpringContextUtils`），无法获取时按无权限处理。
- 不需要改动 `IAiragChatService`；如团队偏好可由 service 注入，但保持与 `info()` 同一控制器路径最清晰。

### 5.5 后端单测

新增 `AgentGuideServiceTest`（JUnit5 + Mockito/ReflectionTestUtils，参考 `AgentRouterServiceStage1Test` 的搭建方式）：

1. `enabled=false` 配置返回空导航；
2. 禁用/不存在 `route_code` 的 item 被过滤；
3. 无权限用户过滤掉有 `required_permission` 的 item（如无报告菜单权限不返回山洪报告/流域资料）；
4. 有权限用户返回全部 6 组且顺序正确；
5. 空分组被过滤；
6. `route_args` 合法 JSON 解析为对象，非法 JSON 降级为 null；
7. `tips` 解析正确。

---

## 6. 前端实现设计

### 6.1 API 类型与请求

在 `jeecgboot-vue3/src/views/super/airag/aiapp/chat/generalAgent.api.ts` 增加：

```ts
export interface AgentGuideItem {
  id: string;
  title: string;
  description?: string;
  icon?: string;
  prompt: string;
  routeCode?: string;
  routeArgs?: Record<string, any>;
  sortNo?: number;
}
export interface AgentGuideGroup {
  code: string;
  title: string;
  description?: string;
  icon?: string;
  sortNo?: number;
  items: AgentGuideItem[];
}
export interface AgentGuide {
  enabled: boolean;
  title?: string;
  subtitle?: string;
  tips?: string[];
  groups: AgentGuideGroup[];
}
export const getGeneralAgentGuide = () =>
  defHttp.get<AgentGuide>({ url: '/airag/generalAgent/guide' }, { errorMessageMode: 'none' });
```

### 6.2 `AiChat.vue`

- 新增 `const agentGuide = ref<AgentGuide | null>(null);`
- 在 `onMounted` 的无具体 `params.appId` 分支（即 `loadGeneralAgent()`，覆盖全局悬浮窗 `ignoreRoute`、`/dashboard/ai`、默认助手）中加载 guide：
  - 与 `getGeneralAgentInfo()` / `initChartData()` 并行或在 `loadGeneralAgent` 内发起，不阻塞聊天初始化；
  - 接口失败/无响应时 `agentGuide.value = null`，不弹错误提示；
  - 不在路由带 `params.appId` 的普通 AI 应用聊天路径加载。
- 给 `<chat>` 增加 prop：`:agentGuide="agentGuide"`。
- 保留现有 `quickCommandData` 加载逻辑；guide 仅作为通用助手新增数据源。
- 注意当前 worktree `AiChat.vue` 可能已有其它任务改动（如 `hideChatHeader`/`chat-title-change` 等），实施时只做最小增量，不覆盖现有改动。

### 6.3 新增 `AgentGuidePanel.vue`

路径建议：`jeecgboot-vue3/src/views/super/airag/aiapp/chat/components/AgentGuidePanel.vue`

Props / Emits：

```ts
defineProps<{ guide: AgentGuide }>();
const emit = defineEmits<{ (e: 'select', item: AgentGuideItem): void }>();
```

模板结构：

- 顶部欢迎区：`guide.title`、`guide.subtitle`；
- 新手提示：`guide.tips` 非空时展示（可折叠或轻量 list，每条文本来自后端）；
- 分组列表：`v-for group in guide.groups`
  - 组头：`Icon`（`group.icon`）+ `group.title` + `group.description`；
  - 命令卡片：`v-for item in group.items`，展示 `item.icon`、`item.title`、`item.description`，`@click="emit('select', item)"`；
- 样式适配：
  - `/dashboard/ai` 宽屏：分组/卡片网格（如 2-3 列）；
  - 悬浮窗窄屏：单列或 2 列紧凑卡片，限制区域可滚动，不能挤压底部输入框；
  - 不写死任何分组/标题/命令/提示文案。

### 6.4 `chat.vue` 集成

1. props 增加 `agentGuide`（对象，可空）。
2. 新建空会话判断：

```ts
const hasConversationMessages = computed(() => {
  const list = chatData.value || [];
  return list.some((m: any) => m?.key !== 'prologue' && (m?.inversion === 'user' || m?.role === 'user' || m?.content || m?.role));
});
const showAgentGuide = computed(() =>
  !!props.agentGuide?.enabled &&
  Array.isArray(props.agentGuide?.groups) &&
  props.agentGuide.groups.length > 0 &&
  !loading.value &&
  !hasConversationMessages.value
);
```

> 注意：`topChat(prologue)` 会插入 `key === 'prologue'` 的欢迎消息，必须排除；不要把只有欢迎语的会话判定为已有消息。
> 历史会话有消息时 `historyData` 转成 `chatData`，`hasConversationMessages` 为 true；切换会话时 `AiChat` 会先 `chatVisible=false` 加载 `historyData` 再渲染，避免旧会话闪现 guide。

3. 模板：
   - 在 `.scrollArea` 内、消息列表之后（或空状态区域）渲染 `<AgentGuidePanel v-if="showAgentGuide" :guide="agentGuide" @select="handleAgentGuideSelect" />`；
   - 有 `prologue` 时欢迎气泡保持在 guide 上方；无 prologue 时 guide 单独展示；
   - 当 `showAgentGuide` 为 true 时隐藏底部 `topArea` 的 `<presetQuestion>`（`v-if="!showAgentGuide"`）；普通应用或 guide 不可用时保持原样显示 `presetQuestion`。
4. 点击处理：

```ts
function handleAgentGuideSelect(item: AgentGuideItem) {
  const prompt = (item?.prompt || item?.title || '').trim();
  if (!prompt) return;
  if (item.routeCode && item.routeArgs && typeof item.routeArgs === 'object' && Object.keys(item.routeArgs).length > 0) {
    // 复用现有结构化发送：走 routeDirect，仍然做权限/参数校验
    onConversation(prompt, prompt, { routeCode: item.routeCode, routeArgs: item.routeArgs });
  } else {
    // 普通自然语言发送，走完整路由漏斗
    onConversation(prompt);
  }
}
```

5. `onConversation` 推送 user 消息后 `showAgentGuide` 自动变 false；guide 不需要额外手动隐藏逻辑。新建会话/切换到空会话时自动重新显示。
6. 样式：为 guide 外层加轻量容器（居中、最大宽度、内边距、滚动）；不要修改现有 `.scrollArea`/footer 基本布局语义。
7. 兼容性：现有 `presetQuestion`、`quickCommandData`、`prologue`、普通应用聊天逻辑保持不变；guide 仅在通用助手且空会话时生效。

---

## 7. 权限与边界情况

- **权限优先在后端**：无报告菜单权限用户看不到 `report` / `material` 组；无知识库权限看不到 `knowledge` 组；无某页面菜单权限的 `open_page` 命令也不返回。前端不自行根据 `routeCode` 判断权限。
- **路由状态**：`ai_agent_route.status != enable` 或 `route_code` 不存在时，后端过滤对应 item。
- **route_args 配置错误**：后端不抛 500，解析失败降级为 `routeArgs=null`，前端发送 `prompt` 自然路由。
- **guide 接口失败**：`AiChat` 静默置空，`chat.vue` 不展示 guide，恢复现有 `presetQuestion` + `prologue` 表现。
- **占位欢迎语**：`topChat` 的 `key='prologue'` 消息不能影响空会话判断。
- **发送中/加载中**：`loading` 时隐藏 guide。
- **历史会话恢复**：有历史消息的会话不展示；空的历史会话（无 user/assistant 消息）可展示。
- **普通 AI 应用/分享页**：不加载、不展示 guide；底部 `quick_command` 原有逻辑不变。
- **报告命令**：`flood_report_agent` 的结构化参数需满足 `param_schema`；如未提供流域，现有执行器会返回流域候选澄清，不会破坏流程。
- **导航命令**：`open_page` 结构化参数为 `{keyword}`；执行结果通过现有 `AGENT_ACTION`/工具跳转逻辑打开页面。
- **移动端/悬浮窗**：`AgentGuidePanel` 自适应宽度，不出现横向溢出或遮挡输入区。

---

## 8. 实施步骤

### Step 1：数据库迁移
1. 确认当前最新 Flyway 版本（当前为 `V3.9.6_9`，如实施前已有新版本则顺延）；
2. 新增 `jeecg-boot/jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.6_10__agent_guide_navigation.sql`：
   - 建表 `ai_agent_guide_item`；
   - 插入 `ai_agent_route_config` 的 `agent_guide_*` 配置；
   - 幂等插入 6 组种子命令；
3. 用 MySQL rollback 事务方式验证 SQL 语法与重复执行幂等性（注意 `--default-character-set=utf8mb4`）。

### Step 2：后端
1. 新增 entity / mapper / VO / `AgentGuideService`；
2. `GeneralAgentController` 新增 `GET /airag/generalAgent/guide`；
3. 复用 `RouteRegistry`、`RoutePermissionProvider`、`AgentRouterService.isAllowed` 规则做过滤；
4. 增加 `AgentGuideServiceTest`；
5. 编译并运行定向单测：
   ```bash
   cd jeecg-boot
   mvn -q -pl jeecg-boot-module/jeecg-boot-module-airag -am -DskipTests compile
   mvn -q -pl jeecg-boot-module/jeecg-boot-module-airag -DskipTests=false -Dmaven.test.skip=false \
     -Dtest=AgentGuideServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
   ```

### Step 3：前端
1. `generalAgent.api.ts` 增加 `AgentGuide` 类型与 `getGeneralAgentGuide()`；
2. 新增 `components/AgentGuidePanel.vue`；
3. `AiChat.vue` 在通用助手路径加载 guide 并传 `agentGuide`；
4. `chat.vue` 增加 `agentGuide` prop、空会话判定、guide 渲染、点击处理、隐藏重复的 `presetQuestion`；
5. 前端测试：
   - `AgentGuidePanel` 渲染分组、标题、tips、点击 emit；
   - `chat.vue` 空会话展示/有消息隐藏/prologue 不算消息/点击路由项传递 `routeCode+routeArgs`/普通项仅发 prompt；
   - 普通应用不展示 guide，原有 quickCommand 仍正常；
   - 支持现有测试体系和 Vue SFC / Vite transform 校验。

### Step 4：集成与回归验证
1. 启动临时端口后端（不要动用户 8080 进程；如需启动临时实例，先确认端口/进程归属，验证后停止并清理日志与测试会话）；
2. 登录后调用 `GET /jeecg-boot/airag/generalAgent/guide`，验证返回 6 组及权限过滤；
3. 用低权限/缺报告菜单权限用户验证 `report/material` 组被过滤；
4. 浏览器或接口验证点击：导航打开页面、知识库问答、数据查询、报告生成/大纲/进度/导出、资料清单、普通问答；
5. 回归：新建会话收起后再次新建显示、历史会话不显示、普通 AI 应用不显示、接口不可用时回退原有快捷指令；
6. 清理测试会话/临时数据/临时文件。

### Step 5：提交
- 当前 worktree 存在其他任务的未提交改动（`ReportWordBuilder.java`、`aiAssistantTheme.less`、`chat.vue`、`slide.vue`、`upFiles/`、`doc/voice-input-design.md` 等）。实施时只暂存本功能相关文件，**不要回滚、覆盖或提交无关改动**；
- 每个阶段验证通过后再提交当前分支（不要 push）。

---

## 9. 验收标准

- [ ] 新建通用助手空会话（悬浮窗与 `/dashboard/ai` 均验证）展示配置化的 6 组导航命令与新手提示；
- [ ] 点击导航项可直接发送：结构化项携带 `routeCode/routeArgs`，普通项发送 `prompt`；
- [ ] 点击后 user 气泡出现、guide 自动隐藏、路由/工具/报告工作台流程正常；
- [ ] 新建会话、切换到空会话重新显示；有历史消息会话不显示；`prologue` 欢迎语不误判为有消息；
- [ ] 普通 AI 应用聊天和分享页不显示 guide，原有 `quick_command`/`preset_question` 行为不退化；
- [ ] 后端按用户权限、路由启用状态过滤，无权限用户看不到对应分组/命令；
- [ ] guide 配置全部在数据库（表 + `ai_agent_route_config`），Java/Vue 无新增硬编码命令/示例/提示词；
- [ ] Flyway 幂等可重复执行；后端单测、前端单测与编译通过；
- [ ] 未修改/提交 `.codebuddy/`、无关 `doc/`、其它任务改动及用户进程。