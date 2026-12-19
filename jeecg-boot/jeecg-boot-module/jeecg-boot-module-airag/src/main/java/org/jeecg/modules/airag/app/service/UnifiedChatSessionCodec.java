package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.common.vo.MessageHistory;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 统一会话 JSON 与原有 ChatConversation / MessageHistory 结构之间的适配。
 * 统一消息格式：{id, role(user|assistant|tool), content, time, thinking, sources, ...原有工具字段}。
 * HTTP 接口仍返回 MessageHistory 结构，前端兼容；存储内部保留统一格式。
 */
public final class UnifiedChatSessionCodec {

    private static final DateTimeFormatter[] TIME_FORMATS = new DateTimeFormatter[]{
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME
    };

    private UnifiedChatSessionCodec() {
    }

    public static String toUnifiedRole(String role) {
        if ("user".equalsIgnoreCase(role)) {
            return "user";
        }
        if ("tool".equalsIgnoreCase(role)) {
            return "tool";
        }
        if ("ai".equalsIgnoreCase(role) || "assistant".equalsIgnoreCase(role)) {
            return "assistant";
        }
        return role == null ? "assistant" : role;
    }

    public static String toMessageHistoryRole(String role) {
        if ("user".equalsIgnoreCase(role)) {
            return "user";
        }
        if ("tool".equalsIgnoreCase(role)) {
            return "tool";
        }
        return "ai";
    }

    /** MessageHistory -> 统一消息 JSON */
    public static JSONObject toUnifiedMessage(MessageHistory history) {
        if (history == null) {
            return null;
        }
        JSONObject obj = (JSONObject) JSON.toJSON(history);
        if (obj == null) {
            obj = new JSONObject(true);
        }
        obj.put("role", toUnifiedRole(history.getRole()));
        if (obj.getLongValue("time") <= 0) {
            obj.put("time", parseTime(history.getDatetime()));
        }
        if (StringUtils.isBlank(obj.getString("id"))) {
            obj.put("id", newMessageId(obj.getLongValue("time")));
        }
        return obj;
    }

    /** 统一消息 JSON -> MessageHistory */
    public static MessageHistory toMessageHistory(JSONObject msg) {
        if (msg == null) {
            return null;
        }
        JSONObject copy = JSONObject.parseObject(msg.toJSONString());
        copy.put("role", toMessageHistoryRole(msg.getString("role")));
        if (StringUtils.isBlank(copy.getString("datetime")) && copy.getLongValue("time") > 0) {
            copy.put("datetime", formatTime(copy.getLongValue("time")));
        }
        return JSON.parseObject(copy.toJSONString(), MessageHistory.class);
    }

    public static List<MessageHistory> toMessageHistories(JSONArray messages) {
        List<MessageHistory> out = new ArrayList<>();
        if (messages == null) {
            return out;
        }
        for (int i = 0; i < messages.size(); i++) {
            JSONObject msg = messages.getJSONObject(i);
            MessageHistory history = toMessageHistory(msg);
            if (history != null) {
                out.add(history);
            }
        }
        return out;
    }

    /**
     * 把 ChatConversation 的 MessageHistory 列表同步回统一会话 JSON。
     * 按位置复用已有统一消息的 id/time/thinking/sources 等扩展字段，避免每次保存丢失元数据；
     * 对不上（清空/重排）时重新生成。
     */
    public static JSONArray syncMessages(JSONArray existing, List<MessageHistory> histories) {
        JSONArray out = new JSONArray();
        List<MessageHistory> list = histories == null ? new ArrayList<>() : histories;
        JSONArray old = existing == null ? new JSONArray() : existing;
        boolean prefixReusable = old.size() <= list.size();
        if (prefixReusable) {
            for (int i = 0; i < old.size(); i++) {
                JSONObject o = old.getJSONObject(i);
                if (o == null || !toUnifiedRole(o.getString("role")).equals(toUnifiedRole(list.get(i).getRole()))) {
                    prefixReusable = false;
                    break;
                }
            }
        }
        for (int i = 0; i < list.size(); i++) {
            JSONObject converted = toUnifiedMessage(list.get(i));
            if (converted == null) {
                continue;
            }
            if (prefixReusable && i < old.size()) {
                JSONObject previous = old.getJSONObject(i);
                JSONObject merged = new JSONObject(true);
                merged.putAll(previous);
                merged.putAll(converted);
                if (StringUtils.isNotBlank(previous.getString("id"))) {
                    merged.put("id", previous.getString("id"));
                }
                if (previous.getLongValue("time") > 0) {
                    merged.put("time", previous.getLongValue("time"));
                }
                if (previous.get("thinking") != null) {
                    merged.put("thinking", previous.get("thinking"));
                }
                if (previous.get("sources") != null) {
                    merged.put("sources", previous.get("sources"));
                }
                converted = merged;
            }
            out.add(converted);
        }
        return out;
    }

    /** 统一会话 JSON -> ChatConversation DTO */
    @SuppressWarnings("unchecked")
    public static ChatConversation toConversation(JSONObject session, boolean includeMessages) {
        if (session == null) {
            return null;
        }
        ChatConversation conversation = new ChatConversation();
        conversation.setId(session.getString("conversationId"));
        conversation.setTitle(session.getString("title"));
        long createTime = session.getLongValue("createTime");
        if (createTime > 0) {
            conversation.setCreateTime(new Date(createTime));
        }
        long updateTime = session.getLongValue("updateTime");
        if (updateTime > 0) {
            conversation.setUpdateTime(new Date(updateTime));
        }
        conversation.setSessionType(session.getString("sessionType"));
        Object flowInputs = session.get("flowInputs");
        if (flowInputs instanceof JSONObject json) {
            conversation.setFlowInputs(new LinkedHashMap<>(json));
        } else if (flowInputs instanceof Map<?, ?> map) {
            conversation.setFlowInputs(new LinkedHashMap<>((Map<String, Object>) map));
        }
        Object izSave = session.get("izSaveSession");
        if (izSave instanceof Boolean b) {
            conversation.setIzSaveSession(b);
        }
        Object appObj = session.get("app");
        if (appObj != null) {
            try {
                if (appObj instanceof JSONObject json) {
                    conversation.setApp(JSON.parseObject(json.toJSONString(), AiragApp.class));
                } else if (appObj instanceof AiragApp app) {
                    conversation.setApp(app);
                }
            } catch (Exception ignore) {
            }
        }
        conversation.setThoughtLevel(session.getString("thoughtLevel"));
        conversation.setModelId(session.getString("modelId"));
        conversation.setModelLabel(session.getString("modelLabel"));
        JSONObject flags = session.getJSONObject("reportFlags");
        if (flags != null && Boolean.TRUE.equals(flags.getBoolean("hasReport"))) {
            conversation.setHasReport(true);
        }
        JSONObject rc = session.getJSONObject("reportContext");
        if (rc != null) {
            conversation.setReportBatchNo(rc.getString("batchNo"));
            conversation.setLymc(rc.getString("lymc"));
        }
        Object archived = session.get("archived");
        if (archived instanceof Boolean b) {
            conversation.setArchived(b);
        }
        if (includeMessages) {
            conversation.setMessages(toMessageHistories(session.getJSONArray("messages")));
        }
        conversation.setSessionJson(session);
        return conversation;
    }

    /** 把 ChatConversation 的最新字段写回其来源 sessionJson（保留 reportContext/reportFlags/usage 等） */
    public static void applyConversationToSession(ChatConversation conversation, JSONObject session, String appSnapshotJson) {
        if (conversation == null || session == null) {
            return;
        }
        if (StringUtils.isNotBlank(conversation.getTitle())) {
            session.put("title", conversation.getTitle());
        }
        if (conversation.getCreateTime() != null) {
            session.put("createTime", conversation.getCreateTime().getTime());
        }
        if (conversation.getUpdateTime() != null) {
            session.put("updateTime", conversation.getUpdateTime().getTime());
        }
        session.put("sessionType", conversation.getSessionType() == null ? "" : conversation.getSessionType());
        if (conversation.getFlowInputs() != null) {
            session.put("flowInputs", new JSONObject(conversation.getFlowInputs()));
        }
        if (conversation.getIzSaveSession() != null) {
            session.put("izSaveSession", conversation.getIzSaveSession());
        }
        if (conversation.getApp() != null) {
            session.put("appId", conversation.getApp().getId());
            JSONObject appJson = appSnapshotJson != null
                    ? JSON.parseObject(appSnapshotJson)
                    : (JSONObject) JSON.toJSON(conversation.getApp());
            session.put("app", appJson);
        } else if (StringUtils.isNotBlank(conversation.getModelId())) {
            session.put("modelId", conversation.getModelId());
        }
        if (StringUtils.isNotBlank(conversation.getThoughtLevel())) {
            session.put("thoughtLevel", conversation.getThoughtLevel());
        }
        if (conversation.getModelId() != null) {
            session.put("modelId", conversation.getModelId());
        }
        if (conversation.getModelLabel() != null) {
            session.put("modelLabel", conversation.getModelLabel());
        }
        if (conversation.getArchived() != null) {
            session.put("archived", conversation.getArchived());
        }
        if (conversation.getMessages() != null) {
            session.put("messages", syncMessages(session.getJSONArray("messages"), conversation.getMessages()));
        }
    }

    public static JSONObject toUnifiedFromLegacyConversation(ChatConversation conversation, String appIdFallback) {
        if (conversation == null) {
            return null;
        }
        JSONObject session = new JSONObject(true);
        session.put("conversationId", conversation.getId());
        session.put("appId", conversation.getApp() != null && StringUtils.isNotBlank(conversation.getApp().getId())
                ? conversation.getApp().getId() : StringUtils.defaultString(appIdFallback));
        session.put("sessionType", conversation.getSessionType() == null ? "" : conversation.getSessionType());
        session.put("title", StringUtils.defaultString(conversation.getTitle()));
        long create = conversation.getCreateTime() == null ? System.currentTimeMillis() : conversation.getCreateTime().getTime();
        session.put("createTime", create);
        long update = create;
        JSONArray messages = new JSONArray();
        if (conversation.getMessages() != null) {
            for (MessageHistory history : conversation.getMessages()) {
                JSONObject msg = toUnifiedMessage(history);
                if (msg != null) {
                    messages.add(msg);
                    update = Math.max(update, msg.getLongValue("time"));
                }
            }
        }
        session.put("updateTime", update);
        session.put("runId", 0L);
        session.put("cancelled", false);
        session.put("thoughtLevel", "off");
        session.put("modelId", "");
        session.put("modelLabel", "");
        JSONObject usage = new JSONObject();
        usage.put("calls", 0);
        usage.put("inputTokens", 0L);
        usage.put("outputTokens", 0L);
        usage.put("totalTokens", 0L);
        session.put("usage", usage);
        session.put("messages", messages);
        if (conversation.getFlowInputs() != null) {
            session.put("flowInputs", new JSONObject(conversation.getFlowInputs()));
        }
        if (conversation.getIzSaveSession() != null) {
            session.put("izSaveSession", conversation.getIzSaveSession());
        }
        if (conversation.getApp() != null) {
            session.put("app", JSON.toJSON(conversation.getApp()));
        }
        session.put("reportContext", new JSONObject());
        JSONObject flags = new JSONObject();
        flags.put("hasReport", false);
        flags.put("lastReportAction", null);
        flags.put("lastRouteCode", null);
        session.put("reportFlags", flags);
        return session;
    }

    public static long parseTime(String datetime) {
        if (StringUtils.isBlank(datetime)) {
            return System.currentTimeMillis();
        }
        String text = datetime.trim();
        for (DateTimeFormatter formatter : TIME_FORMATS) {
            try {
                LocalDateTime time = LocalDateTime.parse(text, formatter);
                return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (Exception ignore) {
            }
        }
        try {
            return Long.parseLong(text);
        } catch (Exception ignore) {
        }
        return System.currentTimeMillis();
    }

    public static String formatTime(long time) {
        if (time <= 0) {
            return "";
        }
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        return LocalDateTime.ofInstant(new Date(time).toInstant(), ZoneId.systemDefault()).format(formatter);
    }

    private static String newMessageId(long time) {
        return "m-" + (time > 0 ? time : System.currentTimeMillis()) + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}