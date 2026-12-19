package org.jeecg.modules.airag.router.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.model.ClarifyOption;
import org.jeecg.modules.airag.router.model.PendingRoute;
import org.jeecg.modules.airag.router.model.RouteClarify;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteParamSpec;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 澄清与 pendingRoute 管理：生成澄清文案/选项、存取挂起路由、识别用户回执或补参。
 */
@Slf4j
@Service
public class ClarifyService {

    @Autowired
    private RouterSessionStore sessionStore;

    public PendingRoute loadPending(RouteContext ctx, RouteSnapshot snapshot) {
        if (ctx == null || StringUtils.isBlank(ctx.getConversationId())) {
            return null;
        }
        PendingRoute pending = ctx.getPendingRoute();
        if (pending == null) {
            pending = sessionStore.getPending(ctx.getConversationId(), ctx.getUserId());
        }
        if (pending != null && pending.expired(System.currentTimeMillis())) {
            sessionStore.removePending(ctx.getConversationId(), ctx.getUserId());
            return null;
        }
        return pending;
    }

    public void savePendingFromDecision(RouteDecision decision, RouteContext ctx, RouteSnapshot snapshot) {
        if (decision == null || ctx == null || StringUtils.isBlank(ctx.getConversationId())) {
            return;
        }
        Integer ttl = snapshot.getSettings().getInt(RouteConstants.CFG_PENDING_TTL);
        if (ttl == null || ttl <= 0) {
            log.warn("[AgentRouter]未配置 pending_ttl_seconds，跳过 pendingRoute 保存");
            return;
        }
        PendingRoute pending = new PendingRoute();
        pending.setOriginalMessage(ctx.getUserMessage());
        pending.setRouteCode(decision.getRouteCode());
        pending.setArgs(decision.getArgs() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(decision.getArgs()));
        pending.setMissingArgs(decision.getMissingArgs() == null ? new ArrayList<>() : new ArrayList<>(decision.getMissingArgs()));
        if (decision.getClarify() != null && decision.getClarify().getOptions() != null) {
            pending.setOptions(new ArrayList<>(decision.getClarify().getOptions()));
        }
        long now = System.currentTimeMillis();
        pending.setCreatedAt(now);
        pending.setExpiresAt(now + ttl * 1000L);
        sessionStore.savePending(ctx.getConversationId(), ctx.getUserId(), pending, ttl);
        ctx.setPendingRoute(pending);
    }

    public void clearPending(RouteContext ctx) {
        if (ctx == null || StringUtils.isBlank(ctx.getConversationId())) {
            return;
        }
        sessionStore.removePending(ctx.getConversationId(), ctx.getUserId());
        ctx.setPendingRoute(null);
    }

    public void removePending(String conversationId, String userId) {
        sessionStore.removePending(conversationId, userId);
    }

    public RouteClarify buildNoPermissionClarify(AgentRoute route, RouteSettings settings) {
        String template = settings.getString(RouteConstants.CFG_NO_PERMISSION_TEMPLATE);
        String question;
        if (StringUtils.isNotBlank(template)) {
            question = template.replace("{route}", StringUtils.defaultString(route == null ? null : route.getName(), ""));
        } else {
            question = StringUtils.defaultString(route == null ? null : route.getName(), "");
        }
        return new RouteClarify(question, new ArrayList<>());
    }

    public RouteClarify buildMissingArgClarify(AgentRoute route, List<String> missingArgs, RouteSnapshot snapshot, RouteSettings settings) {
        String template = settings.getString(RouteConstants.CFG_MISSING_ARG_TEMPLATE);
        List<RouteParamSpec> specs = snapshot.getParamSchemas().getOrDefault(route.getCode(), new ArrayList<>());
        StringBuilder question = new StringBuilder();
        for (String arg : missingArgs) {
            String description = null;
            for (RouteParamSpec spec : specs) {
                if (spec.getName().equals(arg)) {
                    description = spec.getDescription();
                    break;
                }
            }
            String part;
            if (StringUtils.isNotBlank(template)) {
                part = template.replace("{param}", arg)
                        .replace("{description}", StringUtils.defaultString(description, arg));
            } else {
                part = StringUtils.defaultIfBlank(description, arg);
            }
            if (question.length() > 0) {
                question.append(' ');
            }
            question.append(part);
        }
        return new RouteClarify(question.toString(), new ArrayList<>());
    }

    public RouteClarify buildDefaultClarify(List<ClarifyOption> options, RouteSettings settings) {
        String question = settings.getString(RouteConstants.CFG_DEFAULT_QUESTION);
        return new RouteClarify(StringUtils.defaultString(question), options == null ? new ArrayList<>() : options);
    }

    public List<ClarifyOption> optionsFromRoutes(List<AgentRoute> routes, RouteSettings settings) {
        int max = maxOptions(settings);
        List<ClarifyOption> options = new ArrayList<>();
        if (routes == null) {
            return options;
        }
        int index = 1;
        for (AgentRoute route : routes) {
            if (route == null || options.size() >= max) {
                break;
            }
            options.add(new ClarifyOption("opt" + index++, route.getName(), route.getCode(), new LinkedHashMap<>()));
        }
        return options;
    }

    public int maxOptions(RouteSettings settings) {
        Integer max = settings.getInt(RouteConstants.CFG_MAX_CLARIFY_OPTIONS);
        return max == null || max < 1 ? 0 : max;
    }

    /** 规范化澄清选项：补全缺失 code，超过上限截断，过滤空选项 */
    public List<ClarifyOption> normalizeOptions(List<ClarifyOption> raw, RouteSettings settings) {
        int max = maxOptions(settings);
        List<ClarifyOption> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        int index = 1;
        for (ClarifyOption option : raw) {
            if (option == null || out.size() >= max) {
                continue;
            }
            if (StringUtils.isBlank(option.getCode())) {
                option.setCode("opt" + index);
            }
            if (StringUtils.isBlank(option.getLabel())) {
                option.setLabel(StringUtils.defaultString(option.getRouteCode(), option.getCode()));
            }
            if (option.getArgs() == null) {
                option.setArgs(new LinkedHashMap<>());
            }
            out.add(option);
            index++;
        }
        return out;
    }

    /**
     * 识别用户消息是否命中 pendingRoute 的某个选项（回执前缀+code、code/label、1 起始序号）。
     */
    public ClarifyOption findOption(PendingRoute pending, String message, RouteSettings settings) {
        if (pending == null || pending.getOptions() == null || pending.getOptions().isEmpty() || StringUtils.isBlank(message)) {
            return null;
        }
        String text = message.trim();
        String prefix = settings.getString(RouteConstants.CFG_RECEIPT_PREFIX);
        String code = null;
        if (StringUtils.isNotBlank(prefix) && text.startsWith(prefix)) {
            code = text.substring(prefix.length()).trim();
            // 回执可能带额外参数，取第一段
            int sep = indexOfAny(code, '|', '｜', '\n', ' ');
            if (sep > 0) {
                code = code.substring(0, sep).trim();
            }
        }
        for (ClarifyOption option : pending.getOptions()) {
            if (option == null) {
                continue;
            }
            if (code != null && !code.isEmpty() && (code.equals(option.getCode()) || code.equals(option.getRouteCode()))) {
                return option;
            }
        }
        for (ClarifyOption option : pending.getOptions()) {
            if (option == null) {
                continue;
            }
            if (text.equals(option.getCode()) || text.equals(option.getLabel())) {
                return option;
            }
        }
        // 允许用户回复 1/2/3 序号
        if (text.length() <= 2) {
            try {
                int index = Integer.parseInt(text);
                if (index >= 1 && index <= pending.getOptions().size()) {
                    return pending.getOptions().get(index - 1);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    public boolean isReceiptMessage(String message, RouteSettings settings) {
        String prefix = settings.getString(RouteConstants.CFG_RECEIPT_PREFIX);
        return StringUtils.isNotBlank(prefix) && message != null && message.trim().startsWith(prefix);
    }

    /** 从回执文本提取 code（无 pendingRoute 时直接解析 routeCode 快捷指令） */
    public String extractReceiptCode(String message, RouteSettings settings) {
        String prefix = settings.getString(RouteConstants.CFG_RECEIPT_PREFIX);
        if (StringUtils.isBlank(prefix) || message == null) {
            return null;
        }
        String text = message.trim();
        if (!text.startsWith(prefix)) {
            return null;
        }
        String code = text.substring(prefix.length()).trim();
        int sep = indexOfAny(code, '|', '｜', '\n', ' ');
        if (sep > 0) {
            code = code.substring(0, sep).trim();
        }
        return code.isEmpty() ? null : code;
    }

    public ClarifyOption toOption(AgentRoute route, String label, String code, Map<String, Object> args) {
        return new ClarifyOption(code, StringUtils.defaultIfBlank(label, route.getName()), route.getCode(),
                args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args));
    }

    private static int indexOfAny(String text, char... chars) {
        int min = -1;
        for (char c : chars) {
            int idx = text.indexOf(c);
            if (idx >= 0 && (min < 0 || idx < min)) {
                min = idx;
            }
        }
        return min;
    }
}