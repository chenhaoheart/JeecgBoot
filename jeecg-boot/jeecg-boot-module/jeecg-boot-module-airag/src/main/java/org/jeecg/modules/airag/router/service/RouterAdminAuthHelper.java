package org.jeecg.modules.airag.router.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.common.system.api.ISysBaseAPI;
import org.jeecg.common.system.util.JwtUtil;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.common.util.TokenUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 路由运营台当前登录用户解析（与 AgentGuideService 使用同一套 token 校验逻辑）。
 */
@Slf4j
@Component
public class RouterAdminAuthHelper {

    @Autowired(required = false)
    private ISysBaseAPI sysBaseApi;

    @Autowired(required = false)
    private RedisUtil redisUtil;

    public String currentUsername() {
        try {
            String token = TokenUtils.getTokenByRequest();
            if (StringUtils.isBlank(token)) {
                HttpServletRequest request = SpringContextUtils.getHttpServletRequest();
                if (request != null) {
                    token = TokenUtils.getTokenByRequest(request);
                }
            }
            if (StringUtils.isBlank(token)) {
                return null;
            }
            if (sysBaseApi == null || redisUtil == null || !TokenUtils.verifyToken(token, sysBaseApi, redisUtil)) {
                return null;
            }
            return JwtUtil.getUsername(token);
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]解析当前登录用户失败: {}", e.getMessage());
            return null;
        }
    }
}
