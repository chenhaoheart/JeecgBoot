package org.jeecg.modules.airag.router.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 澄清事件中的可点击选项。前端点击后回执 确认路由：code。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ClarifyOption {
    private String code;
    private String label;
    private String routeCode;
    private Map<String, Object> args = new LinkedHashMap<>();
}