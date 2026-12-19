package org.jeecg.modules.airag.router.spi;

import java.util.Set;

/**
 * 路由权限解析适配器。
 * 路由引擎位于 airag 模块，不直接依赖 system-biz 的 ISysPermissionService；
 * 由 system-biz 提供实现，返回用户拥有的权限码与菜单 url 集合。
 */
public interface RoutePermissionProvider {

    /**
     * 解析用户拥有的权限码与菜单 url（均放入集合）。
     *
     * @param username 登录用户名
     * @return 权限集合；未登录/用户不存在时返回空集合
     */
    Set<String> resolvePermissions(String username);
}