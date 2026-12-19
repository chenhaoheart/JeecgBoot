import { shallowRef, watch } from 'vue';

/** 通用智能体交办给报告工作台的任务：新建会话、绑定流域，再在对话里发出这条指令 */
export interface ReportHandoff {
  lybm: string;
  lymc: string;
  /** 交给山洪报告助手的指令原文，例如「帮我生成大崖沟流域的整份报告」 */
  message: string;
  at: number;
}

// 模块级待办。不用 URL query 传递：带 query 跳转会让页面组件按 fullPath 重建，
// 新旧两个实例会各自处理一遍，造成重复发送。
const pending = shallowRef<ReportHandoff | null>(null);

/** 登记一条待办（由通用智能体的“生成报告”工具结果触发） */
export function requestReportHandoff(payload: Omit<ReportHandoff, 'at'>) {
  pending.value = { ...payload, at: Date.now() };
}

/** 取走待办；取走即清空，保证只被执行一次 */
export function consumeReportHandoff(): ReportHandoff | null {
  const take = pending.value;
  pending.value = null;
  return take;
}

/**
 * 订阅待办。keep-alive 下报告页可能同时存在多个实例，这里同步触发、先到先得：
 * 第一个实例取走后待办即为空，其余实例不会重复执行。
 */
export function onReportHandoff(fn: (payload: ReportHandoff) => void) {
  return watch(
    pending,
    (value) => {
      if (!value) {
        return;
      }
      const take = consumeReportHandoff();
      if (take) {
        fn(take);
      }
    },
    { flush: 'sync' }
  );
}
