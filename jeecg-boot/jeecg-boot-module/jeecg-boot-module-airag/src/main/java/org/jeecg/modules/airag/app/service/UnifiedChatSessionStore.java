package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 统一对话会话存储（Redis 主存储 + 进程内 ConcurrentHashMap 降级）。
 * <p>
 * 通用 AI 对话框与山洪报告助手共用同一份会话 JSON：
 * 聊天消息历史、报告上下文 reportContext、模型/思考模式、Token 用量、runId/cancelled 等都在同一条记录里。
 * 参考原 ShReportSessionStore 的设计（单 JSON、TTL、内存降级、runId/cancelled），并扩展为用户会话索引与报告上下文。
 * <p>
 * Redis Key：
 * <ul>
 *   <li>airag:chat:session:{userId}:{conversationId} 会话主数据 JSON</li>
 *   <li>airag:chat:index:{userId} 用户会话 ZSet 索引，score=updateTime</li>
 *   <li>airag:chat:owner:{conversationId} 会话归属用户，供报告链路按 conversationId 反查</li>
 *   <li>airag:chat:deleted:{userId}:{conversationId} 删除墓碑，防止后台流结束时把已删会话写回</li>
 * </ul>
 */
@Slf4j
@Component
public class UnifiedChatSessionStore {

    public static final String KEY_PREFIX = "airag:chat:session:";
    public static final String INDEX_PREFIX = "airag:chat:index:";
    public static final String OWNER_PREFIX = "airag:chat:owner:";
    public static final String DEL_PREFIX = "airag:chat:deleted:";

    private static final long DEFAULT_TTL_DAYS = 7L;

    /** 会话 TTL（天）；<=0 表示不过期。默认 7 天，与报告助手原 TTL 一致 */
    @Value("${airag.chat.session-ttl-days:7}")
    private long sessionTtlDays = DEFAULT_TTL_DAYS;

    @Autowired(required = false)
    private RedisUtil redisUtil;

    @Autowired(required = false)
    private RedisTemplate<String, Object> redisTemplate;

    /** Redis 不可用时的进程内降级副本 */
    private final ConcurrentHashMap<String, JSONObject> localSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LinkedHashMap<String, Long>> localIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> localOwners = new ConcurrentHashMap<>();
    private final Set<String> localDeleted = ConcurrentHashMap.newKeySet();
    /** Redis 写入失败的本地缓存标记：后续读取时仍可从内存命中 */
    private final Set<String> localOnly = ConcurrentHashMap.newKeySet();
    /** 同一会话串行读写锁 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    private long ttlSeconds() {
        long days = sessionTtlDays;
        if (days <= 0) {
            return 0L;
        }
        return days * 24L * 3600L;
    }

    private String cacheKey(String userId, String conversationId) {
        return userId + ":" + conversationId;
    }

    public String sessionKey(String userId, String conversationId) {
        return KEY_PREFIX + userId + ":" + conversationId;
    }

    public String indexKey(String userId) {
        return INDEX_PREFIX + userId;
    }

    public String ownerKey(String conversationId) {
        return OWNER_PREFIX + conversationId;
    }

    public String deletedKey(String userId, String conversationId) {
        return DEL_PREFIX + userId + ":" + conversationId;
    }

    private Object lockOf(String userId, String conversationId) {
        return locks.computeIfAbsent(cacheKey(userId, conversationId), k -> new Object());
    }

    /** 读取会话；不存在或读取失败返回 null */
    public JSONObject get(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return null;
        }
        String key = cacheKey(userId, conversationId);
        if (redisUtil != null) {
            try {
                Object raw = redisUtil.get(sessionKey(userId, conversationId));
                if (raw == null) {
                    if (localOnly.contains(key)) {
                        JSONObject local = localSessions.get(key);
                        return local == null ? null : deepCopy(local);
                    }
                    localSessions.remove(key);
                    return null;
                }
                JSONObject session = parseSession(raw);
                if (session != null) {
                    localOnly.remove(key);
                    localSessions.put(key, session);
                }
                return session;
            } catch (Exception e) {
                log.warn("[UnifiedChat]读取会话失败，降级内存 userId={} conv={}: {}", userId, conversationId, e.getMessage());
            }
        }
        JSONObject local = localSessions.get(key);
        return local == null ? null : deepCopy(local);
    }

    /** 按 conversationId 反查归属用户并读取会话 */
    public JSONObject getByConversationId(String conversationId) {
        if (isEmpty(conversationId)) {
            return null;
        }
        String owner = ownerOf(conversationId);
        if (isEmpty(owner)) {
            return null;
        }
        return get(owner, conversationId);
    }

    /** 按 conversationId 反查归属用户（Redis owner 键优先，进程内映射兜底） */
    public String ownerOf(String conversationId) {
        if (isEmpty(conversationId)) {
            return null;
        }
        if (redisUtil != null) {
            try {
                Object owner = redisUtil.get(ownerKey(conversationId));
                if (owner != null) {
                    String text = String.valueOf(owner).trim();
                    if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                        text = text.substring(1, text.length() - 1);
                    }
                    if (!text.isEmpty()) {
                        localOwners.put(conversationId, text);
                        return text;
                    }
                }
            } catch (Exception e) {
                log.warn("[UnifiedChat]读取会话归属失败 conv={}: {}", conversationId, e.getMessage());
            }
        }
        return localOwners.get(conversationId);
    }

    /** 会话不存在时创建默认会话并保存 */
    public JSONObject getOrCreate(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return null;
        }
        synchronized (lockOf(userId, conversationId)) {
            JSONObject existing = get(userId, conversationId);
            if (existing != null) {
                return existing;
            }
            JSONObject session = newSession(userId, conversationId);
            save(userId, session);
            return session;
        }
    }

    public JSONObject newSession(String userId, String conversationId) {
        long now = System.currentTimeMillis();
        JSONObject session = new JSONObject(true);
        session.put("conversationId", conversationId);
        session.put("userId", userId);
        session.put("appId", AiAppConsts.DEFAULT_APP_ID);
        session.put("sessionType", "");
        session.put("title", "");
        session.put("createTime", now);
        session.put("updateTime", now);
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
        session.put("messages", new JSONArray());
        session.put("reportContext", new JSONObject());
        JSONObject flags = new JSONObject();
        flags.put("hasReport", false);
        flags.put("lastReportAction", null);
        flags.put("lastRouteCode", null);
        session.put("reportFlags", flags);
        return session;
    }

    /** 保存会话（刷新 updateTime 与索引） */
    public void save(String userId, JSONObject session) {
        save(userId, session, true);
    }

    /**
     * 保存会话。
     *
     * @param touch 是否刷新 updateTime（迁移历史数据时保持原时间可传 false）
     */
    public void save(String userId, JSONObject session, boolean touch) {
        if (isEmpty(userId) || session == null) {
            return;
        }
        String conversationId = session.getString("conversationId");
        if (isEmpty(conversationId)) {
            return;
        }
        if (isDeleted(userId, conversationId)) {
            log.info("[UnifiedChat]会话已删除，跳过写回 userId={} conv={}", userId, conversationId);
            return;
        }
        synchronized (lockOf(userId, conversationId)) {
            session.put("userId", userId);
            session.put("conversationId", conversationId);
            long now = System.currentTimeMillis();
            if (session.getLongValue("createTime") <= 0) {
                session.put("createTime", now);
            }
            if (touch || session.getLongValue("updateTime") <= 0) {
                session.put("updateTime", now);
            }
            long updateTime = session.getLongValue("updateTime");
            String key = cacheKey(userId, conversationId);
            localSessions.put(key, deepCopy(session));
            localOwners.put(conversationId, userId);
            localIndex.computeIfAbsent(userId, k -> new LinkedHashMap<>()).put(conversationId, updateTime);
            if (redisUtil != null) {
                try {
                    long ttl = ttlSeconds();
                    if (ttl > 0) {
                        redisUtil.set(sessionKey(userId, conversationId), session.toJSONString(), ttl);
                        redisUtil.set(ownerKey(conversationId), userId, ttl);
                    } else {
                        redisUtil.set(sessionKey(userId, conversationId), session.toJSONString());
                        redisUtil.set(ownerKey(conversationId), userId);
                    }
                    indexSession(userId, conversationId, updateTime);
                } catch (Exception e) {
                    localOnly.add(key);
                    log.warn("[UnifiedChat]写入会话失败，仅保存在内存 userId={} conv={}: {}", userId, conversationId, e.getMessage());
                }
            }
        }
    }

    private void indexSession(String userId, String conversationId, long updateTime) {
        if (redisTemplate == null) {
            return;
        }
        try {
            String indexKey = indexKey(userId);
            redisTemplate.opsForZSet().add(indexKey, conversationId, updateTime);
            long ttl = ttlSeconds();
            if (ttl > 0) {
                redisTemplate.expire(indexKey, ttl, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            log.warn("[UnifiedChat]更新会话索引失败 userId={} conv={}: {}", userId, conversationId, e.getMessage());
        }
    }

    /** 原子读改写：会话不存在时返回 null */
    public JSONObject update(String userId, String conversationId, Consumer<JSONObject> mutator) {
        if (isEmpty(userId) || isEmpty(conversationId) || mutator == null) {
            return null;
        }
        synchronized (lockOf(userId, conversationId)) {
            JSONObject session = get(userId, conversationId);
            if (session == null) {
                return null;
            }
            mutator.accept(session);
            save(userId, session);
            return session;
        }
    }

    /** 追加一条消息到统一会话 */
    public JSONObject addMessage(String userId, String conversationId, JSONObject message) {
        if (message == null) {
            return null;
        }
        return update(userId, conversationId, session -> {
            JSONArray messages = session.getJSONArray("messages");
            if (messages == null) {
                messages = new JSONArray();
                session.put("messages", messages);
            }
            JSONObject copy = deepCopy(message);
            if (isEmpty(copy.getString("id"))) {
                copy.put("id", "m-" + System.currentTimeMillis() + "-" + Long.toString(Math.abs(System.nanoTime()) % 100000, 36));
            }
            if (copy.getLongValue("time") <= 0) {
                copy.put("time", System.currentTimeMillis());
            }
            messages.add(copy);
        });
    }

    /** 当前用户会话列表（按 updateTime 倒序） */
    public List<JSONObject> listByUser(String userId) {
        if (isEmpty(userId)) {
            return Collections.emptyList();
        }
        List<JSONObject> sessions = new ArrayList<>();
        Set<String> ids = new java.util.LinkedHashSet<>();
        if (redisTemplate != null) {
            try {
                Set<Object> members = redisTemplate.opsForZSet().reverseRange(indexKey(userId), 0, -1);
                if (members != null) {
                    for (Object member : members) {
                        String id = normalizeMember(member);
                        if (!isEmpty(id)) {
                            ids.add(id);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[UnifiedChat]读取会话索引失败，降级内存索引 userId={}: {}", userId, e.getMessage());
            }
        }
        if (ids.isEmpty()) {
            Map<String, Long> local = localIndex.get(userId);
            if (local != null) {
                List<Map.Entry<String, Long>> entries = new ArrayList<>(local.entrySet());
                entries.sort((a, b) -> Long.compare(b.getValue() == null ? 0 : b.getValue(), a.getValue() == null ? 0 : a.getValue()));
                for (Map.Entry<String, Long> entry : entries) {
                    ids.add(entry.getKey());
                }
            }
        }
        for (String id : ids) {
            if (isDeleted(userId, id)) {
                continue;
            }
            JSONObject session = get(userId, id);
            if (session != null) {
                sessions.add(session);
            }
        }
        sessions.sort(Comparator.comparingLong((JSONObject s) -> s.getLongValue("updateTime")).reversed());
        return sessions;
    }

    private String normalizeMember(Object member) {
        if (member == null) {
            return null;
        }
        String text = String.valueOf(member).trim();
        if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
            text = text.substring(1, text.length() - 1);
        }
        return text;
    }

    /** 删除会话并从索引移除，同时写入墓碑 */
    public void delete(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return;
        }
        markDeleted(userId, conversationId);
        synchronized (lockOf(userId, conversationId)) {
            localSessions.remove(cacheKey(userId, conversationId));
            localOnly.remove(cacheKey(userId, conversationId));
            Map<String, Long> local = localIndex.get(userId);
            if (local != null) {
                local.remove(conversationId);
            }
            localOwners.remove(conversationId);
            if (redisUtil != null) {
                try {
                    redisUtil.del(sessionKey(userId, conversationId));
                    redisUtil.del(ownerKey(conversationId));
                } catch (Exception e) {
                    log.warn("[UnifiedChat]删除会话失败 userId={} conv={}: {}", userId, conversationId, e.getMessage());
                }
            }
            if (redisTemplate != null) {
                try {
                    redisTemplate.opsForZSet().remove(indexKey(userId), conversationId);
                } catch (Exception e) {
                    log.warn("[UnifiedChat]删除会话索引失败 userId={} conv={}: {}", userId, conversationId, e.getMessage());
                }
            }
        }
    }

    /** 写入删除墓碑 */
    public void markDeleted(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return;
        }
        String cacheKey = deletedKey(userId, conversationId);
        localDeleted.add(cacheKey);
        if (redisUtil != null) {
            try {
                long ttl = ttlSeconds();
                long paintTtl = ttl > 0 ? ttl : 30L * 24L * 3600L;
                redisUtil.set(cacheKey, "1", paintTtl);
            } catch (Exception e) {
                log.warn("[UnifiedChat]写入删除墓碑失败 userId={} conv={}: {}", userId, conversationId, e.getMessage());
            }
        }
    }

    public boolean isDeleted(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return false;
        }
        String key = deletedKey(userId, conversationId);
        if (localDeleted.contains(key)) {
            return true;
        }
        if (redisUtil != null) {
            try {
                if (redisUtil.get(key) != null) {
                    localDeleted.add(key);
                    return true;
                }
            } catch (Exception e) {
                log.warn("[UnifiedChat]读取删除墓碑失败 userId={} conv={}: {}", userId, conversationId, e.getMessage());
            }
        }
        return false;
    }

    // ==================================================== 报告上下文 reportContext

    /** 读取 reportContext（不存在时返回 null） */
    public JSONObject getReportContext(String userId, String conversationId) {
        JSONObject session = get(userId, conversationId);
        return session == null ? null : session.getJSONObject("reportContext");
    }

    /** 读取或创建 reportContext，并保证基本结构 */
    public JSONObject getOrCreateReportContext(String userId, String conversationId, String batchNoParam) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return new JSONObject();
        }
        JSONObject[] holder = new JSONObject[1];
        update(userId, conversationId, session -> {
            JSONObject rc = session.getJSONObject("reportContext");
            if (rc == null) {
                rc = new JSONObject();
                session.put("reportContext", rc);
            }
            if (!isEmpty(batchNoParam) && isEmpty(rc.getString("batchNo"))) {
                rc.put("batchNo", batchNoParam);
            }
            if (isEmpty(rc.getString("batchNo"))) {
                rc.put("batchNo", "B" + System.currentTimeMillis());
            }
            if (rc.getJSONArray("history") == null) {
                rc.put("history", new JSONArray());
            }
            if (!rc.containsKey("cancelled")) {
                rc.put("cancelled", false);
            }
            long runId = session.getLongValue("runId");
            rc.put("runId", runId);
            holder[0] = rc;
        });
        if (holder[0] != null) {
            return holder[0];
        }
        // 会话不存在：创建默认会话
        JSONObject session = getOrCreate(userId, conversationId);
        JSONObject rc = new JSONObject();
        rc.put("batchNo", isEmpty(batchNoParam) ? "B" + System.currentTimeMillis() : batchNoParam);
        rc.put("history", new JSONArray());
        rc.put("cancelled", false);
        session.put("reportContext", rc);
        save(userId, session);
        return rc;
    }

    /** 写回 reportContext（报告会话与通用会话共用同一份 JSON） */
    public void saveReportContext(String userId, String conversationId, JSONObject reportContext) {
        if (isEmpty(userId) || isEmpty(conversationId) || reportContext == null) {
            return;
        }
        JSONObject session = get(userId, conversationId);
        if (session == null) {
            session = newSession(userId, conversationId);
        }
        session.put("reportContext", reportContext);
        JSONObject usage = reportContext.getJSONObject("usage");
        if (usage != null) {
            session.put("usage", usage);
        }
        if (StringUtils.isNotBlank(reportContext.getString("thought"))) {
            session.put("thoughtLevel", reportContext.getString("thought"));
        }
        if (reportContext.containsKey("modelId")) {
            session.put("modelId", StringUtils.defaultString(reportContext.getString("modelId")));
        }
        if (reportContext.containsKey("modelLabel")) {
            session.put("modelLabel", StringUtils.defaultString(reportContext.getString("modelLabel")));
        }
        JSONObject flags = session.getJSONObject("reportFlags");
        if (flags == null) {
            flags = new JSONObject();
            session.put("reportFlags", flags);
        }
        if (!isEmpty(reportContext.getString("batchNo"))) {
            flags.put("hasReport", true);
        }
        if (!isEmpty(reportContext.getString("lybm"))) {
            flags.put("hasReport", true);
        }
        save(userId, session);
    }

    /** 新一轮对话开始：runId+1 并清除 cancelled，同时同步到 reportContext */
    public void beginRun(String userId, String conversationId) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return;
        }
        JSONObject session = getOrCreate(userId, conversationId);
        session.put("runId", session.getLongValue("runId") + 1);
        session.put("cancelled", false);
        JSONObject rc = session.getJSONObject("reportContext");
        if (rc != null) {
            rc.put("runId", session.getLongValue("runId"));
            rc.put("cancelled", false);
        }
        save(userId, session);
    }

    public void setCancelled(String userId, String conversationId, boolean cancelled) {
        if (isEmpty(userId) || isEmpty(conversationId)) {
            return;
        }
        JSONObject session = getOrCreate(userId, conversationId);
        session.put("cancelled", cancelled);
        JSONObject rc = session.getJSONObject("reportContext");
        if (rc != null) {
            rc.put("cancelled", cancelled);
        }
        save(userId, session);
    }

    public boolean isCancelled(String userId, String conversationId) {
        JSONObject session = get(userId, conversationId);
        if (session == null) {
            return false;
        }
        if (Boolean.TRUE.equals(session.getBoolean("cancelled"))) {
            return true;
        }
        JSONObject rc = session.getJSONObject("reportContext");
        return rc != null && Boolean.TRUE.equals(rc.getBoolean("cancelled"));
    }

    // ==================================================== 工具方法

    public static JSONObject parseSession(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            if (raw instanceof JSONObject) {
                return (JSONObject) raw;
            }
            if (raw instanceof Map) {
                return new JSONObject((Map<String, Object>) raw);
            }
            String text = String.valueOf(raw).trim();
            if (text.startsWith("\"") && text.endsWith("\"")) {
                try {
                    Object unwrapped = JSON.parse(text);
                    return parseSession(unwrapped);
                } catch (Exception ignore) {
                }
            }
            return JSON.parseObject(text);
        } catch (Exception e) {
            log.warn("[UnifiedChat]会话 JSON 解析失败: {}", e.getMessage());
            return null;
        }
    }

    public static JSONObject deepCopy(JSONObject source) {
        if (source == null) {
            return null;
        }
        return JSON.parseObject(source.toJSONString());
    }

    /** 与前端 sessionMerge / 服务端 ShReportSessionMessageMerge 一致的稳定消息 id（djb2 + base36） */
    public static String stableMessageId(String role, String content) {
        String s = (role == null ? "" : role) + "\n" + (content == null ? "" : content);
        int h = 5381;
        for (int i = 0; i < s.length(); i++) {
            h = ((h << 5) + h) + s.charAt(i);
        }
        return "m-h" + Long.toString(Integer.toUnsignedLong(h), 36);
    }

    public static boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }

    public long getSessionTtlDays() {
        return sessionTtlDays;
    }
}