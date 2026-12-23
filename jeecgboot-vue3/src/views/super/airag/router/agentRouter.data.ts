export const TARGET_TYPE_LABELS: Record<string, string> = {
  TOOL: 'Java 工具',
  MCP_TOOL: 'MCP 工具',
  SUB_AGENT: '子智能体',
  WORKFLOW: '工作流',
  LLM_CHAT: '普通对话',
  CLARIFY: '澄清',
};

export const TARGET_TYPE_COLORS: Record<string, string> = {
  TOOL: 'blue',
  MCP_TOOL: 'purple',
  SUB_AGENT: 'cyan',
  WORKFLOW: 'orange',
  LLM_CHAT: 'default',
  CLARIFY: 'red',
};

export const MATCH_TYPE_LABELS: Record<string, string> = {
  exact: 'exact 精确',
  prefix: 'prefix 前缀',
  regex: 'regex 正则',
  event: 'event 事件/回执',
};

export const CAPABILITY_TYPE_COLORS: Record<string, string> = {
  JAVA_TOOL: 'blue',
  MCP_TOOL: 'purple',
  SUB_AGENT: 'cyan',
  ACTION: 'geekblue',
  WORKFLOW: 'orange',
  PAGE_HANDOFF: 'green',
  LLM_CHAT: 'default',
};

export const LAYER_LABELS: Record<string, string> = {
  PERMISSION: '权限过滤',
  RULE: '规则层',
  SEMANTIC: '语义层',
  DECISION: '决策层',
  LLM: 'LLM 路由层',
  CLARIFY: '澄清',
  FALLBACK: '兜底',
  FINAL: '最终结果',
};

export const STATUS_LABELS: Record<string, string> = {
  HIT: '命中',
  CLARIFY: '澄清',
  DENIED: '无权限',
  FALLBACK: '兜底',
  SKIP: '跳过',
  MISS: '未命中',
  CANDIDATES: '进入候选',
  ERROR: '异常',
  OK: '正常',
};

export const STEP_STATUS_COLORS: Record<string, string> = {
  HIT: 'green',
  OK: 'green',
  CLARIFY: 'orange',
  CANDIDATES: 'blue',
  SKIP: 'default',
  MISS: 'default',
  DENIED: 'red',
  ERROR: 'red',
  FALLBACK: 'orange',
};

export const SEVERITY_LABELS: Record<string, string> = {
  ERROR: '错误',
  WARN: '警告',
  INFO: '提示',
};

export const SEVERITY_COLORS: Record<string, string> = {
  ERROR: 'red',
  WARN: 'orange',
  INFO: 'blue',
};

export const HEALTH_LEVEL_COLORS: Record<string, string> = {
  OK: 'green',
  WARN: 'orange',
  ERROR: 'red',
  INFO: 'blue',
};

export interface JsonParseResult {
  ok: boolean;
  value?: any;
  error?: string;
}

export function parseJson(text?: string | null): JsonParseResult {
  if (text === undefined || text === null || String(text).trim() === '') {
    return { ok: true, value: null };
  }
  try {
    return { ok: true, value: JSON.parse(String(text)) };
  } catch (e: any) {
    return { ok: false, error: e?.message || 'JSON 格式非法' };
  }
}

export function prettyJson(value: any): string {
  try {
    return JSON.stringify(value, null, 2);
  } catch (e) {
    return String(value ?? '');
  }
}

export function safeParseArray(text?: string | null): any[] {
  const parsed = parseJson(text);
  return parsed.ok && Array.isArray(parsed.value) ? parsed.value : [];
}

/** 与后端 RouteRegistry.parseParamSchema 口径一致的前端预览解析（支持 properties/required 与映射风格） */
export function parseParamSchemaPreview(text?: string | null): Array<Record<string, any>> {
  const parsed = parseJson(text);
  if (!parsed.ok || !parsed.value || typeof parsed.value !== 'object' || Array.isArray(parsed.value)) {
    return [];
  }
  const root = parsed.value;
  const out: Array<Record<string, any>> = [];
  const props = root.properties && typeof root.properties === 'object' ? root.properties : null;
  const requiredArr: string[] = Array.isArray(root.required) ? root.required : [];
  const pushSpec = (name: string, raw: any, requiredFromRoot?: boolean) => {
    const spec = raw && typeof raw === 'object' ? raw : {};
    out.push({
      name,
      type: spec.type || 'string',
      required: requiredFromRoot === true || spec.required === true,
      description: spec.description || '',
      enumValues: Array.isArray(spec.enum) ? spec.enum : Array.isArray(spec.enumValues) ? spec.enumValues : [],
      fromContext: spec.fromContext || '',
      defaultFrom: spec.defaultFrom || '',
      defaultValue: spec.default !== undefined ? spec.default : undefined,
    });
  };
  if (props) {
    Object.keys(props).forEach((key) => pushSpec(key, props[key], requiredArr.includes(key)));
  } else {
    Object.keys(root).forEach((key) => {
      if (root[key] && typeof root[key] === 'object') {
        pushSpec(key, root[key]);
      }
    });
  }
  return out;
}

export function formatTime(value?: string | number | Date | null): string {
  if (!value) {
    return '-';
  }
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) {
    return String(value);
  }
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}:${pad(date.getSeconds())}`;
}
