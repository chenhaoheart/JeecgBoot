package org.jeecg.modules.airag.shreport.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.shreport.exception.ShReportBatchBusyException;
import org.jeecg.modules.airag.shreport.component.ShReportBatchLock;
import org.jeecg.modules.airag.shreport.component.ShReportConcurrencyLimiter;
import org.jeecg.modules.airag.shreport.util.ReportWordBuilder;
import org.jeecg.modules.airag.shreport.util.ShReportCellPhotos;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.onemap.service.ShFileObjectService;
import org.jeecg.modules.airag.shreport.mapper.ShReportPgMapper;
import org.jeecg.modules.airag.shreport.service.ReportEventSink;
import org.jeecg.modules.airag.shreport.service.ShReportGenerateService;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.jeecg.modules.airag.shreport.materialagent.MaterialReportAgentService;
import org.jeecg.modules.airag.shreport.task.ReportTask;
import org.jeecg.modules.airag.shreport.task.ReportTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 山洪报告：一流域一报告。查询、审核、重生成、合并导出。
 * 实际生成走 {@link ShReportGenerateService}。
 */
@Slf4j
@Tag(name = "山洪报告-一流域一报告")
@RestController
@RequestMapping("/sh/report/chapter")
public class ShReportChapterController {

    @Autowired
    private ShReportPgQueryService pgQuery;

    @Autowired
    private ShReportPgMapper pgMapper;

    @Autowired
    private ShReportGenerateService generateService;

    @Autowired
    private ShReportConcurrencyLimiter concurrencyLimiter;

    @Autowired
    private ShReportBatchLock batchLock;

    @Autowired
    private ShFileObjectService fileObjectService;

    @Autowired(required = false)
    private MaterialReportAgentService materialReportAgentService;

    @Autowired(required = false)
    private ReportTaskService reportTaskService;

    /** 后台任务等待并发额度的最长时间 */
    private static final long TASK_WAIT_MILLIS = TimeUnit.MINUTES.toMillis(10);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @GetMapping("/watersheds")
    public Result<List<Map<String, Object>>> watersheds(@RequestParam(required = false) String batchNo,
                                                        @RequestParam(required = false) String keyword) {
        if (keyword != null && !keyword.isBlank()) {
            return Result.OK(generateService.searchWatersheds(keyword));
        }
        List<Map<String, Object>> rows = pgMapper.selectWatershedObjectCounts();
        List<Map<String, Object>> progress = batchNo == null || batchNo.isEmpty()
                ? new ArrayList<>()
                : pgQuery.queryForList(
                "SELECT lybm, COUNT(*) AS 章节数, SUM(CASE WHEN status='已通过' THEN 1 ELSE 0 END) AS 已通过 " +
                        "FROM sh_report_chapter WHERE batch_no=? GROUP BY lybm", batchNo);
        for (Map<String, Object> r : rows) {
            r.put("已生成章节数", 0);
            r.put("已通过章节数", 0);
            for (Map<String, Object> p : progress) {
                if (p.get("lybm") != null && p.get("lybm").equals(r.get("wscd"))) {
                    r.put("已生成章节数", ((Number) p.get("章节数")).intValue());
                    r.put("已通过章节数", ((Number) p.get("已通过")).intValue());
                }
            }
        }
        return Result.OK(rows);
    }

    @GetMapping("/list")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String batchNo,
                                                  @RequestParam(required = false) String lybm,
                                                  @RequestParam(required = false) String reportId) {
        if ((batchNo == null || batchNo.isBlank()) && (lybm == null || lybm.isBlank())
                && (reportId == null || reportId.isBlank())) {
            return Result.error("batchNo、lybm、reportId 至少提供一个");
        }
        return Result.OK(generateService.listChapters(batchNo, lybm, reportId));
    }

    /** 章节自动质检问题：BLOCK 阻断 / HINT 提示（含跨章一致性）；batchNo/lybm/reportId 至少一个 */
    @GetMapping("/qc/issues")
    public Result<List<Map<String, Object>>> qcIssues(@RequestParam(required = false) String batchNo,
                                                      @RequestParam(required = false) String lybm,
                                                      @RequestParam(required = false) String reportId) {
        if ((batchNo == null || batchNo.isBlank()) && (lybm == null || lybm.isBlank())
                && (reportId == null || reportId.isBlank())) {
            return Result.error("batchNo、lybm、reportId 至少提供一个");
        }
        return Result.OK(generateService.listQcIssues(batchNo, lybm, reportId));
    }

    @PostMapping("/save")
    public Result<String> save(@RequestBody Map<String, Object> body) {
        String batchNo = (String) body.get("batchNo");
        String lybm = (String) body.get("lybm");
        String lymc = (String) body.get("lymc");
        String reportId = (String) body.get("reportId");
        int chapterNo = Integer.parseInt(String.valueOf(body.get("chapterNo")));
        String content = (String) body.get("content");
        if (reportId != null && !reportId.isBlank()) {
            if (reportTaskService != null) {
                ReportTask task = reportTaskService.get(reportId);
                if (task == null) {
                    return Result.error("资料报告任务不存在");
                }
                if (batchNo == null || batchNo.isBlank()) {
                    batchNo = reportTaskService.resolveBatchNo(reportId, null);
                }
                if (lymc == null || lymc.isBlank()) {
                    lymc = ReportTaskService.displayName(task);
                }
                if (lybm == null || lybm.isBlank()) {
                    lybm = task.isHybrid() ? task.getLybm() : null;
                }
            }
            if (batchNo == null || batchNo.isBlank()) {
                batchNo = generateService.resolveBatchNoByReport(batchNo, reportId);
            }
            if (batchNo == null) {
                return Result.error("该资料报告任务还没有可编辑的章节批次");
            }
            generateService.saveChapterForReport(reportId, batchNo, lybm, lymc, chapterNo, content,
                    ShReportConstants.STATUS_PENDING, null);
            return Result.OK("章节已保存，状态：待审核");
        }
        if (lybm == null || lybm.isEmpty()) {
            return Result.error("lybm 或 reportId 不能为空");
        }
        batchNo = generateService.resolveBatchNo(batchNo, lybm);
        if (batchNo == null) {
            return Result.error("该流域还没有可编辑的章节批次");
        }
        generateService.saveChapter(batchNo, lybm, lymc, chapterNo, content, ShReportConstants.STATUS_PENDING, null);
        return Result.OK("章节已保存，状态：待审核");
    }

    @PostMapping("/audit")
    public Result<String> audit(@RequestBody Map<String, Object> body) {
        String id = (String) body.get("id");
        String status = (String) body.get("status");
        String auditNote = (String) body.get("auditNote");
        if (!ShReportConstants.STATUS_PASS.equals(status) && !ShReportConstants.STATUS_REJECT.equals(status)) {
            return Result.error("status 仅允许：已通过 / 已驳回");
        }
        int n = pgQuery.update("UPDATE sh_report_chapter SET status=?, audit_note=?, update_time=NOW() WHERE id=?",
                status, auditNote, id);
        return n > 0 ? Result.OK("审核完成") : Result.error("章节不存在");
    }

    @PostMapping("/regenerate")
    public Result<String> regenerate(@RequestBody Map<String, Object> body) {
        String batchNo = (String) body.get("batchNo");
        String lybm = (String) body.get("lybm");
        String lymc = (String) body.get("lymc");
        String reportId = (String) body.get("reportId");
        int chapterNo = Integer.parseInt(String.valueOf(body.get("chapterNo")));
        if (chapterNo < 1 || chapterNo > ShReportConstants.CHAPTER_COUNT) {
            return Result.error("章节号必须在 1-7 之间");
        }
        String auditNote = (String) body.get("auditNote");
        // 资料报告任务优先：reportId 显式传入，或目标章节 gen_engine=material_agent / 任务为 material/hybrid
        String engineReportId = null;
        String engine = null;
        try {
            if (reportId != null && !reportId.isBlank()) {
                engineReportId = reportId;
            } else if (batchNo != null && !batchNo.isBlank()) {
                List<Map<String, Object>> rows = lybm != null && !lybm.isBlank()
                        ? pgQuery.queryForList(
                        "SELECT report_id, gen_engine FROM sh_report_chapter WHERE batch_no=? AND lybm=? AND chapter_no=? "
                                + "ORDER BY update_time DESC NULLS LAST LIMIT 1", batchNo, lybm, chapterNo)
                        : pgQuery.queryForList(
                        "SELECT report_id, gen_engine FROM sh_report_chapter WHERE batch_no=? AND chapter_no=? "
                                + "ORDER BY update_time DESC NULLS LAST LIMIT 1", batchNo, chapterNo);
                if (!rows.isEmpty()) {
                    Object rid = rows.get(0).get("report_id");
                    Object ge = rows.get(0).get("gen_engine");
                    engineReportId = rid == null ? null : String.valueOf(rid);
                    engine = ge == null ? null : String.valueOf(ge);
                }
                if (engineReportId == null && "material_agent".equals(engine) && lymc != null && !lymc.isBlank()) {
                    // 无 reportId 的历史资料章：提示按报告任务重新生成
                    engineReportId = null;
                }
            }
        } catch (Exception e) {
            log.debug("查询章节生成引擎失败：{}", e.getMessage());
        }
        ReportTask materialTask = reportTaskService != null && engineReportId != null
                ? reportTaskService.get(engineReportId) : null;
        boolean materialEngine = materialReportAgentService != null
                && (engineReportId != null && (materialTask != null || "material_agent".equals(engine))
                || (materialTask != null && (materialTask.isMaterial() || materialTask.isHybrid())));
        if (materialEngine && engineReportId != null) {
            if (materialTask == null) {
                return Result.error("资料报告任务不存在：" + engineReportId);
            }
            String resolvedBatch = reportTaskService.resolveBatchNo(engineReportId, batchNo);
            String reportName = ReportTaskService.displayName(materialTask);
            ReportEventSink sink = new ReportEventSink() {
                @Override
                public void text(String text) {
                    log.info("[资料报告单章重写] {}", text);
                }
            };
            String runId = materialReportAgentService.rewriteChapter(null, engineReportId, resolvedBatch,
                    chapterNo, auditNote, (String) body.get("modelId"), null, sink, null);
            if (runId == null) {
                return Result.error("重新生成未能启动，请稍后重试或查看资料/章节状态");
            }
            return Result.OK("重新生成已触发（资料报告 Agent，批次：" + resolvedBatch + "，报告：" + reportName
                    + "，第" + chapterNo + "章）");
        }
        if (lybm == null || lybm.isEmpty()) {
            return Result.error("lybm 或 reportId 不能为空");
        }
        // batchNo 可选：未指定时复用该流域当前批次，没有则新建
        batchNo = generateService.resolveOrCreateBatchNo(batchNo, lybm, "B");
        if (auditNote == null || auditNote.isEmpty()) {
            List<String> notes = pgQuery.queryForList(
                    "SELECT audit_note FROM sh_report_chapter WHERE batch_no=? AND lybm=? AND chapter_no=? ORDER BY update_time DESC LIMIT 1",
                    String.class, batchNo, lybm, chapterNo);
            auditNote = notes.isEmpty() ? null : notes.get(0);
        }
        if (lymc == null || lymc.isEmpty()) {
            lymc = generateService.queryWatershedName(lybm);
        }
        final String fAuditNote = auditNote;
        // 页面模型选择：透传选中的 modelId，未选择时为 null（走基础流程模型）
        String modelId = (String) body.get("modelId");
        // 同批次+流域已有生成任务（对话整份生成 / 另一个页面的重生成）时直接拒绝，避免章节互相覆盖
        if (batchLock.isLocked(batchNo, lybm)) {
            return Result.error("该批次该流域已有生成任务正在进行，请等待完成后再重新生成。");
        }
        final String bNo = batchNo;
        final String fLybm = lybm;
        final String fLymc = lymc == null ? lybm : lymc;
        final int chNo = chapterNo;
        final String note = fAuditNote;
        final String fModelId = modelId;
        worker.submit(() -> {
            // 并发闸门：排队等待额度，避免与对话入口的任务叠加把模型打满
            if (!concurrencyLimiter.tryStartTask(TASK_WAIT_MILLIS)) {
                generateService.saveChapter(bNo, fLybm, fLymc, chNo, "",
                        ShReportConstants.STATUS_FAILED, concurrencyLimiter.busyMessage(),
                        concurrencyLimiter.busyMessage(), null);
                return;
            }
            try {
                generateService.generateChapter(bNo, fLybm, fLymc, chNo, note, null, fModelId, null);
            } catch (ShReportBatchBusyException e) {
                // 预检后被并发抢锁属正常竞争：只记日志，不能用失败占位覆盖已有章节内容
                log.warn("重新生成被拒（批次生成中）batch={} lybm={} chapter={}: {}", bNo, fLybm, chNo, e.getMessage());
            } catch (Exception e) {
                // 线程池会吞掉未捕获异常，章节将永远停在「生成中」，这里兜底标记失败并落日志
                log.error("重新生成章节失败 batch={} lybm={} chapter={}", bNo, fLybm, chNo, e);
                generateService.saveChapter(bNo, fLybm, fLymc, chNo, "",
                        ShReportConstants.STATUS_FAILED, "重新生成失败：" + e.getMessage(),
                        "重新生成失败：" + e.getMessage(), null);
            } finally {
                concurrencyLimiter.finishTask();
            }
        });
        return Result.OK("重新生成已触发，稍后刷新查看（批次：" + bNo + "，流域：" + fLymc + "，第" + chNo + "章）");
    }

    @PostMapping("/generateAll")
    public Result<Map<String, Object>> generateAll(@RequestBody Map<String, Object> body) {
        String batchNo = (String) body.get("batchNo");
        List<String> wscds = (List<String>) body.get("wscds");
        List<Map<String, Object>> ws = pgMapper.selectWatershedsByCodes(wscds);
        String bNo = batchNo == null || batchNo.isBlank() ? "B" + System.currentTimeMillis() : batchNo;
        boolean explicitBatch = batchNo != null && !batchNo.isBlank();
        for (Map<String, Object> w : ws) {
            final String lybm = String.valueOf(w.get("wscd"));
            final String lymc = ShReportPgQueryService.displayName(w.get("wsnm"), w.get("alias_name"));
            final String finalBatch = explicitBatch ? bNo : generateService.resolveOrCreateBatchNo(null, lybm, "B");
            worker.submit(() -> {
                if (!concurrencyLimiter.tryStartTask(TASK_WAIT_MILLIS)) {
                    log.error("批量生成失败（并发已满）batch={} lybm={}", finalBatch, lybm);
                    return;
                }
                try {
                    generateService.generateAll(finalBatch, lybm, lymc, null, null);
                } catch (Exception e) {
                    log.error("批量生成失败 batch={} lybm={}", finalBatch, lybm, e);
                } finally {
                    concurrencyLimiter.finishTask();
                }
            });
        }
        Map<String, Object> out = new HashMap<>();
        out.put("流域数", ws.size());
        out.put("任务总数", ws.size() * ShReportConstants.CHAPTER_COUNT);
        out.put("批次", bNo);
        out.put("提示", "任务已入队（每流域 1-6 章并行，第 7 章汇总），可用 /watersheds?batchNo= 查看进度");
        return Result.OK(out);
    }

    @GetMapping("/download")
    public void download(@RequestParam(required = false) String batchNo,
                         @RequestParam(required = false) String lybm,
                         @RequestParam(required = false) String reportId,
                         @RequestParam(required = false) String chapterNos,
                         HttpServletResponse response) throws Exception {
        List<Map<String, Object>> rows;
        String fallbackName = lybm;
        if (reportId != null && !reportId.isBlank()) {
            ReportTask task = reportTaskService == null ? null : reportTaskService.get(reportId);
            if (task == null) {
                response.sendError(400, "资料报告任务不存在");
                return;
            }
            fallbackName = ReportTaskService.displayName(task);
            String resolvedBatch = batchNo != null && !batchNo.isBlank()
                    ? batchNo.trim() : generateService.resolveBatchNoByReport(null, reportId);
            if (resolvedBatch == null && reportTaskService != null) {
                resolvedBatch = reportTaskService.resolveBatchNo(reportId, null);
            }
            if (resolvedBatch != null) {
                rows = pgQuery.queryForList(
                        "SELECT chapter_no, chapter_name, content, status, lymc FROM sh_report_chapter "
                                + "WHERE report_id=? AND batch_no=? ORDER BY chapter_no",
                        reportId, resolvedBatch);
            } else {
                rows = pgQuery.queryForList(
                        "SELECT chapter_no, chapter_name, content, status, lymc FROM sh_report_chapter "
                                + "WHERE report_id=? ORDER BY chapter_no",
                        reportId);
            }
            if (rows.isEmpty()) {
                // 旧数据兼容：若任务关联流域且有旧流域章节，可按 lybm 兜底查询
                if (task.isHybrid() && task.getLybm() != null && !task.getLybm().isBlank()
                        && resolvedBatch != null) {
                    rows = pgQuery.queryForList(
                            "SELECT chapter_no, chapter_name, content, status, lymc FROM sh_report_chapter "
                                    + "WHERE batch_no=? AND lybm=? ORDER BY chapter_no",
                            resolvedBatch, task.getLybm());
                }
            }
        } else {
            if (lybm == null || lybm.isBlank()) {
                response.sendError(400, "reportId 与 lybm 至少提供一个");
                return;
            }
            // batchNo 可选：未指定时导出该流域当前有效批次
            String resolvedBatch = generateService.resolveBatchNo(batchNo, lybm);
            if (resolvedBatch == null) {
                response.sendError(400, "该流域还没有可导出的报告");
                return;
            }
            rows = pgQuery.queryForList(
                    "SELECT chapter_no, chapter_name, content, status, lymc FROM sh_report_chapter WHERE batch_no=? AND lybm=? ORDER BY chapter_no",
                    resolvedBatch, lybm);
        }
        List<Map<String, Object>> exportRows = ReportWordBuilder.selectExportChapters(rows, chapterNos);
        if (exportRows.isEmpty()) {
            response.sendError(400, "没有可导出的章节内容（请先生成，生成中的章节会跳过）");
            return;
        }
        String lymc = reportId != null && !reportId.isBlank() && fallbackName != null && !fallbackName.isBlank()
                ? fallbackName
                : (exportRows.get(0).get("lymc") == null
                ? fallbackName : String.valueOf(exportRows.get(0).get("lymc")));
        if (lymc == null || lymc.isBlank()) {
            lymc = fallbackName;
        }
        String suffix = sanitize(lymc);
        if (exportRows.size() < rows.size() || !ReportWordBuilder.parseChapterNos(chapterNos).isEmpty()) {
            StringBuilder nos = new StringBuilder();
            for (Map<String, Object> r : exportRows) {
                if (nos.length() > 0) {
                    nos.append('-');
                }
                nos.append(((Number) r.get("chapter_no")).intValue());
            }
            suffix = suffix + "_第" + nos + "章";
        }
        String uploadPath = System.getProperty("jeecg.path.upload", "./upFiles");
        File docx = ReportWordBuilder.build(exportRows, uploadPath, suffix,
                ShReportCellPhotos.resolver(fileObjectService));
        response.setContentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" +
                java.net.URLEncoder.encode(docx.getName(), "UTF-8").replace("+", "%20"));
        Files.copy(docx.toPath(), response.getOutputStream());
        response.getOutputStream().flush();
    }

    private static String sanitize(String name) {
        return name == null ? "report" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }
}
