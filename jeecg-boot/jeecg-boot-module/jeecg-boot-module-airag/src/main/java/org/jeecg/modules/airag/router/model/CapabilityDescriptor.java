package org.jeecg.modules.airag.router.model;

import lombok.Data;

/**
 * 只读工具能力描述：供路由运营台能力台账展示，不执行工具、不依赖登录用户上下文。
 */
@Data
public class CapabilityDescriptor {
    private String name;
    private String description;
    /** 参数 schema JSON 字符串（由 ToolSpecification.parameters 序列化，失败时为空） */
    private String parametersSchema;
    /** 注册来源：如 JeecgBizToolsProvider / GeneralAgentTools */
    private String source;
    /** 授权条件说明：权限码、菜单 URL 或按用户菜单动态过滤 */
    private String authDescription;
    /** 是否为通用智能体工具（open_page / 报告 / 资料） */
    private boolean generalAgentTool;
}
