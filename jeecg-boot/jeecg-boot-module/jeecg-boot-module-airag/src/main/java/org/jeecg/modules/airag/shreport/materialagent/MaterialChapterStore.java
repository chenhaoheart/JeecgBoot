package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.jeecg.modules.airag.shreport.util.ShReportTextChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 资料报告 Agent 章节/质检落库：直接写 sh_report_chapter / sh_report_qc_issue，
 * 不经过 ShReportGenerateService / LiteFlow；通过 gen_engine/agent_ver/citation_json 与普通流程区分。
 */
@Slf4j
@Component
public class MaterialChapterStore {

    public static final String GEN_ENGINE = "material_agent";

    @Autowired
    private ShReportPgQueryService pgQuery;

    public void markGenerating(String batchNo, String lybm, String lymc, int chapterNo, String agentVer) {
        saveChapter(batchNo, lybm, lymc, chapterNo, "正在生成…", ShReportConstants.STATUS_GENERATING,
                null, null, agentVer, null, null, null);
        try {
            pgQuery.update("UPDATE sh_report_chapter SET gen_start_ts=?, gen_cost_ms=NULL "
                            + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=?",
                    System.currentTimeMillis(), batchNo, lybm, chapterNo);
        } catch (Exception e) {
            log.debug("记录资料 Agent 生成开始时间失败：{}", e.getMessage());
        }
    }

    public void saveChapter(String batchNo, String lybm, String lymc, int chapterNo, String content,
                            String status, String auditNote, String failReason, String agentVer,
                            String materialVer, String citationJson, Boolean preservePrevVersion) {
        content = MaterialTextSupport.trimToChapter(content, chapterNo);
        boolean failed = ShReportConstants.STATUS_FAILED.equals(status);
        if (failed && (content == null || content.isBlank() || ShReportTextChecker.isPlaceholder(content))) {
            content = "";
        } else if (content == null || content.trim().isEmpty()) {
            content = "【系统默认内容】本章内容生成结果为空，请重新生成本章节。";
        }
        if (failed && (failReason == null || failReason.isBlank())) {
            failReason = "生成失败";
        }
        String chapterName = ShReportConstants.chapterName(chapterNo);
        List<Map<String, Object>> exist = pgQuery.queryForList(
                "SELECT id, content, status FROM sh_report_chapter WHERE batch_no=? "
                        + "AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=?",
                batchNo, lybm, chapterNo);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (!exist.isEmpty()) {
            String oldContent = exist.get(0).get("content") == null ? "" : exist.get(0).get("content").toString();
            String oldStatus = exist.get(0).get("status") == null ? "" : exist.get(0).get("status").toString();
            boolean keepPrev = ShReportTextChecker.isPlaceholder(oldContent)
                    || Boolean.TRUE.equals(preservePrevVersion)
                    || (preservePrevVersion == null
                    && (ShReportConstants.STATUS_GENERATING.equals(status)
                    || ShReportConstants.STATUS_GENERATING.equals(oldStatus)));
            if (keepPrev) {
                pgQuery.update(
                        "UPDATE sh_report_chapter SET content=?, lymc=?, status=?, audit_note=?, fail_reason=?, "
                                + "gen_engine=?, agent_ver=?, material_ver=?, citation_json=?, update_time=? "
                                + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=?",
                        content, lymc, status, auditNote, failReason, GEN_ENGINE, agentVer, materialVer,
                        citationJson, now, batchNo, lybm, chapterNo);
            } else {
                pgQuery.update(
                        "UPDATE sh_report_chapter SET content_prev=content, content=?, lymc=?, status=?, audit_note=?, "
                                + "fail_reason=?, gen_engine=?, agent_ver=?, material_ver=?, citation_json=?, update_time=? "
                                + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=?",
                        content, lymc, status, auditNote, failReason, GEN_ENGINE, agentVer, materialVer,
                        citationJson, now, batchNo, lybm, chapterNo);
            }
        } else {
            pgQuery.update(
                    "INSERT INTO sh_report_chapter (id, batch_no, lybm, lymc, chapter_no, chapter_name, content, "
                            + "content_prev, status, audit_note, fail_reason, flow_ver, gen_engine, agent_ver, "
                            + "material_ver, citation_json, create_time, update_time) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), batchNo, lybm, lymc, chapterNo, chapterName, content,
                    null, status, auditNote, failReason, null, GEN_ENGINE, agentVer, materialVer, citationJson,
                    now, now);
        }
        if (!ShReportConstants.STATUS_GENERATING.equals(status)) {
            try {
                pgQuery.update("UPDATE sh_report_chapter SET gen_cost_ms=? - gen_start_ts "
                                + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=? "
                                + "AND gen_start_ts IS NOT NULL",
                        now.getTime(), batchNo, lybm, chapterNo);
            } catch (Exception ignore) {
            }
        }
    }

    public void persistIssues(String batchNo, String lybm, int chapterNo, List<ShReportQcIssue> issues) {
        try {
            pgQuery.update("DELETE FROM sh_report_qc_issue WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') "
                    + "AND chapter_no=?", batchNo, lybm, chapterNo);
            if (issues == null) {
                return;
            }
            for (ShReportQcIssue q : issues) {
                insertIssue(batchNo, lybm, chapterNo, q);
            }
        } catch (Exception e) {
            log.debug("资料 Agent 写入质检问题失败 chapter={}：{}", chapterNo, e.getMessage());
        }
    }

    public void replaceConsistencyIssues(String batchNo, String lybm, List<ShReportQcIssue> issues) {
        try {
            pgQuery.update("DELETE FROM sh_report_qc_issue WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') "
                    + "AND chapter_no=? AND type=?", batchNo, lybm, ShReportConstants.CHAPTER_COUNT,
                    ShReportQcIssue.TYPE_CONSISTENCY);
            if (issues == null) {
                return;
            }
            for (ShReportQcIssue q : issues) {
                insertIssue(batchNo, lybm, ShReportConstants.CHAPTER_COUNT, q);
            }
        } catch (Exception e) {
            log.debug("资料 Agent 写入跨章质检失败：{}", e.getMessage());
        }
    }

    private void insertIssue(String batchNo, String lybm, int chapterNo, ShReportQcIssue q) {
        pgQuery.update(
                "INSERT INTO sh_report_qc_issue (id,batch_no,lybm,chapter_no,level,type,message,create_time) "
                        + "VALUES (?,?,?,?,?,?,?,NOW())",
                UUID.randomUUID().toString(), batchNo, lybm, chapterNo, q.getLevel(), q.getType(), q.getMessage());
    }

    public Map<Integer, String> loadChapterContents(String batchNo, String lybm) {
        Map<Integer, String> chapters = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = pgQuery.queryForList(
                    "SELECT chapter_no, content FROM sh_report_chapter WHERE batch_no=? "
                            + "AND COALESCE(lybm,'')=COALESCE(?,'') AND status<>'失败' ORDER BY chapter_no",
                    batchNo, lybm);
            for (Map<String, Object> r : rows) {
                int no = ((Number) r.get("chapter_no")).intValue();
                Object c = r.get("content");
                chapters.put(no, c == null ? "" : c.toString());
            }
        } catch (Exception e) {
            log.debug("读取资料 Agent 已落库章节失败：{}", e.getMessage());
        }
        return chapters;
    }

    public void cancelGenerating(String batchNo, String lybm, String note) {
        try {
            pgQuery.update(
                    "UPDATE sh_report_chapter SET status=?, audit_note=?, update_time=NOW() "
                            + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND status=?",
                    ShReportConstants.STATUS_FAILED, note == null ? "用户取消" : note,
                    batchNo, lybm, ShReportConstants.STATUS_GENERATING);
        } catch (Exception e) {
            log.debug("资料 Agent 取消生成标记失败：{}", e.getMessage());
        }
    }
}