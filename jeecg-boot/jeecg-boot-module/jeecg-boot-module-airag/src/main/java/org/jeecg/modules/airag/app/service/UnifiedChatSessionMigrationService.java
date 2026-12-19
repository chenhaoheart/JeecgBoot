package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.shreport.entity.ShReportAgentSession;
import org.jeecg.modules.airag.shreport.service.ShReportAgentSessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史会话一次性迁移到统一 Redis 会话存储：
 * <ol>
 *   <li>旧通用对话 Redis 键 airag:chat:{username}[:{sessionType}]:{conversationId}</li>
 *   <li>旧报告助手 PostgreSQL 会话表 sh_report_agent_session</li>
 * </ol>
 * 幂等可重跑：按 conversationId 去重，消息按 id 并集合并；旧数据保留只读备份。
 */
@Slf4j
@Service
public class UnifiedChatSessionMigrationService {

    private static final String LEGACY_CHAT_PREFIX = "airag:chat:";
    private static final String[] RESERVED_SEGMENTS = {"session", "index", "owner", "deleted"};

    @Autowired
    private UnifiedChatSessionStore unifiedStore;

    @Autowired(required = false)
    private RedisUtil redisUtil;

    @Autowired(required = false)
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired(required = false)
    private ShReportAgentSessionService agentSessionService;

    @Autowired(required = false)
    private GeneralAgentAppService generalAgentAppService;

    @Value("${airag.chat.migrate-legacy-on-startup:true}")
    private boolean migrateOnStartup;

    /** 已按用户懒迁移旧通用会话的标记（避免列表为空时重复扫描） */
    private final java.util.Set<String> migratedUsers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @EventListener(ApplicationReadyEvent.class)
    public void migrateOnReady() {
        if (!migrateOnStartup) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                // 等其它 ApplicationReady 监听器完成建表（报告会话表/资料表）
                Thread.sleep(3000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                JSONObject result = migrateAll();
                log.info("[UnifiedChat]历史会话迁移完成: {}", result.toJSONString());
            } catch (Exception e) {
                log.warn("[UnifiedChat]历史会话迁移异常（可稍后通过接口重试）: {}", e.getMessage(), e);
            }
        }, "unified-chat-legacy-migrate");
        t.setDaemon(true);
        t.start();
    }

    /** 执行全部迁移，返回各类迁移数量；幂等 */
    public JSONObject migrateAll() {
        JSONObject result = new JSONObject(true);
        result.put("redisLegacy", migrateLegacyRedisSessions());
        result.put("reportSessions", migrateReportSessions());
        return result;
    }

    /** 旧通用会话迁移（遍历旧 airag:chat:{username}[:type]:{convId} 键） */
    public int migrateLegacyRedisSessions() {
        if (redisUtil == null || redisTemplate == null) {
            return 0;
        }
        int count = 0;
        try {
            List<String> keys = redisUtil.scan(LEGACY_CHAT_PREFIX + "*");
            if (keys == null || keys.isEmpty()) {
                return 0;
            }
            for (String key : keys) {
                if (key == null || !key.startsWith(LEGACY_CHAT_PREFIX)) {
                    continue;
                }
                String rest = key.substring(LEGACY_CHAT_PREFIX.length());
                String[] parts = rest.split(":");
                if (parts.length < 2 || isReserved(parts[0])) {
                    continue;
                }
                String userId = parts[0];
                String sessionType = parts.length > 2 ? parts[1] : "";
                String conversationId = parts[parts.length - 1];
                if (StringUtils.isBlank(userId) || StringUtils.isBlank(conversationId)) {
                    continue;
                }
                if (unifiedStore.get(userId, conversationId) != null) {
                    continue;
                }
                ChatConversation legacy = readLegacyConversation(key);
                if (legacy == null) {
                    continue;
                }
                if (StringUtils.isBlank(legacy.getId())) {
                    legacy.setId(conversationId);
                }
                if (StringUtils.isBlank(legacy.getSessionType()) && StringUtils.isNotBlank(sessionType)) {
                    legacy.setSessionType(sessionType);
                }
                JSONObject session = UnifiedChatSessionCodec.toUnifiedFromLegacyConversation(legacy, defaultAppId());
                if (session == null) {
                    continue;
                }
                session.put("conversationId", conversationId);
                session.put("userId", userId);
                // 同时尝试并入旧报告上下文（若存在）
                JSONObject reportCtx = loadLegacyReportContext(conversationId);
                if (reportCtx != null && !reportCtx.isEmpty()) {
                    session.put("reportContext", reportCtx);
                    JSONObject flags = session.getJSONObject("reportFlags");
                    if (flags == null) {
                        flags = new JSONObject();
                        session.put("reportFlags", flags);
                    }
                    if (StringUtils.isNotBlank(reportCtx.getString("batchNo"))
                            || StringUtils.isNotBlank(reportCtx.getString("lybm"))) {
                        flags.put("hasReport", true);
                        flags.put("lastRouteCode", "flood_report_agent");
                    }
                }
                unifiedStore.save(userId, session, false);
                count++;
            }
        } catch (Exception e) {
            log.warn("[UnifiedChat]迁移旧通用 Redis 会话失败: {}", e.getMessage());
        }
        return count;
    }

    /** 按用户懒迁移旧通用会话（/airag/chat/conversations 首读时保证旧历史可见；每用户只扫一次） */
    public int migrateLegacyRedisForUser(String userId) {
        if (StringUtils.isBlank(userId) || redisUtil == null || redisTemplate == null) {
            return 0;
        }
        if (!migratedUsers.add(userId)) {
            return 0;
        }
        int count = 0;
        try {
            List<String> keys = redisUtil.scan(LEGACY_CHAT_PREFIX + userId + ":*");
            if (keys == null || keys.isEmpty()) {
                return 0;
            }
            for (String key : keys) {
                if (key == null || !key.startsWith(LEGACY_CHAT_PREFIX)) {
                    continue;
                }
                String rest = key.substring(LEGACY_CHAT_PREFIX.length());
                String[] parts = rest.split(":");
                if (parts.length < 2 || !userId.equals(parts[0]) || isReserved(parts[0])) {
                    continue;
                }
                String sessionType = parts.length > 2 ? parts[1] : "";
                String conversationId = parts[parts.length - 1];
                if (StringUtils.isBlank(conversationId) || unifiedStore.get(userId, conversationId) != null) {
                    continue;
                }
                ChatConversation legacy = readLegacyConversation(key);
                if (legacy == null) {
                    continue;
                }
                if (StringUtils.isBlank(legacy.getId())) {
                    legacy.setId(conversationId);
                }
                if (StringUtils.isBlank(legacy.getSessionType()) && StringUtils.isNotBlank(sessionType)) {
                    legacy.setSessionType(sessionType);
                }
                JSONObject session = UnifiedChatSessionCodec.toUnifiedFromLegacyConversation(legacy, defaultAppId());
                if (session == null) {
                    continue;
                }
                session.put("conversationId", conversationId);
                session.put("userId", userId);
                JSONObject reportCtx = loadLegacyReportContext(conversationId);
                if (reportCtx != null && !reportCtx.isEmpty()) {
                    session.put("reportContext", reportCtx);
                }
                unifiedStore.save(userId, session, false);
                count++;
            }
        } catch (Exception e) {
            log.warn("[UnifiedChat]按用户迁移旧通用会话失败 userId={}: {}", userId, e.getMessage());
        }
        return count;
    }

    /** 旧报告助手 PG 会话迁移到统一会话（按 conversationId 幂等，消息按 id 并集） */
    public int migrateReportSessions() {
        if (agentSessionService == null) {
            return 0;
        }
        int count = 0;
        try {
            List<ShReportAgentSession> rows = agentSessionService.listAll();
            if (rows == null || rows.isEmpty()) {
                return 0;
            }
            String appId = defaultAppId();
            for (ShReportAgentSession row : rows) {
                if (row == null || StringUtils.isBlank(row.getUserId()) || StringUtils.isBlank(row.getConversationId())) {
                    continue;
                }
                String userId = row.getUserId();
                String conversationId = row.getConversationId();
                if (unifiedStore.isDeleted(userId, conversationId)) {
                    continue;
                }
                JSONObject existing = unifiedStore.get(userId, conversationId);
                JSONObject session = existing != null ? existing : unifiedStore.newSession(userId, conversationId);
                if (existing == null) {
                    session.put("appId", appId);
                    session.put("sessionType", "");
                    long update = row.getUpdateTime() == null || row.getUpdateTime() <= 0
                            ? System.currentTimeMillis() : row.getUpdateTime();
                    long create = row.getCreateTime() != null ? row.getCreateTime().getTime() : update;
                    session.put("createTime", create);
                    session.put("updateTime", update);
                }
                if (StringUtils.isNotBlank(row.getTitle()) && StringUtils.isBlank(session.getString("title"))) {
                    session.put("title", row.getTitle());
                }
                if (StringUtils.isBlank(session.getString("appId"))) {
                    session.put("appId", appId);
                }
                if (row.getArchived() != null && row.getArchived() == 1) {
                    session.put("archived", true);
                }
                // 报告上下文
                JSONObject rc = session.getJSONObject("reportContext");
                if (rc == null) {
                    rc = new JSONObject(true);
                    session.put("reportContext", rc);
                }
                putIfBlank(rc, "batchNo", row.getBatchNo());
                putIfBlank(rc, "lybm", row.getLybm());
                putIfBlank(rc, "lymc", row.getLymc());
                putIfBlank(rc, "wsmc", row.getLymc());
                putIfBlank(rc, "modelId", row.getModelId());
                putIfBlank(rc, "modelLabel", row.getModelLabel());
                if (rc.getJSONArray("history") == null) {
                    rc.put("history", new JSONArray());
                }
                if (!rc.containsKey("cancelled")) {
                    rc.put("cancelled", false);
                }
                if (StringUtils.isBlank(session.getString("modelId")) && StringUtils.isNotBlank(row.getModelId())) {
                    session.put("modelId", row.getModelId());
                }
                if (StringUtils.isBlank(session.getString("modelLabel")) && StringUtils.isNotBlank(row.getModelLabel())) {
                    session.put("modelLabel", row.getModelLabel());
                }
                JSONObject flags = session.getJSONObject("reportFlags");
                if (flags == null) {
                    flags = new JSONObject();
                    session.put("reportFlags", flags);
                }
                if (StringUtils.isNotBlank(row.getBatchNo()) || StringUtils.isNotBlank(row.getLybm())) {
                    flags.put("hasReport", true);
                }
                if (StringUtils.isBlank(flags.getString("lastRouteCode"))) {
                    flags.put("lastRouteCode", "flood_report_agent");
                }
                // 消息转换 + 并集
                JSONArray incoming = convertReportMessages(row, session.getLongValue("createTime"));
                JSONArray merged = mergeMessages(session.getJSONArray("messages"), incoming);
                session.put("messages", merged);
                long rowUpdate = row.getUpdateTime() == null ? 0L : row.getUpdateTime();
                if (rowUpdate > 0) {
                    long oldUpdate = session.getLongValue("updateTime");
                    session.put("updateTime", Math.max(oldUpdate, rowUpdate));
                }
                if (existing == null || !incoming.isEmpty()) {
                    unifiedStore.save(userId, session, false);
                }
                count++;
            }
        } catch (Exception e) {
            log.warn("[UnifiedChat]迁移旧报告 PG 会话失败: {}", e.getMessage(), e);
        }
        return count;
    }

    private JSONArray convertReportMessages(ShReportAgentSession row, long fallbackTime) {
        JSONArray out = new JSONArray();
        if (row.getMessages() == null || row.getMessages().isBlank()) {
            return out;
        }
        try {
            JSONArray source = JSON.parseArray(row.getMessages());
            if (source == null) {
                return out;
            }
            long base = (row.getUpdateTime() != null && row.getUpdateTime() > 0) ? row.getUpdateTime() : fallbackTime;
            for (int i = 0; i < source.size(); i++) {
                JSONObject src = source.getJSONObject(i);
                if (src == null || StringUtils.isBlank(src.getString("content"))
                        && StringUtils.isBlank(src.getString("role"))) {
                    continue;
                }
                JSONObject msg = new JSONObject(true);
                msg.putAll(src);
                String role = UnifiedChatSessionCodec.toUnifiedRole(src.getString("role"));
                msg.put("role", role);
                String content = StringUtils.defaultString(src.getString("content"));
                msg.put("content", content);
                long time = src.getLongValue("time");
                if (time <= 0) {
                    time = base - (source.size() - i) + i;
                }
                msg.put("time", time);
                if (StringUtils.isBlank(msg.getString("id"))) {
                    msg.put("id", UnifiedChatSessionStore.stableMessageId(role, content));
                }
                out.add(msg);
            }
        } catch (Exception e) {
            log.warn("[UnifiedChat]解析旧报告会话消息失败 conv={}: {}", row.getConversationId(), e.getMessage());
        }
        return out;
    }

    private JSONArray mergeMessages(JSONArray left, JSONArray right) {
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        ingestMessages(byId, left);
        ingestMessages(byId, right);
        List<JSONObject> list = new ArrayList<>(byId.values());
        list.sort((a, b) -> Long.compare(a.getLongValue("time"), b.getLongValue("time")));
        JSONArray out = new JSONArray();
        out.addAll(list);
        return out;
    }

    private void ingestMessages(Map<String, JSONObject> byId, JSONArray arr) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.size(); i++) {
            JSONObject raw = arr.getJSONObject(i);
            if (raw == null || StringUtils.isBlank(raw.getString("role"))) {
                continue;
            }
            JSONObject msg = new JSONObject(true);
            msg.putAll(raw);
            String role = UnifiedChatSessionCodec.toUnifiedRole(msg.getString("role"));
            msg.put("role", role);
            String id = msg.getString("id");
            if (StringUtils.isBlank(id)) {
                id = UnifiedChatSessionStore.stableMessageId(role, StringUtils.defaultString(msg.getString("content")));
                msg.put("id", id);
            }
            JSONObject prev = byId.get(id);
            if (prev == null)
                byId.put(id, msg);
            else {
                // 同 id 消息保留内容更完整的一条，同时保留时间更早的
                int prevLen = StringUtils.length(prev.getString("content"));
                int curLen = StringUtils.length(msg.getString("content"));
                JSONObject keep = curLen >= prevLen ? msg : prev;
                keep.put("time", Math.min(prev.getLongValue("time"), msg.getLongValue("time")));
                byId.put(id, keep);
            }
        }
    }

    private ChatConversation readLegacyConversation(String key) {
        try {
            Object raw = redisTemplate.boundValueOps(key).get();
            if (raw == null) {
                return null;
            }
            if (raw instanceof ChatConversation conversation) {
                return conversation;
            }
            if (raw instanceof Map<?, ?> map) {
                JSONObject json = new JSONObject(true);
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() != null && !"@class".equals(String.valueOf(entry.getKey()))) {
                        json.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                }
                return JSON.parseObject(json.toJSONString(), ChatConversation.class);
            }
            String text = String.valueOf(raw).trim();
            if (text.startsWith("\"") && text.endsWith("\"")) {
                try {
                    text = String.valueOf(JSON.parse(text));
                } catch (Exception ignore) {
                }
            }
            return JSON.parseObject(text, ChatConversation.class);
        } catch (Exception e) {
            log.warn("[UnifiedChat]读取旧通用会话失败 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    private JSONObject loadLegacyReportContext(String conversationId) {
        if (redisUtil == null) {
            return null;
        }
        try {
            Object raw = redisUtil.get("shreport:conv:" + conversationId);
            if (raw == null) {
                return null;
            }
            if (raw instanceof JSONObject) {
                return (JSONObject) raw;
            }
            return JSON.parseObject(String.valueOf(raw));
        } catch (Exception ignore) {
            return null;
        }
    }

    private String defaultAppId() {
        try {
            AiragApp general = generalAgentAppService == null ? null : generalAgentAppService.resolve();
            if (general != null && StringUtils.isNotBlank(general.getId())) {
                return general.getId();
            }
        } catch (Exception ignore) {
        }
        return AiAppConsts.DEFAULT_APP_ID;
    }

    private static boolean isReserved(String segment) {
        for (String reserved : RESERVED_SEGMENTS) {
            if (reserved.equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static void putIfBlank(JSONObject target, String key, Object value) {
        if (StringUtils.isBlank(target.getString(key)) && value != null && StringUtils.isNotBlank(String.valueOf(value))) {
            target.put(key, value);
        }
    }
}