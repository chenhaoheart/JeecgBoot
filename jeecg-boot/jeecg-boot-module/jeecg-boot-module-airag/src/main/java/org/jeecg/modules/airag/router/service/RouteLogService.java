package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRouteLog;
import org.jeecg.modules.airag.router.mapper.AgentRouteLogMapper;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteDecision;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.UUID;

/**
 * 路由日志落库（ai_agent_route_log），异常不影响主链路。
 */
@Slf4j
@Service
public class RouteLogService {

    @Autowired(required = false)
    private AgentRouteLogMapper routeLogMapper;

    public void log(RouteContext ctx, RouteDecision decision, RouteTrace trace, long startMillis, String finalResult) {
        if (routeLogMapper == null) {
            return;
        }
        try {
            AgentRouteLog row = new AgentRouteLog();
            row.setId(UUID.randomUUID().toString().replace("-", ""));
            row.setTraceId(decision != null && StringUtils.isNotBlank(decision.getTraceId())
                    ? decision.getTraceId() : (trace == null ? null : trace.getTraceId()));
            row.setConversationId(ctx == null ? null : ctx.getConversationId());
            row.setUserId(ctx == null ? null : ctx.getUserId());
            Integer maxChars = ctx == null ? null : ctx.getLogMessageMaxChars();
            String message = ctx == null ? null : ctx.getUserMessage();
            if (message != null && maxChars != null && maxChars > 0 && message.length() > maxChars) {
                message = message.substring(0, maxChars) + "...";
            }
            row.setMessage(message);
            row.setContext(buildContextJson(ctx));
            row.setLayer(decision == null ? null : decision.getLayer());
            row.setCandidates(trace == null ? null : JSON.toJSONString(trace.getCandidates()));
            row.setDecision(decision == null ? null : JSON.toJSONString(decision));
            row.setLatencyMs((int) Math.max(0, System.currentTimeMillis() - startMillis));
            row.setTokenUsage(trace == null ? null : JSON.toJSONString(trace.getTokenUsage()));
            row.setFinalResult(finalResult);
            row.setCreateTime(new Date());
            routeLogMapper.insert(row);
        } catch (Exception e) {
            log.warn("[AgentRouter]写路由日志失败: {}", e.getMessage());
        }
    }

    private String buildContextJson(RouteContext ctx) {
        if (ctx == null) {
            return null;
        }
        JSONObject obj = new JSONObject(true);
        obj.put("pagePath", ctx.getPagePath());
        obj.put("sessionType", ctx.getSessionType());
        obj.put("recentTurns", ctx.getRecentTurns());
        JSONObject pageContext = new JSONObject(true);
        if (ctx.getPageContext() != null) {
            for (String key : ctx.getPageContext().keySet()) {
                pageContext.put(key, ctx.getPageContext().get(key));
            }
        }
        obj.put("pageContext", pageContext);
        return obj.toJSONString();
    }

    public static String resultOf(RouteDecision decision) {
        if (decision == null) {
            return RouteConstants.RESULT_ERROR;
        }
        if (decision.isDenied()) {
            return RouteConstants.RESULT_DENIED;
        }
        if (decision.isClarify()) {
            return RouteConstants.RESULT_CLARIFY;
        }
        if (decision.isFallback()) {
            return RouteConstants.RESULT_FALLBACK;
        }
        return RouteConstants.RESULT_ROUTED;
    }
}