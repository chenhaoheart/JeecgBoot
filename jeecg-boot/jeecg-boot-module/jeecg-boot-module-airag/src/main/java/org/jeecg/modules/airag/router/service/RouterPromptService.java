package org.jeecg.modules.airag.router.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 路由提示词读取：沿用「AI应用管理」配置（airag_app.prompt），每次查库，界面修改下一次路由即生效。
 */
@Slf4j
@Service
public class RouterPromptService {

    @Autowired
    private AiragAppMapper airagAppMapper;

    @Autowired
    private AgentRouterProperties properties;

    public String loadDecisionPrompt(String routeOverridePrompt) {
        if (StringUtils.isNotBlank(routeOverridePrompt)) {
            return routeOverridePrompt;
        }
        return loadPrompt(properties.getDecisionPromptId(), "决策层");
    }

    public String loadLlmPrompt(String routeOverridePrompt) {
        if (StringUtils.isNotBlank(routeOverridePrompt)) {
            return routeOverridePrompt;
        }
        return loadPrompt(properties.getLlmPromptId(), "LLM路由层");
    }

    private String loadPrompt(String appId, String label) {
        if (StringUtils.isBlank(appId) || airagAppMapper == null) {
            log.warn("[AgentRouter]{}提示词未配置应用 id", label);
            return null;
        }
        try {
            AiragApp app = airagAppMapper.getByIdIgnoreTenant(appId);
            if (app == null || StringUtils.isBlank(app.getPrompt())) {
                log.warn("[AgentRouter]{}提示词为空：AI应用 id={}", label, appId);
                return null;
            }
            return app.getPrompt();
        } catch (Exception e) {
            log.error("[AgentRouter]读取{}提示词失败 id={}: {}", label, appId, e.getMessage());
            return null;
        }
    }
}