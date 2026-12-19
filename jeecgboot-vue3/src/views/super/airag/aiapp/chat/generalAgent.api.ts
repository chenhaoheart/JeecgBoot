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

/**
 * 系统默认助手实际使用的 AI 应用：被标记为“通用智能体”的那一条。
 * 没有配置时返回 null，前端沿用内置的默认助手。
 */
export const getGeneralAgentInfo = () =>
  defHttp.get<GeneralAgentInfo | null>(
    { url: '/airag/generalAgent/info' },
    { errorMessageMode: 'none' }
  );
