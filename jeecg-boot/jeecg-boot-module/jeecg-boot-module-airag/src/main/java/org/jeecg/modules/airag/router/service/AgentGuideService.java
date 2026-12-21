package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.common.system.api.ISysBaseAPI;
import org.jeecg.common.system.util.JwtUtil;
import org.jeecg.common.util.RedisUtil;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.common.util.TokenUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentGuideItem;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.mapper.AgentGuideItemMapper;
import org.jeecg.modules.airag.router.model.AgentGuideGroupVO;
import org.jeecg.modules.airag.router.model.AgentGuideItemVO;
import org.jeecg.modules.airag.router.model.AgentGuideVO;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通用智能体新建对话导航服务。
 * 每次请求实时读取数据库配置与路由快照，按路由启用状态与当前用户权限过滤后按分组返回；
 * 配置表/路由异常时降级为空导航，不影响前端对话主流程。
 */
@Slf4j
@Service
public class AgentGuideService {

    @Autowired(required = false)
    private AgentGuideItemMapper guideItemMapper;
    @Autowired(required = false)
    private RouteRegistry routeRegistry;
    @Autowired(required = false)
    private RoutePermissionProvider permissionProvider;
    @Autowired(required = false)
    private AgentRouterService agentRouterService;
    @Autowired(required = false)
    private ISysBaseAPI sysBaseApi;
    @Autowired(required = false)
    private RedisUtil redisUtil;

    /**
     * 构建当前登录用户的导航（接口入口）。
     */
    public AgentGuideVO buildGuide() {
        return buildGuide(resolveCurrentUsername());
    }

    /**
     * 按指定用户名构建导航（便于单测与复用）。
     *
     * @param username 登录用户名，空/未登录按无权限处理
     */
    public AgentGuideVO buildGuide(String username) {
        try {
            if (routeRegistry == null || guideItemMapper == null) {
                return AgentGuideVO.disabled();
            }
            RouteSnapshot snapshot = routeRegistry.load();
            if (snapshot == null) {
                snapshot = new RouteSnapshot();
            }
            RouteSettings settings = snapshot.getSettings() == null ? new RouteSettings() : snapshot.getSettings();
            if (!settings.getBoolean(RouteConstants.CFG_GUIDE_ENABLED, true)) {
                return AgentGuideVO.disabled();
            }

            List<AgentGuideItem> items = guideItemMapper.selectList(new LambdaQueryWrapper<AgentGuideItem>()
                    .eq(AgentGuideItem::getStatus, RouteConstants.STATUS_ENABLE)
                    .orderByAsc(AgentGuideItem::getGroupSort)
                    .orderByAsc(AgentGuideItem::getGroupCode)
                    .orderByAsc(AgentGuideItem::getSortNo)
                    .orderByAsc(AgentGuideItem::getId));

            Set<String> permissions = resolvePermissions(username);
            List<AgentGuideItem> sorted = filterAndSort(items);

            Map<String, AgentGuideGroupVO> groupMap = new LinkedHashMap<>();
            for (AgentGuideItem item : sorted) {
                if (!isVisible(item, snapshot, permissions)) {
                    continue;
                }
                AgentGuideGroupVO group = groupMap.get(item.getGroupCode());
                if (group == null) {
                    group = new AgentGuideGroupVO();
                    group.setCode(item.getGroupCode());
                    group.setTitle(StringUtils.defaultString(item.getGroupTitle()));
                    group.setDescription(item.getGroupDesc());
                    group.setIcon(item.getGroupIcon());
                    group.setSortNo(item.getGroupSort());
                    groupMap.put(item.getGroupCode(), group);
                }
                group.getItems().add(toItemVO(item));
            }

            List<AgentGuideGroupVO> groups = new ArrayList<>(groupMap.values());
            groups.removeIf(group -> group.getItems() == null || group.getItems().isEmpty());
            groups.sort(Comparator
                    .comparingInt((AgentGuideGroupVO group) -> group.getSortNo() == null ? 0 : group.getSortNo())
                    .thenComparing(group -> StringUtils.defaultString(group.getCode())));

            AgentGuideVO vo = new AgentGuideVO();
            vo.setEnabled(true);
            vo.setTitle(StringUtils.defaultString(settings.getString(RouteConstants.CFG_GUIDE_TITLE, "")));
            vo.setSubtitle(StringUtils.defaultString(settings.getString(RouteConstants.CFG_GUIDE_SUBTITLE, "")));
            vo.setTips(parseTips(settings.getString(RouteConstants.CFG_GUIDE_TIPS)));
            vo.setGroups(groups);
            return vo;
        } catch (Exception e) {
            log.warn("[AgentGuide]构建新建对话导航失败，已降级为空导航: {}", e.getMessage());
            return AgentGuideVO.disabled();
        }
    }

    /**
     * 过滤禁用项并按 group_sort/group_code/sort_no/id 排序（防御性，避免配置乱序）。
     */
    private List<AgentGuideItem> filterAndSort(List<AgentGuideItem> items) {
        List<AgentGuideItem> sorted = new ArrayList<>();
        if (items != null) {
            for (AgentGuideItem item : items) {
                if (item == null || StringUtils.isBlank(item.getGroupCode()) || StringUtils.isBlank(item.getTitle())) {
                    continue;
                }
                if (StringUtils.isNotBlank(item.getStatus())
                        && !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(item.getStatus().trim())) {
                    continue;
                }
                sorted.add(item);
            }
        }
        sorted.sort(Comparator
                .comparingInt((AgentGuideItem item) -> item.getGroupSort() == null ? 0 : item.getGroupSort())
                .thenComparing(item -> StringUtils.defaultString(item.getGroupCode()))
                .thenComparingInt(item -> item.getSortNo() == null ? 0 : item.getSortNo())
                .thenComparing(item -> StringUtils.defaultString(item.getId())));
        return sorted;
    }

    /**
     * 可见性过滤：route_code 对应路由必须启用；权限为空则继承路由 required_permission，非空则校验该权限。
     */
    private boolean isVisible(AgentGuideItem item, RouteSnapshot snapshot, Set<String> permissions) {
        String routeCode = StringUtils.trimToNull(item.getRouteCode());
        if (routeCode != null) {
            AgentRoute route = snapshot.route(routeCode);
            if (route == null
                    || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(StringUtils.trimToEmpty(route.getStatus()))) {
                return false;
            }
            if (StringUtils.isBlank(item.getRequiredPermission()) && !isRouteAllowed(route, permissions)) {
                return false;
            }
        }
        if (StringUtils.isNotBlank(item.getRequiredPermission())) {
            return matchesPermission(item.getRequiredPermission(), permissions);
        }
        return true;
    }

    private boolean isRouteAllowed(AgentRoute route, Set<String> permissions) {
        if (agentRouterService != null) {
            return agentRouterService.isAllowed(route, permissions);
        }
        return matchesPermission(route == null ? null : route.getRequiredPermission(), permissions);
    }

    /**
     * 与 AgentRouterService.isAllowed 一致的 OR 权限匹配规则：支持 , 或 | 分隔多个权限码/菜单 url。
     */
    static boolean matchesPermission(String requiredPermission, Set<String> permissions) {
        if (StringUtils.isBlank(requiredPermission)) {
            return true;
        }
        if (permissions == null || permissions.isEmpty()) {
            return false;
        }
        for (String part : requiredPermission.split("[,|]")) {
            String permission = part == null ? "" : part.trim();
            if (!permission.isEmpty() && permissions.contains(permission)) {
                return true;
            }
        }
        return false;
    }

    private Set<String> resolvePermissions(String username) {
        Set<String> resolved = new LinkedHashSet<>();
        if (permissionProvider != null && StringUtils.isNotBlank(username)) {
            try {
                Set<String> permissions = permissionProvider.resolvePermissions(username);
                if (permissions != null) {
                    resolved.addAll(permissions);
                }
            } catch (Exception e) {
                log.warn("[AgentGuide]解析用户导航权限失败: {}", e.getMessage());
            }
        }
        return resolved;
    }

    private AgentGuideItemVO toItemVO(AgentGuideItem item) {
        AgentGuideItemVO vo = new AgentGuideItemVO();
        vo.setId(item.getId());
        vo.setTitle(item.getTitle());
        vo.setDescription(item.getDescription());
        vo.setIcon(item.getIcon());
        vo.setPrompt(item.getPrompt());
        vo.setRouteCode(StringUtils.trimToNull(item.getRouteCode()));
        vo.setRouteArgs(parseRouteArgs(item));
        vo.setSortNo(item.getSortNo());
        return vo;
    }

    /**
     * 解析 route_args：为空返回 null；非法 JSON 记 warn 并降级为 null（前端退回纯 prompt 发送）。
     */
    private Map<String, Object> parseRouteArgs(AgentGuideItem item) {
        String raw = item.getRouteArgs();
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        try {
            JSONObject obj = JSON.parseObject(raw);
            return obj == null ? null : new LinkedHashMap<>(obj);
        } catch (Exception e) {
            log.warn("[AgentGuide]导航项 route_args 非法 JSON，已降级为仅发送 prompt: id={}, error={}",
                    item.getId(), e.getMessage());
            return null;
        }
    }

    /**
     * 解析 tips JSON 数组；解析失败返回空列表并记 warn。
     */
    static List<String> parseTips(String raw) {
        List<String> tips = new ArrayList<>();
        if (StringUtils.isBlank(raw)) {
            return tips;
        }
        try {
            JSONArray array = JSON.parseArray(raw);
            if (array != null) {
                for (Object element : array) {
                    if (element == null) {
                        continue;
                    }
                    String text = element instanceof String ? (String) element : String.valueOf(element);
                    if (StringUtils.isNotBlank(text)) {
                        tips.add(text.trim());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[AgentGuide]agent_guide_tips 不是合法 JSON 数组，已忽略: {}", e.getMessage());
        }
        return tips;
    }

    /**
     * 解析当前登录用户名（token 校验逻辑与 AiragChatServiceImpl 一致）；无法获取/校验失败返回 null。
     */
    private String resolveCurrentUsername() {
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
            log.warn("[AgentGuide]解析当前登录用户失败，按无权限处理: {}", e.getMessage());
            return null;
        }
    }
}