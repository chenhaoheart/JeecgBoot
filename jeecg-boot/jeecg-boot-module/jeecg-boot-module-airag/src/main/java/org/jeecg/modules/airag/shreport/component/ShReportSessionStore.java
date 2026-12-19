package org.jeecg.modules.airag.shreport.component;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.system.util.JwtUtil;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 山洪报告助手会话上下文：作为统一会话存储（{@link UnifiedChatSessionStore}）的兼容门面。
 * 报告上下文存放在统一会话 JSON 的 reportContext 节点，不再单独维护 shreport:conv 的一套结构；
 * 旧的 shreport:conv:{conversationId} 数据在读取时一次性迁入统一会话，保证升级后历史可继续访问。
 */
@Slf4j
@Component
public class ShReportSessionStore {

    private static final String LEGACY_KEY_PREFIX = "shreport:conv:";

    @Autowired
    private UnifiedChatSessionStore unifiedStore;

    @Autowired(required = false)
    private RedisUtil redisUtil;

    public JSONObject getOrCreate(String conversationId, String batchNoParam) {
        return getOrCreate(resolveUser(conversationId), conversationId, batchNoParam);
    }

    /** 指定用户维度的读取/创建（后台线程拿不到请求上下文时使用） */
    public JSONObject getOrCreate(String userId, String conversationId, String batchNoParam) {
        String user = empty(userId) ? resolveUser(conversationId) : userId;
        if (empty(user) || empty(conversationId)) {
            log.warn("读取山洪报告会话失败：无法识别用户或会话 id conv={}", conversationId);
            return emptyContext(batchNoParam);
        }
        JSONObject ctx = unifiedStore.getOrCreateReportContext(user, conversationId, batchNoParam);
        ensureDefaults(ctx, batchNoParam);
        return ctx;
    }

    public JSONObject get(String conversationId) {
        if (empty(conversationId)) {
            return null;
        }
        String user = resolveUser(conversationId);
        if (empty(user)) {
            return null;
        }
        JSONObject session = unifiedStore.get(user, conversationId);
        if (session != null) {
            JSONObject rc = session.getJSONObject("reportContext");
            if (rc != null && !rc.isEmpty()) {
                ensureDefaults(rc, null);
                return rc;
            }
        }
        JSONObject legacy = loadLegacyContext(conversationId);
        if (legacy != null) {
            ensureDefaults(legacy, null);
            JSONObject target = session == null ? unifiedStore.getOrCreate(user, conversationId) : session;
            target.put("reportContext", legacy);
            unifiedStore.save(user, target);
            return legacy;
        }
        return null;
    }

    public void save(String conversationId, JSONObject ctx) {
        if (empty(conversationId) || ctx == null) {
            return;
        }
        String user = resolveUser(conversationId);
        if (empty(user)) {
            log.warn("写入山洪报告会话失败：无法识别用户 conv={}", conversationId);
            return;
        }
        ensureDefaults(ctx, null);
        unifiedStore.saveReportContext(user, conversationId, ctx);
    }

    public void setCancelled(String conversationId, boolean cancelled) {
        String user = resolveUser(conversationId);
        if (!empty(user)) {
            unifiedStore.setCancelled(user, conversationId, cancelled);
        }
    }

    /** 新一轮对话开始：清掉上一轮的停止标记，避免把新请求直接判停 */
    public void beginRun(String conversationId) {
        String user = resolveUser(conversationId);
        if (empty(user)) {
            return;
        }
        JSONObject ctx = getOrCreate(user, conversationId, null);
        unifiedStore.beginRun(user, conversationId);
        JSONObject session = unifiedStore.get(user, conversationId);
        long runId = session == null ? ctx.getLongValue("runId") : session.getLongValue("runId");
        ctx.put("cancelled", false);
        ctx.put("runId", runId);
        unifiedStore.saveReportContext(user, conversationId, ctx);
    }

    public boolean isCancelled(String conversationId) {
        String user = resolveUser(conversationId);
        if (!empty(user) && unifiedStore.isCancelled(user, conversationId)) {
            return true;
        }
        JSONObject ctx = get(conversationId);
        return ctx != null && Boolean.TRUE.equals(ctx.getBoolean("cancelled"));
    }

    /** 会话已被删除：打上墓碑，之后任何落库/补推都不再把它写回来 */
    public void markSessionDeleted(String userKey, String conversationId) {
        if (empty(conversationId)) {
            return;
        }
        String user = empty(userKey) ? resolveUser(conversationId) : userKey;
        if (!empty(user)) {
            unifiedStore.markDeleted(user, conversationId);
        }
    }

    /** 是否已被删除 */
    public boolean isSessionDeleted(String userKey, String conversationId) {
        if (empty(conversationId)) {
            return false;
        }
        String user = empty(userKey) ? resolveUser(conversationId) : userKey;
        return !empty(user) && unifiedStore.isDeleted(user, conversationId);
    }

    /** 按会话解析归属用户：统一会话 owner 优先，其次当前请求登录用户 / sessionId */
    public String resolveUser(String conversationId) {
        if (!empty(conversationId)) {
            String owner = unifiedStore.ownerOf(conversationId);
            if (!empty(owner)) {
                return owner;
            }
        }
        try {
            String username = JwtUtil.getUserNameByToken(SpringContextUtils.getHttpServletRequest());
            if (!empty(username)) {
                return username;
            }
        } catch (Exception ignore) {
        }
        try {
            String sessionId = SpringContextUtils.getHttpServletRequest().getSession().getId();
            if (!empty(sessionId)) {
                return sessionId;
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    private JSONObject loadLegacyContext(String conversationId) {
        if (redisUtil == null) {
            return null;
        }
        try {
            Object raw = redisUtil.get(LEGACY_KEY_PREFIX + conversationId);
            if (raw == null) {
                return null;
            }
            if (raw instanceof JSONObject) {
                return (JSONObject) raw;
            }
            if (raw instanceof Map) {
                return new JSONObject((Map<String, Object>) raw);
            }
            return JSON.parseObject(String.valueOf(raw));
        } catch (Exception e) {
            log.warn("读取旧山洪报告会话失败 conv={}: {}", conversationId, e.getMessage());
            return null;
        }
    }

    private static JSONObject emptyContext(String batchNoParam) {
        JSONObject ctx = new JSONObject();
        ctx.put("batchNo", empty(batchNoParam) ? "B" + System.currentTimeMillis() : batchNoParam);
        ctx.put("history", new JSONArray());
        ctx.put("cancelled", false);
        return ctx;
    }

    private static void ensureDefaults(JSONObject ctx, String batchNoParam) {
        if (ctx == null) {
            return;
        }
        if (!empty(batchNoParam) && empty(ctx.getString("batchNo"))) {
            ctx.put("batchNo", batchNoParam);
        }
        if (empty(ctx.getString("batchNo"))) {
            ctx.put("batchNo", "B" + System.currentTimeMillis());
        }
        if (ctx.getJSONArray("history") == null) {
            ctx.put("history", new JSONArray());
        }
        if (!ctx.containsKey("cancelled")) {
            ctx.put("cancelled", false);
        }
    }

    private static boolean empty(String s) {
        return s == null || s.isEmpty();
    }
}