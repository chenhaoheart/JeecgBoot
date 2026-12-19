package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 路由参数补全与校验：按路由 param_schema（数据库配置）补全上下文默认值、类型转换、枚举与必填校验。
 */
@Component
public class RouteParamValidator {

    @Data
    public static class Result {
        private Map<String, Object> args = new LinkedHashMap<>();
        private List<String> missingArgs = new ArrayList<>();
        private boolean valid;
    }

    public Result validate(AgentRoute route, RouteContext ctx, Map<String, Object> rawArgs, RouteSnapshot snapshot) {
        Result result = new Result();
        List<RouteParamSpec> specs = snapshot.getParamSchemas().getOrDefault(route.getCode(), new ArrayList<>());
        Map<String, Object> input = rawArgs == null ? new LinkedHashMap<>() : new LinkedHashMap<>(rawArgs);
        Map<String, Object> out = new LinkedHashMap<>();

        if (specs.isEmpty()) {
            // 无参数定义的路由不接受任意参数，避免把未校验参数传给下游
            result.setArgs(out);
            result.setValid(true);
            return result;
        }

        for (RouteParamSpec spec : specs) {
            Object value = input.get(spec.getName());
            if (isBlank(value)) {
                value = fillDefault(spec, ctx);
            }
            if (isBlank(value)) {
                if (spec.isRequired()) {
                    result.getMissingArgs().add(spec.getName());
                }
                continue;
            }
            Object converted = convert(spec, value);
            if (converted == null) {
                result.getMissingArgs().add(spec.getName());
                continue;
            }
            out.put(spec.getName(), converted);
        }
        result.setArgs(out);
        result.setValid(result.getMissingArgs().isEmpty());
        return result;
    }

    private Object fillDefault(RouteParamSpec spec, RouteContext ctx) {
        String key = spec.getName();
        if (StringUtils.isNotBlank(spec.getDefaultFrom())) {
            String from = spec.getDefaultFrom().trim();
            if ("userMessage".equals(from)) {
                return ctx.getUserMessage();
            }
            if ("pagePath".equals(from)) {
                return ctx.getPagePath();
            }
            if (from.startsWith("pageContext.")) {
                Object v = ctx.safePageContext().get(from.substring("pageContext.".length()));
                if (!isBlank(v)) {
                    return v;
                }
            }
        }
        if (StringUtils.isNotBlank(spec.getFromContext())) {
            Object v = ctx.safePageContext().get(spec.getFromContext());
            if (!isBlank(v)) {
                return v;
            }
        }
        if (spec.getDefaultValue() != null) {
            return spec.getDefaultValue();
        }
        // 兼容直接按参数名从 pageContext 取值
        Object byName = ctx.safePageContext().get(key);
        return byName;
    }

    private Object convert(RouteParamSpec spec, Object value) {
        String type = StringUtils.defaultIfBlank(spec.getType(), "string").toLowerCase();
        Object converted;
        switch (type) {
            case "integer":
            case "int":
            case "long": {
                try {
                    if (value instanceof Number number) {
                        converted = number.intValue();
                    } else {
                        String s = value.toString().trim();
                        if (s.isEmpty()) {
                            return null;
                        }
                        converted = Integer.parseInt(s);
                    }
                } catch (Exception e) {
                    return null;
                }
                break;
            }
            case "number":
            case "double":
            case "float": {
                try {
                    if (value instanceof Number number) {
                        converted = number.doubleValue();
                    } else {
                        String s = value.toString().trim();
                        if (s.isEmpty()) {
                            return null;
                        }
                        converted = Double.parseDouble(s);
                    }
                } catch (Exception e) {
                    return null;
                }
                break;
            }
            case "boolean":
            case "bool": {
                if (value instanceof Boolean b) {
                    converted = b;
                } else {
                    String s = value.toString().trim();
                    if ("true".equalsIgnoreCase(s) || "1".equals(s)) {
                        converted = true;
                    } else if ("false".equalsIgnoreCase(s) || "0".equals(s)) {
                        converted = false;
                    } else {
                        return null;
                    }
                }
                break;
            }
            default: {
                if (value instanceof java.util.Collection<?> || value instanceof java.util.Map<?, ?>) {
                    converted = JSON.toJSONString(value);
                } else {
                    converted = value.toString();
                }
                if (converted instanceof String s && s.isEmpty()) {
                    return null;
                }
            }
        }
        // 枚举校验；忽略大小写匹配到配置的规范值
        if (!spec.getEnumValues().isEmpty() && converted != null) {
            String text = String.valueOf(converted);
            String matched = null;
            for (String allowed : spec.getEnumValues()) {
                if (allowed.equals(text)) {
                    matched = allowed;
                    break;
                }
                if (allowed.equalsIgnoreCase(text)) {
                    matched = allowed;
                }
            }
            if (matched == null) {
                return null;
            }
            converted = matched;
        }
        return converted;
    }

    private static boolean isBlank(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String s) {
            return s.trim().isEmpty();
        }
        return false;
    }
}