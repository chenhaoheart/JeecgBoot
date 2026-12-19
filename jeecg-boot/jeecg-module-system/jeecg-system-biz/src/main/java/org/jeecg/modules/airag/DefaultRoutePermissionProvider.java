package org.jeecg.modules.airag;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.spi.RoutePermissionProvider;
import org.jeecg.modules.system.entity.SysPermission;
import org.jeecg.modules.system.entity.SysUser;
import org.jeecg.modules.system.service.ISysPermissionService;
import org.jeecg.modules.system.service.ISysUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 路由权限适配器实现：复用系统菜单/权限查询，把用户拥有的权限码和菜单 url 返回给路由引擎做候选过滤。
 * 放在 system-biz，airag 模块只依赖接口，避免循环/跨模块直接依赖系统服务实现。
 */
@Slf4j
@Component
@ConditionalOnClass(name = "org.jeecg.modules.airag.router.spi.RoutePermissionProvider")
public class DefaultRoutePermissionProvider implements RoutePermissionProvider {

    @Autowired
    private ISysPermissionService sysPermissionService;

    @Autowired
    private ISysUserService sysUserService;

    @Override
    public Set<String> resolvePermissions(String username) {
        Set<String> result = new HashSet<>();
        if (StringUtils.isBlank(username)) {
            return result;
        }
        try {
            SysUser user = sysUserService.getUserByName(username);
            if (user == null) {
                return result;
            }
            List<SysPermission> permissions = sysPermissionService.queryByUser(user.getId());
            if (permissions != null) {
                for (SysPermission permission : permissions) {
                    if (permission == null) {
                        continue;
                    }
                    if (StringUtils.isNotBlank(permission.getPerms())) {
                        result.add(permission.getPerms().trim());
                    }
                    if (StringUtils.isNotBlank(permission.getUrl())) {
                        result.add(permission.getUrl().trim());
                    }
                }
            }
            Set<String> perms = sysUserService.getUserPermissionsSet(user.getId());
            if (perms != null) {
                result.addAll(perms);
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]解析用户权限失败 username={}: {}", username, e.getMessage());
        }
        return result;
    }
}