package org.jeecg.modules.airag.shreport.component;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;

import java.util.function.BiConsumer;

/**
 * 旧报告助手 SSE 适配：把领域事件转换成旧的命名 SSE 事件（text/progress/graph/outline/watershed/choose/refresh/download/kb_sources/error/done）。
 */
public class SseReportEventSink implements ReportEventSink {

    private final BiConsumer<String, Object> handler;
    private final Runnable pingHandler;

    public SseReportEventSink(BiConsumer<String, Object> handler) {
        this(handler, null);
    }

    public SseReportEventSink(BiConsumer<String, Object> handler, Runnable pingHandler) {
        this.handler = handler;
        this.pingHandler = pingHandler;
    }

    private void emit(String event, Object data) {
        if (handler != null) {
            handler.accept(event, data);
        }
    }

    @Override
    public void text(String text) {
        emit("text", text);
    }

    @Override
    public void delta(String token) {
        emit("delta", token);
    }

    @Override
    public void thinking(String token) {
        emit("thinking", token);
    }

    @Override
    public void thinkingEnd() {
        emit("thinking_end", "");
    }

    @Override
    public void progress(int chapterNo, String status, String message, String batchNo) {
        JSONObject p = new JSONObject();
        p.put("chapterNo", chapterNo);
        p.put("status", status);
        p.put("message", message);
        p.put("batchNo", batchNo);
        emit("progress", p.toJSONString());
    }

    @Override
    public void graph(JSONObject snapshot) {
        emit("graph", snapshot == null ? "{}" : snapshot.toJSONString());
    }

    @Override
    public void outline(JSONArray outline) {
        emit("outline", outline == null ? "[]" : outline.toJSONString());
    }

    @Override
    public void watershed(String lybm, String lymc, String batchNo) {
        emit("watershed", lybm + "|" + (lymc == null ? "" : lymc));
    }

    @Override
    public void choose(JSONArray choices) {
        emit("choose", choices == null ? "[]" : choices.toJSONString());
    }

    @Override
    public void refresh(String batchNo) {
        emit("refresh", batchNo);
    }

    @Override
    public void download(String batchNo, String lybm, String chapterNos) {
        String payload = batchNo + "|" + lybm;
        if (chapterNos != null && !chapterNos.isEmpty()) {
            payload = payload + "|" + chapterNos;
        }
        emit("download", payload);
    }

    @Override
    public void kbSources(JSONArray sources) {
        emit("kb_sources", sources == null ? "[]" : sources.toJSONString());
    }

    @Override
    public void usage(JSONObject usage) {
        emit("usage", usage == null ? "{}" : usage.toJSONString());
    }

    @Override
    public void error(String message) {
        emit("error", message);
    }

    @Override
    public void done(String reason) {
        emit("done", reason == null ? "ok" : reason);
    }

    @Override
    public void ping() {
        if (pingHandler != null) {
            pingHandler.run();
        }
    }
}