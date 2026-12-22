import type { Router } from 'vue-router';
import { applyReportContext, unifiedChatState } from '/@/views/super/airag/shreport/unifiedChatBridge';

/** 通用智能体的“动作类工具”执行成功后，聊天组件向上发出的页面动作 */
export interface AgentAction {
  /** navigate：打开某个系统页面；report：跳转山洪报告工作台查看同一会话 */
  type: 'navigate' | 'report';
  /** 站内路由路径 */
  path?: string;
  title?: string;
  lybm?: string;
  lymc?: string;
  reportId?: string;
  reportName?: string;
  reportMode?: string;
  activeBatchNo?: string;
  batchNo?: string;
  conversationId?: string;
  action?: string;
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

/**
 * 执行页面动作，返回是否发生了跳转。
 * 报告动作沿用当前统一会话跳转工作台，不再新建报告会话、不再 handoff 重发指令。
 */
export function runAgentAction(router: Router, action?: AgentAction | null) {
  if (!action) {
    return false;
  }
  if (action.type === 'report') {
    const path = action.path && isRegisteredRoute(router, action.path) ? action.path : REPORT_ASSISTANT_PATH;
    if (action.conversationId) {
      unifiedChatState.conversationId = action.conversationId;
    }
    applyReportContext({
      batchNo: action.batchNo,
      lybm: action.lybm,
      lymc: action.lymc,
      reportId: action.reportId,
      reportName: action.reportName,
      reportMode: action.reportMode,
      activeBatchNo: action.activeBatchNo,
    });
    if (router.currentRoute.value.path !== path) {
      router.push(path);
    }
    return true;
  }
  if (action.type === 'navigate' && isRegisteredRoute(router, action.path)) {
    router.push(action.path!);
    return true;
  }
  return false;
}