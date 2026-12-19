package org.jeecg.modules.airag.app.vo;

import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.annotation.JSONField;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.common.vo.MessageHistory;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * @Description: 聊天会话
 * @Author: chenrui
 * @Date: 2025/2/25 14:56
 */
@Data
public class ChatConversation {

    /**
     * 会话id
     */
    private String id;

    /**
     * 会话标题
     */
    private String title;

    /**
     * 消息记录
     */
    private List<MessageHistory> messages;

    /**
     * app
     */
    private AiragApp app;

    /**
     * 创建时间
     */
    private Date createTime;

    /**
     * 流程入参配置（工作流的额外参数设置）
     * key: 参数field, value: 参数值
     * for [issues/8545]新建AI应用的时候只能选择没有自定义参数的AI流程
     */
    private Map<String, Object> flowInputs;

    /**
     * portal 应用门户
     */
    private String sessionType;

    /**
     * 是否保存会话
     */
    private Boolean izSaveSession;

    //update-begin---author:zcode---date:20261219---for:【对话融合】统一会话扩展字段-----------
    /** 最近更新时间（列表排序/展示） */
    private Date updateTime;

    /** 会话级思考深度：off / standard / deep */
    private String thoughtLevel;

    /** 会话级模型选择 */
    private String modelId;
    private String modelLabel;

    /** 报告会话标识与上下文摘要 */
    private Boolean hasReport;
    private String reportBatchNo;
    private String lymc;
    private Boolean archived;

    /** 统一会话原始 JSON（内部保存时保留 reportContext/reportFlags/usage 等扩展字段，不参与接口序列化） */
    @JsonIgnore
    @JSONField(serialize = false)
    private JSONObject sessionJson;
    //update-end---author:zcode---date:20261219---for:【对话融合】统一会话扩展字段-----------
}
