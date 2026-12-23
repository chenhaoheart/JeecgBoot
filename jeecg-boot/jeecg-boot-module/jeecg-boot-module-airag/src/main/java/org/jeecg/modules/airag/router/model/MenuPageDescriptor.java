package org.jeecg.modules.airag.router.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 页面菜单描述：用于页面导航能力统计与选择，仅运营台管理员可见。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MenuPageDescriptor {
    private String name;
    private String url;
}
