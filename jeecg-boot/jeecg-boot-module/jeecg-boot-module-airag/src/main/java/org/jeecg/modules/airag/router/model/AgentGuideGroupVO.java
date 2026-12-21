package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 新建对话导航分组（分组标题/说明/图标来自 ai_agent_guide_item 同组首条记录）。
 */
@Data
public class AgentGuideGroupVO implements Serializable {
    private static final long serialVersionUID = 1L;

    private String code;
    private String title;
    private String description;
    private String icon;
    private Integer sortNo;
    private List<AgentGuideItemVO> items = new ArrayList<>();
}