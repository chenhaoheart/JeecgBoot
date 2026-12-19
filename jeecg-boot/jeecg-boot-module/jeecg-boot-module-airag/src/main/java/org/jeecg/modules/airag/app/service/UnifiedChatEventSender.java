package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.common.consts.AiragConsts;
import org.jeecg.modules.airag.common.utils.AiragLocalCache;
import org.jeecg.modules.airag.common.vo.event.EventData;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 统一对话 SSE 事件发送工具：供路由执行器（长任务）复用 /airag/chat/send 的 EventData JSON SSE、
 * 事件历史缓存（断线重放）与 emitter 生命周期清理。
 */
@Slf4j
public final class UnifiedChatEventSender {

    private UnifiedChatEventSender() {
    }

    public static SseEmitter emitter(String requestId) {
        return AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE, requestId);
    }

    /** 发送 EventData 事件并写入历史缓存；返回是否发送成功 */
    public static boolean send(String requestId, EventData eventData) {
        if (requestId == null || eventData == null) {
            return false;
        }
        SseEmitter emitter = emitter(requestId);
        if (emitter == null) {
            log.debug("[UnifiedChat]SSE 已关闭，丢弃事件 requestId={} event={}", requestId, eventData.getEvent());
            return false;
        }
        return sendToEmitter(requestId, emitter, eventData);
    }

    /** 发送事件到指定 emitter（用于首次连接尚未进入缓存时的场景） */
    public static boolean sendToEmitter(String requestId, SseEmitter emitter, EventData eventData) {
        if (emitter == null || eventData == null) {
            return false;
        }
        try {
            String eventStr = JSONObject.toJSONString(eventData);
            synchronized (emitter) {
                emitter.send(SseEmitter.event().data(eventStr));
            }
            appendHistory(eventData);
            return true;
        } catch (Exception e) {
            log.warn("[UnifiedChat]发送 SSE 事件失败 requestId={} event={}: {}", requestId, eventData.getEvent(), e.getMessage());
            return false;
        }
    }

    private static void appendHistory(EventData eventData) {
        String requestId = eventData.getRequestId();
        if (requestId == null || requestId.isEmpty()) {
            return;
        }
        List<EventData> historyMsg = AiragLocalCache.get(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, requestId);
        if (historyMsg == null) {
            historyMsg = new CopyOnWriteArrayList<>();
            AiragLocalCache.put(AiragConsts.CACHE_TYPE_SSE_HISTORY_MSG, requestId, historyMsg);
        }
        historyMsg.add(eventData);
    }

    /** 长任务心跳：SSE 注释行，不进入事件历史（避免污染重放） */
    public static void ping(String requestId) {
        SseEmitter emitter = emitter(requestId);
        if (emitter == null) {
            return;
        }
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().comment("ping"));
            }
        } catch (Exception ignore) {
        }
    }

    /** 发送结束事件并清理 emitter 缓存、关闭连接（保留事件历史供重放） */
    public static void complete(String requestId, EventData endEvent) {
        if (requestId == null || requestId.isEmpty()) {
            return;
        }
        SseEmitter emitter = emitter(requestId);
        if (endEvent != null && emitter != null) {
            sendToEmitter(requestId, emitter, endEvent);
        }
        cleanup(requestId);
        if (emitter != null) {
            try {
                emitter.complete();
            } catch (Exception ignore) {
            }
        }
    }

    /** 只清理缓存（异常/已关闭场景） */
    public static void cleanup(String requestId) {
        AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE, requestId);
        AiragLocalCache.remove(AiragConsts.CACHE_TYPE_SSE_SEND_TIME, requestId);
    }
}