package org.jeecg.modules.airag.app.controller;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.app.service.IAiragChatService;
import org.jeecg.modules.airag.app.vo.AiragAppShareInfoVO;
import org.jeecg.modules.airag.router.model.AgentGuideVO;
import org.jeecg.modules.airag.router.service.AgentGuideService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * @Description: 通用智能体
 *  系统默认助手（悬浮窗、AI助手页）使用的那条 AI 应用，提示词、模型、开场白在「AI应用管理」里配置
 * @Author: zcode
 * @Date: 2026/12/19
 */
@Slf4j
@RestController
@RequestMapping("/airag/generalAgent")
public class GeneralAgentController {

    @Autowired
    private IAiragChatService airagChatService;

    @Autowired(required = false)
    private AgentGuideService agentGuideService;

    /**
     * 当前通用智能体应用信息（与 /airag/chat/init 返回结构一致，不含提示词）；未配置时不带数据
     *
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    @GetMapping("/info")
    public Result<AiragAppShareInfoVO> info() {
        return airagChatService.initGeneralAgent();
    }

    /**
     * 通用智能体新建对话导航（配置化分组命令 + 新手提示），按路由启用状态与当前用户权限过滤。
     * 未登录/异常/服务不可用时返回空导航，前端静默降级。
     */
    @GetMapping("/guide")
    public Result<AgentGuideVO> guide() {
        if (agentGuideService == null) {
            return Result.OK(AgentGuideVO.disabled());
        }
        return Result.OK(agentGuideService.buildGuide());
    }
}
