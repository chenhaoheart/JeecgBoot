package org.jeecg.modules.airag.shreport.task;

import lombok.Data;

/**
 * 资料独立报告任务（sh_report_task）：不要求绑定一张图流域，
 * 通过 report_id 贯穿上传资料、解析、生成、审核、导出与重新生成。
 */
@Data
public class ReportTask {

    public static final String MODE_MATERIAL = "material";
    public static final String MODE_HYBRID = "hybrid";

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_PARSING = "parsing";
    public static final String STATUS_READY = "ready";
    public static final String STATUS_GENERATING = "generating";
    public static final String STATUS_REVIEWING = "reviewing";
    public static final String STATUS_DONE = "done";

    private Long id;
    private String reportId;
    private String reportName;
    private String watershedName;
    private String countyName;
    private Integer surveyYear;
    /** material=纯资料独立模式；hybrid=资料+可选关联一张图流域数据包 */
    private String mode;
    private String lybm;
    private String lymc;
    private String conversationId;
    private String activeBatchNo;
    private String status;
    private String metaJson;
    private String createBy;
    private Object createTime;
    private Object updateTime;
    private Integer deleted;

    public boolean isHybrid() {
        return MODE_HYBRID.equalsIgnoreCase(mode);
    }

    public boolean isMaterial() {
        return mode == null || mode.isBlank() || MODE_MATERIAL.equalsIgnoreCase(mode);
    }
}