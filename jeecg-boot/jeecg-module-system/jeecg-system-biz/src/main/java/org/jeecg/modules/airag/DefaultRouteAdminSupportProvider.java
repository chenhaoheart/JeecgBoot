package org.jeecg.modules.airag;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.model.MenuPageDescriptor;
import org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider;
import org.jeecg.modules.system.entity.SysPermission;
import org.jeecg.modules.system.service.ISysPermissionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 路由运营台只读支撑实现：提供系统菜单/权限码目录与可跳转页面清单。
 * 放在 system-biz，airag 模块仅依赖 SPI，避免跨模块直接依赖系统权限服务实现。
 */
@Slf4j
@Component
@ConditionalOnClass(name = "org.jeecg.modules.airag.router.spi.RouteAdminSupportProvider")
public class DefaultRouteAdminSupportProvider implements RouteAdminSupportProvider {

    @Autowired
    private ISysPermissionService sysPermissionService;

    @Override
    public Set<String> allPermissions() {
        Set<String> result = new LinkedHashSet<>();
        for (SysPermission permission : listAll()) {
            if (permission == null) {
                continue;
            }
            if (StringUtils.isNotBlank(permission.getPerms())) {
                for (String part : permission.getPerms().split(",")) {
                    String code = StringUtils.trimToNull(part);
                    if (code != null) {
                        result.add(code);
                    }
                }
            }
            if (StringUtils.isNotBlank(permission.getUrl())) {
                result.add(permission.getUrl().trim());
            }
        }
        return result;
    }

    @Override
    public List<MenuPageDescriptor> allPageMenus() {
        List<MenuPageDescriptor> pages = new ArrayList<>();
        for (SysPermission menu : listAll()) {
            if (menu == null) {
                continue;
            }
            // 与 GeneralAgentTools.routePages 口径保持一致：可跳转页面菜单，排除按钮、外链、隐藏、停用
            if (menu.getMenuType() == null || menu.getMenuType() == 2 || !menu.isRoute()
                    || menu.isHidden() || menu.isInternalOrExternal()) {
                continue;
            }
            if (menu.getStatus() != null && !"1".equals(menu.getStatus())) {
                continue;
            }
            String url = menu.getUrl();
            if (StringUtils.isBlank(url) || !url.startsWith("/") || url.contains(":")) {
                continue;
            }
            pages.add(new MenuPageDescriptor(menu.getName(), url));
        }
        return pages;
    }

    private List<SysPermission> listAll() {
        try {
            List<SysPermission> list = sysPermissionService.list();
            if (list == null) {
                return new ArrayList<>();
            }
            List<SysPermission> active = new ArrayList<>();
            for (SysPermission permission : list) {
                if (permission != null && (permission.getDelFlag() == null || permission.getDelFlag() == 0)) {
                    active.add(permission);
                }
            }
            return active;
        } catch (Exception e) {
            log.warn("[AgentRouterAdmin]读取菜单权限目录失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }
}
