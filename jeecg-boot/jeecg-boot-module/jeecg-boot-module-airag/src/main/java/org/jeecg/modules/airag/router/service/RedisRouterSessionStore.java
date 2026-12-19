package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.model.PendingRoute;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 澄清挂起路由存储：优先 Redis，异常时本机内存回退（保证单实例可用）。
 */
@Slf4j
@Component
public class RedisRouterSessionStore implements RouterSessionStore {

    private static final String KEY_PREFIX = "airag:router:pending:";

    @Autowired(required = false)
    private RedisTemplate<String, Object> redisTemplate;

    private final Map<String, PendingRoute> localFallback = new ConcurrentHashMap<>();

    private String key(String conversationId, String userId) {
        return KEY_PREFIX + (StringUtils.defaultString(userId, "anonymous")) + ":" + StringUtils.defaultString(conversationId, "");
    }

    @Override
    public PendingRoute getPending(String conversationId, String userId) {
        if (StringUtils.isBlank(conversationId)) {
            return null;
        }
        String key = key(conversationId, userId);
        if (redisTemplate != null) {
            try {
                Object raw = redisTemplate.opsForValue().get(key);
                if (raw instanceof PendingRoute pending) {
                    return pending;
                }
                if (raw != null) {
                    return JSON.parseObject(raw.toString(), PendingRoute.class);
                }
                return null;
            } catch (Exception e) {
                log.warn("[AgentRouter]读取 Redis pendingRoute 失败，回退本机缓存: {}", e.getMessage());
            }
        }
        PendingRoute pending = localFallback.get(key);
        if (pending != null && pending.expired(System.currentTimeMillis())) {
            localFallback.remove(key);
            return null;
        }
        return pending;
    }

    @Override
    public void savePending(String conversationId, String userId, PendingRoute pending, int ttlSeconds) {
        if (StringUtils.isBlank(conversationId) || pending == null) {
            return;
        }
        String key = key(conversationId, userId);
        String json = JSON.toJSONString(pending);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, json, ttlSeconds, TimeUnit.SECONDS);
                return;
            } catch (Exception e) {
                log.warn("[AgentRouter]写入 Redis pendingRoute 失败，回退本机缓存: {}", e.getMessage());
            }
        }
        localFallback.put(key, pending);
    }

    @Override
    public void removePending(String conversationId, String userId) {
        if (StringUtils.isBlank(conversationId)) {
            return;
        }
        String key = key(conversationId, userId);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (Exception e) {
                log.warn("[AgentRouter]删除 Redis pendingRoute 失败: {}", e.getMessage());
            }
        }
        localFallback.remove(key);
    }
}