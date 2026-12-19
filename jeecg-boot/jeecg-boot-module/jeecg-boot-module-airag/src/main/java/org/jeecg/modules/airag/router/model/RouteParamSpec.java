package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 路由参数定义，对应 ai_agent_route.param_schema 中的一项。
 * 例如：{"keyword":{"type":"string","required":true,"description":"页面名称"}}
 */
@Data
public class RouteParamSpec {
    private String name;
    /** string / integer / number / boolean */
    private String type = "string";
    private boolean required;
    private String description;
    private List<String> enumValues = new ArrayList<>();
    /** 缺省时从 pageContext 的哪个字段补全 */
    private String fromContext;
    /** 缺省时从上下文自动填充：userMessage 等 */
    private String defaultFrom;
    /** 缺省默认值（仅当未显式传入时使用） */
    private Object defaultValue;
}