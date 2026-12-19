package org.jeecg.modules.airag.router.service;

import org.jeecg.modules.airag.router.model.PendingRoute;

/**
 * 澄清挂起路由存储抽象（Redis 或内存回退）。
 */
public interface RouterSessionStore {

    PendingRoute getPending(String conversationId, String userId);

    void savePending(String conversationId, String userId, PendingRoute pending, int ttlSeconds);

    void removePending(String conversationId, String userId);
}