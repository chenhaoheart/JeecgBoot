package org.jeecg.modules.airag.router.spi;

import org.jeecg.modules.airag.router.model.MenuPageDescriptor;

import java.util.List;
import java.util.Set;

/**
 * 路由运营台只读支撑 SPI：由 system-biz 实现，提供菜单/权限码目录与可跳转页面清单。
 * 用于运营台表单选择器、required_permission 校验与页面导航能力统计。
 */
public interface RouteAdminSupportProvider {

    /** 系统全部权限码与菜单 url（去重） */
    Set<String> allPermissions();

    /** 全部可跳转页面菜单（名称 + 路径），与 open_page 的页面口径一致 */
    List<MenuPageDescriptor> allPageMenus();
}
