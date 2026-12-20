package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.Map;

/**
 * 资料报告 Agent 事件输出抽象（独立于 ReportEventSink，由 Service 适配到统一 SSE / 旧 SSE）。
 */
public interface MaterialReportAgentListener {

    default void text(String text) {
    }

    default void progress(int chapterNo, String status, String message, String batchNo) {
    }

    default void refresh(String batchNo) {
    }

    default void graph(String node, String phase, Map<String, Object> snapshot) {
    }

    default void outline(JSONArray outline) {
    }

    default void coverage(JSONObject coverage) {
    }

    default void usage(JSONObject usage) {
    }

    default boolean isCancelled() {
        return false;
    }
}