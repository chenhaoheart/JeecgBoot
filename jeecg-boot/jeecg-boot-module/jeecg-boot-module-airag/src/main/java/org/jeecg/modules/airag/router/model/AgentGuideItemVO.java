package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 新建对话导航命令项。
 * routeCode + routeArgs 非空时前端走结构化直通路由，否则仅发送 prompt 走自然语言路由。
 */
@Data
public class AgentGuideItemVO implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private String title;
    private String description;
    private String icon;
    private String prompt;
    private String routeCode;
    private Map<String, Object> routeArgs;
    private Integer sortNo;
}