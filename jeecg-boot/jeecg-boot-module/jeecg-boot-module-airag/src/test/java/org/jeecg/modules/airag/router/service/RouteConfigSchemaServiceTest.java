package org.jeecg.modules.airag.router.service;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局配置元数据校验：范围、类型、未知键、联动与警告。
 */
class RouteConfigSchemaServiceTest {

    private final RouteConfigSchemaService service = new RouteConfigSchemaService();

    @Test
    void validUpdatesPassWithoutErrors() {
        Map<String, String> current = new LinkedHashMap<>();
        current.put("semantic_high_threshold", "0.82");
        current.put("semantic_mid_threshold", "0.62");
        current.put("semantic_min_candidates", "2");
        current.put("semantic_max_candidates", "5");
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("semantic_high_threshold", "0.85");
        updates.put("semantic_aggregate", "top2_mean");

        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(current, updates);
        assertFalse(result.hasErrors(), () -> String.join(";", result.getErrors()));
    }

    @Test
    void highMustBeGreaterThanMidAndRangesAreChecked() {
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("semantic_high_threshold", "0.5");
        updates.put("semantic_mid_threshold", "0.6");
        updates.put("decision_threshold", "1.5");
        updates.put("pending_ttl_seconds", "0");

        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(new LinkedHashMap<>(), updates);
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("必须大于")));
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("超出范围")));
    }

    @Test
    void unknownKeyAndInvalidJsonArrayAndBooleanAreRejected() {
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("not_exists_key", "1");
        updates.put("agent_guide_tips", "not-json");
        updates.put("semantic_direct_enabled", "yes");

        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(new LinkedHashMap<>(), updates);
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("未知配置项")));
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("JSON 字符串数组")));
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("true 或 false")));
    }

    @Test
    void shadowModeWithDirectEnabledProducesWarning() {
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("semantic_shadow_only", "true");
        updates.put("semantic_direct_enabled", "true");
        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(new LinkedHashMap<>(), updates);
        assertFalse(result.hasErrors());
        assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("影子模式")));
    }

    @Test
    void minCandidatesCannotExceedMaxCandidates() {
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("semantic_min_candidates", "6");
        updates.put("semantic_max_candidates", "5");
        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(new LinkedHashMap<>(), updates);
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("不能大于")));
    }

    @Test
    void valueTooLongIsRejected() {
        Map<String, String> updates = new LinkedHashMap<>();
        updates.put("clarify_default_question", "x".repeat(2001));
        RouteConfigSchemaService.ValidationResult result = service.validateUpdates(new LinkedHashMap<>(), updates);
        assertTrue(result.getErrors().stream().anyMatch(e -> e.contains("长度不能超过")));
    }
}
