import { defHttp } from '/@/utils/http/axios';

export interface CapabilityType {
  type: string;
  label: string;
  count: number;
}

export interface HealthIssue {
  severity: 'ERROR' | 'WARN' | 'INFO';
  code: string;
  routeCode?: string | null;
  title: string;
  message: string;
  suggestion?: string;
  target?: string;
}

export interface RouteRow {
  id: string;
  code: string;
  name: string;
  targetType: string;
  targetId: string;
  description?: string;
  whenToUse?: string;
  examples?: string;
  paramSchema?: string;
  requiredPermission?: string;
  thresholds?: string;
  toolScope?: string;
  executionPrompt?: string;
  decisionPrompt?: string;
  llmPrompt?: string;
  status?: string;
  sortNo?: number;
  updateBy?: string;
  updateTime?: string;
  exampleCount?: number;
  ruleCount?: number;
  guideCount?: number;
  healthLevel?: string;
  healthCount?: number;
}

export interface RouteParamRow {
  name: string;
  type?: string;
  required?: boolean;
  description?: string;
  enumValues?: string[];
  fromContext?: string;
  defaultFrom?: string;
  defaultValue?: any;
}

export interface RouteDetail {
  route: RouteRow;
  examples: string[];
  params: RouteParamRow[];
  thresholds: Record<string, any>;
  toolScope: Record<string, any>;
  rules: RuleRow[];
  guideItems: GuideItem[];
  health: HealthIssue[];
}

export interface RuleRow {
  id: string;
  routeCode: string;
  matchType: string;
  pattern: string;
  argExtract?: string;
  contextCondition?: string;
  priority?: number;
  status?: string;
  updateBy?: string;
  updateTime?: string;
}

export interface GuideItem {
  id: string;
  groupCode: string;
  groupTitle: string;
  groupDesc?: string;
  groupIcon?: string;
  groupSort?: number;
  title: string;
  description?: string;
  icon?: string;
  prompt: string;
  routeCode?: string;
  routeArgs?: string;
  requiredPermission?: string;
  sortNo?: number;
  status?: string;
  updateTime?: string;
}

export interface CapabilityItem {
  key: string;
  type: string;
  typeLabel: string;
  name: string;
  description?: string;
  source?: string;
  status?: string;
  auth?: string;
  parametersSchema?: string;
  referencedRoutes?: string[];
  unreferenced?: boolean;
  meta?: Record<string, any>;
}

export interface CapabilityResult {
  items: CapabilityItem[];
  types: CapabilityType[];
  counts: Record<string, number>;
  total: number;
  totalUnreferenced: number;
  updatedAt: number;
  warnings: string[];
}

export interface RouterOverview {
  stats: Record<string, number>;
  capabilityTypes: CapabilityType[];
  routeMapping: RouteRow[];
  healthIssues: HealthIssue[];
  runtime: Record<string, any>;
  promptRecords: Array<Record<string, any>>;
  generalAgentAppId?: string;
  generalAgentRouterEnabled?: boolean;
}

export interface ConfigItem {
  configKey: string;
  label: string;
  configValue: string;
  description?: string;
  type: string;
  min?: number | null;
  max?: number | null;
  options?: string[] | null;
  updateTime?: string;
  updateBy?: string;
}

export interface ConfigGroup {
  key: string;
  title: string;
  items: ConfigItem[];
}

export interface RouterMeta {
  targetTypes: Array<{ value: string; label: string }>;
  matchTypes: Array<{ value: string; label: string }>;
  javaTools: Array<{ value: string; name: string; description?: string; source?: string }>;
  mcpTools: Array<{ value: string; name: string; description?: string; source?: string }>;
  workflows: Array<{ value: string; name: string; description?: string; source?: string }>;
  mcpPlugins: Array<{ id: string; name: string; status?: string; category?: string }>;
  permissions: string[];
  routes: Array<{ code: string; name: string; status?: string; targetType?: string }>;
}

export interface RuleTestResult {
  matched: boolean;
  enabledRuleCount?: number;
  message?: string;
  ruleId?: string;
  routeCode?: string;
  routeName?: string;
  matchType?: string;
  pattern?: string;
  priority?: number;
  args?: Record<string, any>;
}

export interface SimulatePayload {
  message: string;
  pagePath?: string;
  pageContext?: Record<string, any>;
  sessionType?: string;
  permissionMode?: 'CURRENT_USER' | 'USERNAME' | 'ALL';
  username?: string;
  layers?: { semantic?: boolean; decision?: boolean; llm?: boolean };
}

export interface SimulateResult {
  dryRun: boolean;
  traceId: string;
  latencyMs: number;
  decision: {
    routeCode?: string;
    targetType?: string;
    targetId?: string;
    args?: Record<string, any>;
    confidence?: number;
    layer?: string;
    reason?: string;
    missingArgs?: string[];
    clarify?: { question?: string; options?: Array<{ code?: string; label?: string; routeCode?: string; args?: Record<string, any> }> } | null;
    denied?: boolean;
    fallback?: boolean;
    executionPrompt?: string;
    [key: string]: any;
  };
  steps: Array<{ layer: string; status: string; costMs: number; detail?: any }>;
  candidates: Record<string, any>;
  tokenUsage: Record<string, any>;
  warnings: string[];
}

const BASE = '/airag/router/admin';

export const getRouterOverview = () => defHttp.get<RouterOverview>({ url: `${BASE}/overview` });

export const getCapabilities = (params: { type?: string; keyword?: string; unreferenced?: boolean; refresh?: boolean }) =>
  defHttp.get<CapabilityResult>({ url: `${BASE}/capabilities`, params });

export const getHealth = (routeCode?: string) => defHttp.get<HealthIssue[]>({ url: `${BASE}/health`, params: routeCode ? { routeCode } : {} });

export const getRouterMeta = () => defHttp.get<RouterMeta>({ url: `${BASE}/meta` });

export const getRoutes = (params: { keyword?: string; targetType?: string; status?: string }) =>
  defHttp.get<RouteRow[]>({ url: `${BASE}/routes`, params });

export const getRouteDetail = (id: string) => defHttp.get<RouteDetail>({ url: `${BASE}/routes/${encodeURIComponent(id)}` });

export const saveRoute = (data: Partial<RouteRow>) =>
  defHttp.post<{ id: string; code: string; warnings: string[] }>({ url: `${BASE}/routes/save`, data });

export const updateRouteStatus = (id: string, status: string) =>
  defHttp.post<string>({ url: `${BASE}/routes/status`, data: { id, status } });

export const deleteRoute = (id: string) =>
  defHttp.post<Record<string, any>>({ url: `${BASE}/routes/delete`, data: { id } });

export const getRules = (params: { routeCode?: string; matchType?: string; status?: string; keyword?: string }) =>
  defHttp.get<RuleRow[]>({ url: `${BASE}/rules`, params });

export const saveRule = (data: Partial<RuleRow>) =>
  defHttp.post<{ id: string; warnings: string[] }>({ url: `${BASE}/rules/save`, data });

export const updateRuleStatus = (id: string, status: string) =>
  defHttp.post<string>({ url: `${BASE}/rules/status`, data: { id, status } });

export const deleteRule = (id: string) => defHttp.post<string>({ url: `${BASE}/rules/delete`, data: { id } });

export const testRule = (data: { message: string; pagePath?: string; pageContext?: Record<string, any>; sessionType?: string }) =>
  defHttp.post<RuleTestResult>({ url: `${BASE}/rules/test`, data });

export const getConfigs = () =>
  defHttp.get<{ groups: ConfigGroup[]; runtime: Record<string, any>; promptRecords: Array<Record<string, any>> }>({
    url: `${BASE}/configs`,
  });

export const saveConfigs = (values: Record<string, string>) =>
  defHttp.post<{ saved: number; warnings: string[] }>({ url: `${BASE}/configs/save`, data: values });

export const getGuideItems = () => defHttp.get<GuideItem[]>({ url: `${BASE}/guide/items` });

export const saveGuideItem = (data: Partial<GuideItem>) =>
  defHttp.post<{ id: string; warnings: string[] }>({ url: `${BASE}/guide/items/save`, data });

export const updateGuideItemStatus = (id: string, status: string) =>
  defHttp.post<string>({ url: `${BASE}/guide/items/status`, data: { id, status } });

export const deleteGuideItem = (id: string) =>
  defHttp.post<string>({ url: `${BASE}/guide/items/delete`, data: { id } });

export const simulateRoute = (data: SimulatePayload) => defHttp.post<SimulateResult>({ url: `${BASE}/simulate`, data });
