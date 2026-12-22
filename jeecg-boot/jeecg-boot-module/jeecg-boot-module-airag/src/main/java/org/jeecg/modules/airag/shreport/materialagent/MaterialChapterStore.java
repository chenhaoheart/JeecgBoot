package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.jeecg.modules.airag.shreport.util.ShReportTextChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 资料报告 Agent 章节/质检落库：直接写 sh_report_chapter / sh_report_qc_issue，
 * 不经过 ShReportGenerateService / LiteFlow；通过 gen_engine/agent_ver/citation_json 与普通流程区分。
 * <p>
 * 身份兼容：
 * - 资料独立任务：report_id + batch_no + chapter_no（写入 report_id，lybm 可空）；
 * - 旧流域模式：batch_no + COALESCE(lybm,'') + chapter_no。
 */
@Slf4j
@Component
public class MaterialChapterStore {

    public static final String GEN_ENGINE = "material_agent";

    @Autowired
    private ShReportPgQueryService pgQuery;

    public void markGenerating(String batchNo, String lybm, String lymc, int chapterNo, String agentVer) {
        markGeneratingFor(null, batchNo, lybm, lymc, chapterNo, agentVer);
    }

    public void markGeneratingFor(String reportId, String batchNo, String lybm, String lymc,
                                  int chapterNo, String agentVer) {
        saveChapterFor(reportId, batchNo, lybm, lymc, chapterNo, "正在生成…", ShReportConstants.STATUS_GENERATING,
                null, null, agentVer, null, null, null);
        try {
            List<Object> args = new ArrayList<>();
            args.add(System.currentTimeMillis());
            String where = scopeWhere(reportId, batchNo, lybm, args);
            args.add(chapterNo);
            pgQuery.update("UPDATE sh_report_chapter SET gen_start_ts=?, gen_cost_ms=NULL WHERE " + where
                    + " AND chapter_no=?", args.toArray());
        } catch (Exception e) {
            log.debug("记录资料 Agent 生成开始时间失败：{}", e.getMessage());
        }
    }

    public void saveChapter(String batchNo, String lybm, String lymc, int chapterNo, String content,
                            String status, String auditNote, String failReason, String agentVer,
                            String materialVer, String citationJson, Boolean preservePrevVersion) {
        saveChapterFor(null, batchNo, lybm, lymc, chapterNo, content, status, auditNote, failReason,
                agentVer, materialVer, citationJson, preservePrevVersion);
    }

    public void saveChapterFor(String reportId, String batchNo, String lybm, String lymc, int chapterNo,
                               String content, String status, String auditNote, String failReason,
                               String agentVer, String materialVer, String citationJson,
                               Boolean preservePrevVersion) {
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
        boolean byReport = reportId != null && !reportId.isBlank();
        String chapterName = ShReportConstants.chapterName(chapterNo);
        List<Object> queryArgs = new ArrayList<>();
        String where = scopeWhere(reportId, batchNo, lybm, queryArgs);
        queryArgs.add(chapterNo);
        List<Map<String, Object>> exist = pgQuery.queryForList(
                "SELECT id, content, status FROM sh_report_chapter WHERE " + where + " AND chapter_no=?", queryArgs.toArray());
        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (!exist.isEmpty()) {
            String oldContent = exist.get(0).get("content") == null ? "" : exist.get(0).get("content").toString();
            String oldStatus = exist.get(0).get("status") == null ? "" : exist.get(0).get("status").toString();
            boolean keepPrev = ShReportTextChecker.isPlaceholder(oldContent)
                    || Boolean.TRUE.equals(preservePrevVersion)
                    || (preservePrevVersion == null
                    && (ShReportConstants.STATUS_GENERATING.equals(status)
                    || ShReportConstants.STATUS_GENERATING.equals(oldStatus)));
            String prevSet = keepPrev ? "" : "content_prev=content, ";
            if (byReport) {
                // lybm 可空：按 report_id + batch_no 匹配
                pgQuery.update("UPDATE sh_report_chapter SET " + prevSet
                                + "report_id=COALESCE(report_id, ?), content=?, lymc=?, status=?, audit_note=?, fail_reason=?, "
                                + "gen_engine=?, agent_ver=?, material_ver=?, citation_json=?, update_time=? "
                                + "WHERE report_id=? AND COALESCE(batch_no,'')=COALESCE(?,'') AND chapter_no=?",
                        reportId, content, lymc, status, auditNote, failReason, GEN_ENGINE, agentVer,
                        materialVer, citationJson, now, reportId, batchNo, chapterNo);
            } else {
                pgQuery.update("UPDATE sh_report_chapter SET " + prevSet
                                + "content=?, lymc=?, status=?, audit_note=?, fail_reason=?, "
                                + "gen_engine=?, agent_ver=?, material_ver=?, citation_json=?, update_time=? "
                                + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND chapter_no=?",
                        content, lymc, status, auditNote, failReason, GEN_ENGINE, agentVer, materialVer,
                        citationJson, now, batchNo, lybm, chapterNo);
            }
        } else {
            pgQuery.update(
                    "INSERT INTO sh_report_chapter (id, report_id, batch_no, lybm, lymc, chapter_no, chapter_name, content, "
                            + "content_prev, status, audit_note, fail_reason, flow_ver, gen_engine, agent_ver, "
                            + "material_ver, citation_json, create_time, update_time) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), byReport ? reportId : null, batchNo, lybm, lymc, chapterNo,
                    chapterName, content, null, status, auditNote, failReason, null, GEN_ENGINE, agentVer,
                    materialVer, citationJson, now, now);
        }
        if (!ShReportConstants.STATUS_GENERATING.equals(status)) {
            try {
                List<Object> costArgs = new ArrayList<>();
                costArgs.add(now.getTime());
                String costWhere = scopeWhere(reportId, batchNo, lybm, costArgs);
                costArgs.add(chapterNo);
                pgQuery.update("UPDATE sh_report_chapter SET gen_cost_ms=? - gen_start_ts WHERE " + costWhere
                        + " AND chapter_no=? AND gen_start_ts IS NOT NULL", costArgs.toArray());
            } catch (Exception ignore) {
            }
        }
    }

    public void persistIssues(String batchNo, String lybm, int chapterNo, List<ShReportQcIssue> issues) {
        persistIssuesFor(null, batchNo, lybm, chapterNo, issues);
    }

    public void persistIssuesFor(String reportId, String batchNo, String lybm, int chapterNo,
                                List<ShReportQcIssue> issues) {
        try {
            boolean byReport = reportId != null && !reportId.isBlank();
            if (byReport) {
                pgQuery.update("DELETE FROM sh_report_qc_issue WHERE report_id=? "
                        + "AND COALESCE(batch_no,'')=COALESCE(?,'') AND chapter_no=?", reportId, batchNo, chapterNo);
            } else {
                pgQuery.update("DELETE FROM sh_report_qc_issue WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') "
                        + "AND chapter_no=?", batchNo, lybm, chapterNo);
            }
            if (issues == null) {
                return;
            }
            for (ShReportQcIssue q : issues) {
                insertIssue(reportId, batchNo, lybm, chapterNo, q);
            }
        } catch (Exception e) {
            log.debug("资料 Agent 写入质检问题失败 chapter={}：{}", chapterNo, e.getMessage());
        }
    }

    public void replaceConsistencyIssues(String batchNo, String lybm, List<ShReportQcIssue> issues) {
        replaceConsistencyIssuesFor(null, batchNo, lybm, issues);
    }

    public void replaceConsistencyIssuesFor(String reportId, String batchNo, String lybm,
                                           List<ShReportQcIssue> issues) {
        try {
            boolean byReport = reportId != null && !reportId.isBlank();
            if (byReport) {
                pgQuery.update("DELETE FROM sh_report_qc_issue WHERE report_id=? "
                                + "AND COALESCE(batch_no,'')=COALESCE(?,'') AND chapter_no=? AND type=?",
                        reportId, batchNo, ShReportConstants.CHAPTER_COUNT, ShReportQcIssue.TYPE_CONSISTENCY);
            } else {
                pgQuery.update("DELETE FROM sh_report_qc_issue WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') "
                                + "AND chapter_no=? AND type=?",
                        batchNo, lybm, ShReportConstants.CHAPTER_COUNT, ShReportQcIssue.TYPE_CONSISTENCY);
            }
            if (issues == null) {
                return;
            }
            for (ShReportQcIssue q : issues) {
                insertIssue(reportId, batchNo, lybm, ShReportConstants.CHAPTER_COUNT, q);
            }
        } catch (Exception e) {
            log.debug("资料 Agent 写入跨章质检失败：{}", e.getMessage());
        }
    }

    private void insertIssue(String reportId, String batchNo, String lybm, int chapterNo, ShReportQcIssue q) {
        pgQuery.update(
                "INSERT INTO sh_report_qc_issue (id,report_id,batch_no,lybm,chapter_no,level,type,message,create_time) "
                        + "VALUES (?,?,?,?,?,?,?,?,NOW())",
                UUID.randomUUID().toString(), reportId == null || reportId.isBlank() ? null : reportId,
                batchNo, lybm, chapterNo, q.getLevel(), q.getType(), q.getMessage());
    }

    public Map<Integer, String> loadChapterContents(String batchNo, String lybm) {
        return loadChapterContentsFor(null, batchNo, lybm);
    }

    public Map<Integer, String> loadChapterContentsFor(String reportId, String batchNo, String lybm) {
        Map<Integer, String> chapters = new LinkedHashMap<>();
        try {
            boolean byReport = reportId != null && !reportId.isBlank();
            List<Map<String, Object>> rows = byReport
                    ? pgQuery.queryForList(
                    "SELECT chapter_no, content FROM sh_report_chapter WHERE report_id=? "
                            + "AND COALESCE(batch_no,'')=COALESCE(?,'') AND status<>'失败' ORDER BY chapter_no",
                    reportId, batchNo)
                    : pgQuery.queryForList(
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
        cancelGeneratingFor(null, batchNo, lybm, note);
    }

    public void cancelGeneratingFor(String reportId, String batchNo, String lybm, String note) {
        try {
            boolean byReport = reportId != null && !reportId.isBlank();
            if (byReport) {
                pgQuery.update(
                        "UPDATE sh_report_chapter SET status=?, audit_note=?, update_time=NOW() "
                                + "WHERE report_id=? AND COALESCE(batch_no,'')=COALESCE(?,'') AND status=?",
                        ShReportConstants.STATUS_FAILED, note == null ? "用户取消" : note,
                        reportId, batchNo, ShReportConstants.STATUS_GENERATING);
            } else {
                pgQuery.update(
                        "UPDATE sh_report_chapter SET status=?, audit_note=?, update_time=NOW() "
                                + "WHERE batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'') AND status=?",
                        ShReportConstants.STATUS_FAILED, note == null ? "用户取消" : note,
                        batchNo, lybm, ShReportConstants.STATUS_GENERATING);
            }
        } catch (Exception e) {
            log.debug("资料 Agent 取消生成标记失败：{}", e.getMessage());
        }
    }

    private static String scopeWhere(String reportId, String batchNo, String lybm, List<Object> args) {
        if (reportId != null && !reportId.isBlank()) {
            args.add(reportId);
            args.add(batchNo);
            return "report_id=? AND COALESCE(batch_no,'')=COALESCE(?,'')";
        }
        args.add(batchNo);
        args.add(lybm);
        return "batch_no=? AND COALESCE(lybm,'')=COALESCE(?,'')";
    }
}