package org.jeecg.modules.airag.router.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RoutePreviewOptions;
import org.jeecg.modules.airag.router.model.RoutePreviewResult;
import org.jeecg.modules.airag.router.model.RouteSimulationRequest;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 试路由服务：构造上下文与权限模拟，调用 AgentRouterService.preview。
 * 试路由不执行工具/子智能体/工作流，不写 pendingRoute 与路由日志。
 */
@Slf4j
@Service
public class RouteSimulationService {

    @Autowired
    private AgentRouterService agentRouterService;
    @Autowired(required = false)
    private RoutePermissionProvider permissionProvider;
    @Autowired(required = false)
    private RouterAdminAuthHelper authHelper;

    public RoutePreviewResult simulate(RouteSimulationRequest request) {
        if (request == null || StringUtils.isBlank(request.getMessage())) {
            throw new IllegalArgumentException("请输入要测试的用户消息");
        }
        if (request.getMessage().length() > 1000) {
            throw new IllegalArgumentException("测试消息不能超过 1000 字符");
        }
        RouteContext ctx = new RouteContext();
        ctx.setUserMessage(request.getMessage().trim());
        ctx.setPagePath(StringUtils.trimToNull(request.getPagePath()));
        ctx.setPageContext(request.getPageContext() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(request.getPageContext()));
        ctx.setSessionType(StringUtils.trimToNull(request.getSessionType()));

        RoutePreviewOptions options = new RoutePreviewOptions();
        Map<String, Boolean> layers = request.getLayers();
        if (layers != null) {
            if (layers.containsKey("semantic")) {
                options.setSemantic(Boolean.TRUE.equals(layers.get("semantic")));
            }
            if (layers.containsKey("decision")) {
                options.setDecision(Boolean.TRUE.equals(layers.get("decision")));
            }
            if (layers.containsKey("llm")) {
                options.setLlm(Boolean.TRUE.equals(layers.get("llm")));
            }
        }

        String mode = StringUtils.defaultIfBlank(request.getPermissionMode(), "CURRENT_USER").toUpperCase();
        String simulatedUsername = null;
        if ("ALL".equals(mode)) {
            options.setIgnorePermissions(true);
            ctx.setPermissions(new HashSet<>());
        } else {
            String username;
            if ("USERNAME".equals(mode)) {
                username = StringUtils.trimToNull(request.getUsername());
                if (username == null) {
                    throw new IllegalArgumentException("指定用户权限模拟需要填写用户名");
                }
            } else {
                mode = "CURRENT_USER";
                username = authHelper == null ? null : authHelper.currentUsername();
            }
            simulatedUsername = username;
            Set<String> permissions = new HashSet<>();
            if (permissionProvider != null && StringUtils.isNotBlank(username)) {
                try {
                    Set<String> resolved = permissionProvider.resolvePermissions(username);
                    if (resolved != null) {
                        permissions.addAll(resolved);
                    }
                } catch (Exception e) {
                    log.warn("[AgentRouterAdmin]试路由解析用户权限失败 username={}: {}", username, e.getMessage());
                }
            }
            ctx.setPermissions(permissions);
        }

        RoutePreviewResult result = agentRouterService.preview(ctx, options);
        if ("ALL".equals(mode)) {
            result.getWarnings().add("当前为「全部路由可见」模式，已忽略权限过滤");
        } else if ("USERNAME".equals(mode)) {
            result.getWarnings().add("已按指定用户「" + StringUtils.trimToEmpty(request.getUsername()) + "」的权限模拟过滤");
        } else if (StringUtils.isBlank(simulatedUsername)) {
            result.getWarnings().add("未解析到当前登录用户，按无权限处理");
        }
        return result;
    }
}
