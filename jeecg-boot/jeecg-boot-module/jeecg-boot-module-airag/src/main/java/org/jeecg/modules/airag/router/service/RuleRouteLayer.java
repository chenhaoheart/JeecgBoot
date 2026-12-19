package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteRule;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 第 1 层：规则路由。只处理确定性协议、显式指令、固定回执与显式 SQL，不做宽泛自然语言关键词猜测。
 * 所有规则来自 ai_agent_route_rule 数据库配置。
 */
@Slf4j
@Component
public class RuleRouteLayer {

    private static final int MAX_PATTERN_LENGTH = 1000;

    @Data
    @AllArgsConstructor
    public static class RuleMatch {
        private AgentRouteRule rule;
        private AgentRoute route;
        private Map<String, Object> args;
    }

    public RuleMatch findMatch(RouteSnapshot snapshot, RouteContext ctx) {
        String message = ctx.getUserMessage() == null ? "" : ctx.getUserMessage().trim();
        if (message.isEmpty()) {
            return null;
        }
        for (AgentRouteRule rule : snapshot.getRules()) {
            if (rule == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(rule.getStatus())) {
                continue;
            }
            AgentRoute route = snapshot.route(rule.getRouteCode());
            if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())) {
                continue;
            }
            if (!contextMatches(rule.getContextCondition(), ctx)) {
                continue;
            }
            Pattern pattern = compileSafely(rule.getPattern());
            if (pattern == null) {
                continue;
            }
            String matchType = StringUtils.defaultIfBlank(rule.getMatchType(), RouteConstants.MATCH_EXACT);
            Matcher matcher = pattern.matcher(message);
            boolean matched;
            if (RouteConstants.MATCH_EXACT.equalsIgnoreCase(matchType)) {
                matched = message.equals(rule.getPattern());
            } else if (RouteConstants.MATCH_PREFIX.equalsIgnoreCase(matchType)) {
                matched = message.startsWith(rule.getPattern());
            } else {
                // regex 与 event 均按正则整串匹配
                matched = matcher.matches();
            }
            if (!matched) {
                continue;
            }
            Map<String, Object> args = extractArgs(rule.getArgExtract(), matcher, message, matchType);
            return new RuleMatch(rule, route, args);
        }
        return null;
    }

    static Pattern compileSafely(String pattern) {
        if (StringUtils.isBlank(pattern)) {
            return null;
        }
        if (pattern.length() > MAX_PATTERN_LENGTH) {
            log.warn("[AgentRouter]规则正则过长已跳过: length={}", pattern.length());
            return null;
        }
        // 简单拒绝明显的嵌套量词（如 (a+)+ / (.*)*），降低灾难性回溯风险
        if (pattern.matches(".*\\([^()]*[+*][^()]*\\)[+*{].*")) {
            log.warn("[AgentRouter]规则正则存在嵌套量词风险已跳过: {}", pattern);
            return null;
        }
        try {
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        } catch (PatternSyntaxException e) {
            log.warn("[AgentRouter]规则正则非法已跳过: {} ({})", pattern, e.getMessage());
            return null;
        }
    }

    private static boolean contextMatches(String conditionJson, RouteContext ctx) {
        if (StringUtils.isBlank(conditionJson)) {
            return true;
        }
        try {
            JSONObject cond = JSON.parseObject(conditionJson);
            if (cond == null || cond.isEmpty()) {
                return true;
            }
            String pagePath = StringUtils.defaultString(ctx.getPagePath());
            if (cond.containsKey("pagePath") && !StringUtils.equals(pagePath, cond.getString("pagePath"))) {
                return false;
            }
            if (cond.containsKey("pagePathPrefix")) {
                String prefix = cond.getString("pagePathPrefix");
                if (StringUtils.isBlank(prefix) || !pagePath.startsWith(prefix)) {
                    return false;
                }
            }
            if (cond.containsKey("pagePaths")) {
                JSONArray paths = cond.getJSONArray("pagePaths");
                if (paths != null && !paths.contains(pagePath)) {
                    return false;
                }
            }
            if (cond.containsKey("sessionType")) {
                String expected = cond.getString("sessionType");
                if (!StringUtils.equals(StringUtils.defaultString(ctx.getSessionType()), expected)) {
                    return false;
                }
            }
            if (cond.containsKey("requiresPendingRoute")) {
                boolean requires = cond.getBooleanValue("requiresPendingRoute");
                if (requires != (ctx.getPendingRoute() != null)) {
                    return false;
                }
            }
            JSONObject pageContext = cond.getJSONObject("pageContext");
            if (pageContext != null) {
                for (String key : pageContext.keySet()) {
                    Object expected = pageContext.get(key);
                    Object actual = ctx.safePageContext().get(key);
                    if (actual == null || expected == null || !String.valueOf(actual).equals(String.valueOf(expected))) {
                        return false;
                    }
                }
            }
            return true;
        } catch (Exception e) {
            log.warn("[AgentRouter]规则 context_condition JSON 非法已忽略: {}", e.getMessage());
            return true;
        }
    }

    private static Map<String, Object> extractArgs(String argExtractJson, Matcher matcher, String message, String matchType) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (StringUtils.isBlank(argExtractJson)) {
            return args;
        }
        try {
            JSONObject obj = JSON.parseObject(argExtractJson);
            if (obj == null) {
                return args;
            }
            for (String key : obj.keySet()) {
                Object raw = obj.get(key);
                if (raw == null) {
                    continue;
                }
                String value = raw.toString();
                Object extracted = resolveValue(value, matcher, message, matchType);
                if (extracted != null && !String.valueOf(extracted).isEmpty()) {
                    args.put(key, extracted);
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]规则 arg_extract JSON 非法: {}", e.getMessage());
        }
        return args;
    }

    private static Object resolveValue(String template, Matcher matcher, String message, String matchType) {
        if (template == null) {
            return null;
        }
        String trimmed = template.trim();
        boolean hasGroups = RouteConstants.MATCH_REGEX.equalsIgnoreCase(matchType)
                || RouteConstants.MATCH_EVENT.equalsIgnoreCase(matchType);
        if ("$0".equals(trimmed)) {
            return hasGroups ? safeGroup(matcher, 0) : message;
        }
        if (trimmed.startsWith("$") && trimmed.length() > 1 && trimmed.substring(1).chars().allMatch(Character::isDigit)) {
            if (!hasGroups) {
                return null;
            }
            try {
                int index = Integer.parseInt(trimmed.substring(1));
                return safeGroup(matcher, index);
            } catch (Exception e) {
                return null;
            }
        }
        if (trimmed.startsWith("${") && trimmed.endsWith("}") && hasGroups) {
            String name = trimmed.substring(2, trimmed.length() - 1);
            try {
                return matcher.group(name);
            } catch (Exception e) {
                return null;
            }
        }
        return template;
    }

    private static String safeGroup(Matcher matcher, int index) {
        try {
            if (index < 0 || index > matcher.groupCount()) {
                return null;
            }
            return matcher.group(index);
        } catch (Exception e) {
            return null;
        }
    }
}