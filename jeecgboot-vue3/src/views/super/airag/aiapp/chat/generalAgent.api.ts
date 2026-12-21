import { defHttp } from '/@/utils/http/axios';

export interface GeneralAgentInfo {
  id: string;
  name?: string;
  type?: string;
  prologue?: string;
  presetQuestion?: string;
  quickCommand?: string;
  metadata?: string;
  [key: string]: any;
}

export interface AgentGuideItem {
  id: string;
  title: string;
  description?: string;
  icon?: string;
  prompt: string;
  routeCode?: string | null;
  routeArgs?: Record<string, any> | null;
  sortNo?: number;
}

export interface AgentGuideGroup {
  code: string;
  title: string;
  description?: string | null;
  icon?: string | null;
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

/**
 * 系统默认助手实际使用的 AI 应用：被标记为“通用智能体”的那一条。
 * 没有配置时返回 null，前端沿用内置的默认助手。
 */
export const getGeneralAgentInfo = () =>
  defHttp.get<GeneralAgentInfo | null>(
    { url: '/airag/generalAgent/info' },
    { errorMessageMode: 'none' }
  );

/**
 * 通用智能体新建对话导航（分组命令 + 新手提示，配置来自数据库，后端已按权限过滤）。
 * 接口失败/未登录时返回 null，前端静默降级不展示导航。
 */
export const getGeneralAgentGuide = () =>
  defHttp.get<AgentGuide | null>(
    { url: '/airag/generalAgent/guide' },
    { errorMessageMode: 'none' }
  );