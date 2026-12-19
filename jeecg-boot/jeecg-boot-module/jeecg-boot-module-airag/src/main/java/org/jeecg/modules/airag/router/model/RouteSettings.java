package org.jeecg.modules.airag.router.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局路由配置读取器（ai_agent_route_config）。阈值/开关/文案均来自数据库，缺失返回 null 由各层自行降级。
 */
public class RouteSettings {

    private final Map<String, String> values;

    public RouteSettings() {
        this(new LinkedHashMap<>());
    }

    public RouteSettings(Map<String, String> values) {
        this.values = values == null ? new LinkedHashMap<>() : new LinkedHashMap<>(values);
    }

    public String getString(String key) {
        return values.get(key);
    }

    public String getString(String key, String fallback) {
        String value = values.get(key);
        return value == null ? fallback : value;
    }

    public Double getDouble(String key) {
        String value = values.get(key);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    public Integer getInt(String key) {
        String value = values.get(key);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    public boolean getBoolean(String key, boolean fallback) {
        String value = values.get(key);
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim());
    }

    public Map<String, String> asMap() {
        return values;
    }
}