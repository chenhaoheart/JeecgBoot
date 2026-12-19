package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 澄清挂起的待续路由，存 Redis（会话 + 用户维度，带过期时间）。
 */
@Data
public class PendingRoute {
    private String originalMessage;
    private String routeCode;
    private Map<String, Object> args = new LinkedHashMap<>();
    private List<String> missingArgs = new ArrayList<>();
    private List<ClarifyOption> options = new ArrayList<>();
    private long createdAt;
    private long expiresAt;

    public boolean expired(long now) {
        return expiresAt > 0 && now > expiresAt;
    }
}