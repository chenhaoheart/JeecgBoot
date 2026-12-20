package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

/**
 * 报告助手事件输出抽象。
 * 旧 /sh/report/agent/* 链路用命名 SSE 事件（text/delta/progress/choose...）适配；
 * 统一对话路由执行器用统一 JSON EventData SSE 事件（MESSAGE/REPORT_PROGRESS/REPORT_OUTLINE...）适配。
 */
public interface ReportEventSink {

    void text(String text);

    default void delta(String token) {
        text(token);
    }

    default void thinking(String token) {
    }

    default void thinkingEnd() {
    }

    default void progress(int chapterNo, String status, String message, String batchNo) {
    }

    /** graph 快照（含 node/phase/batchNo/targetChapters 等） */
    default void graph(JSONObject snapshot) {
    }

    default void outline(JSONArray outline) {
    }

    default void watershed(String lybm, String lymc, String batchNo) {
    }

    /** 流域候选列表（[{lybm,lymc}]） */
    default void choose(JSONArray choices) {
    }

    default void refresh(String batchNo) {
    }

    default void download(String batchNo, String lybm, String chapterNos) {
    }

    default void kbSources(JSONArray sources) {
    }

    /** 资料报告 Agent 的覆盖度/缺口/冲突摘要（统一 SSE 映射为 REPORT_MATERIAL_ANALYSIS） */
    default void materialCoverage(JSONObject coverage) {
    }

    default void usage(JSONObject usage) {
    }

    default void error(String message) {
    }

    default void done(String reason) {
    }

    /** 长任务心跳 */
    default void ping() {
    }

    /** 是否需要主动推送 USAGE 快照事件（统一 SSE 需要，旧命名链路由 usageTracker 通道推送） */
    default boolean wantsUsageEvents() {
        return false;
    }
}