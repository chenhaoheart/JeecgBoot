import type { Router } from 'vue-router';
import { requestReportHandoff } from '/@/views/super/airag/shreport/reportHandoff';

/** 通用智能体的“动作类工具”执行成功后，聊天组件向上发出的页面动作 */
export interface AgentAction {
  /** navigate：打开某个系统页面；report：把任务交给山洪报告工作台 */
  type: 'navigate' | 'report';
  /** 站内路由路径 */
  path?: string;
  title?: string;
  lybm?: string;
  lymc?: string;
  message?: string;
}

export const REPORT_ASSISTANT_PATH = '/super/airag/shreport/ShReportAssistant';

/**
 * 是否为站内已注册的路由。
 * 后端只返回当前用户菜单里的页面，前端再校验一次：不执行外链，也不跳到 404。
 */
export function isRegisteredRoute(router: Router, path?: string) {
  if (!path || !path.startsWith('/') || path.startsWith('//')) {
    return false;
  }
  if (router.getRoutes().some((route) => route.path === path)) {
    return true;
  }
  return router.resolve(path).matched.some((route) => route.path === path);
}

/** 执行页面动作，返回是否发生了跳转 */
export function runAgentAction(router: Router, action?: AgentAction | null) {
  if (!action) {
    return false;
  }
  if (action.type === 'report' && action.lybm && action.message) {
    requestReportHandoff({ lybm: action.lybm, lymc: action.lymc || action.lybm, message: action.message });
    router.push(REPORT_ASSISTANT_PATH);
    return true;
  }
  if (action.type === 'navigate' && isRegisteredRoute(router, action.path)) {
    router.push(action.path!);
    return true;
  }
  return false;
}
