package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 通用智能体新建对话导航（GET /airag/generalAgent/guide 响应）。
 * 标题、副标题、tips、分组与命令均由数据库配置并提供，后端按路由状态与用户权限过滤后返回。
 */
@Data
public class AgentGuideVO implements Serializable {
    private static final long serialVersionUID = 1L;

    private boolean enabled;
    private String title = "";
    private String subtitle = "";
    private List<String> tips = new ArrayList<>();
    private List<AgentGuideGroupVO> groups = new ArrayList<>();

    /**
     * 关闭/降级时的空导航
     */
    public static AgentGuideVO disabled() {
        AgentGuideVO vo = new AgentGuideVO();
        vo.setEnabled(false);
        return vo;
    }
}