package org.jeecg.modules.airag.shreport.task;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.mapper.ShReportPgMapper;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 资料独立报告任务服务：任务创建/切换/查询、报告元信息维护、可选关联一张图流域、批次解析。
 * <p>
 * 兼容约束：
 * - report_id 可空（旧流域资料/章节保持 lybm 身份）；
 * - 旧会话 reportContext 无 reportId 时保持原流域逻辑，不强制创建任务；
 * - 关联一张图流域只是可选增强，mode=hybrid 时才启用实测数据包。
 */
@Slf4j
@Service
public class ReportTaskService {

    @Autowired
    private ShReportPgQueryService pgQuery;

    @Autowired
    private ShReportSessionStore sessionStore;

    @Autowired(required = false)
    private ShReportPgMapper pgMapper;

    /** 灰度开关：关闭后不再自动创建资料任务（旧流域模式保持可用） */
    @org.springframework.beans.factory.annotation.Value("${shreport.material-task.enabled:true}")
    private boolean enabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    // ==================================================== 查询

    public ReportTask get(String reportId) {
        if (blank(reportId)) {
            return null;
        }
        List<Map<String, Object>> rows = pgQuery.queryForList(
                "SELECT id, report_id, report_name, watershed_name, county_name, survey_year, mode, lybm, lymc, "
                        + "conversation_id, active_batch_no, status, meta_json, create_by, create_time, update_time, deleted "
                        + "FROM sh_report_task WHERE report_id=? AND deleted=0", reportId.trim());
        return rows.isEmpty() ? null : toTask(rows.get(0));
    }

    /** 当前会话选中的任务：优先 reportContext.reportId，其次会话最近更新的任务 */
    public ReportTask currentForConversation(String conversationId) {
        if (blank(conversationId)) {
            return null;
        }
        JSONObject ctx = safeContext(conversationId);
        if (ctx != null) {
            String rid = ctx.getString("reportId");
            if (!blank(rid)) {
                ReportTask t = get(rid);
                if (t != null) {
                    return t;
                }
            }
        }
        try {
            List<Map<String, Object>> rows = pgQuery.queryForList(
                    "SELECT id, report_id, report_name, watershed_name, county_name, survey_year, mode, lybm, lymc, "
                            + "conversation_id, active_batch_no, status, meta_json, create_by, create_time, update_time, deleted "
                            + "FROM sh_report_task WHERE conversation_id=? AND deleted=0 "
                            + "ORDER BY update_time DESC NULLS LAST, create_time DESC LIMIT 1",
                    conversationId);
            return rows.isEmpty() ? null : toTask(rows.get(0));
        } catch (Exception e) {
            log.debug("查询会话资料任务失败 conv={}: {}", conversationId, e.getMessage());
            return null;
        }
    }

    public List<ReportTask> listByConversation(String conversationId, String userId) {
        List<ReportTask> out = new ArrayList<>();
        if (blank(conversationId)) {
            return out;
        }
        try {
            List<Map<String, Object>> rows = blank(userId)
                    ? pgQuery.queryForList(
                    "SELECT id, report_id, report_name, watershed_name, county_name, survey_year, mode, lybm, lymc, "
                            + "conversation_id, active_batch_no, status, meta_json, create_by, create_time, update_time, deleted "
                            + "FROM sh_report_task WHERE conversation_id=? AND deleted=0 "
                            + "ORDER BY update_time DESC NULLS LAST, create_time DESC",
                    conversationId)
                    : pgQuery.queryForList(
                    "SELECT id, report_id, report_name, watershed_name, county_name, survey_year, mode, lybm, lymc, "
                            + "conversation_id, active_batch_no, status, meta_json, create_by, create_time, update_time, deleted "
                            + "FROM sh_report_task WHERE conversation_id=? AND deleted=0 "
                            + "AND (create_by IS NULL OR create_by='' OR create_by=?) "
                            + "ORDER BY update_time DESC NULLS LAST, create_time DESC",
                    conversationId, userId);
            for (Map<String, Object> r : rows) {
                out.add(toTask(r));
            }
        } catch (Exception e) {
            log.debug("查询会话资料任务列表失败 conv={}: {}", conversationId, e.getMessage());
        }
        return out;
    }

    // ==================================================== 创建 / 切换

    public ReportTask ensureForConversation(String conversationId, String userId, String reportName) {
        if (!enabled) {
            return null;
        }
        if (blank(conversationId)) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        ReportTask cur = currentForConversation(conversationId);
        if (cur != null) {
            JSONObject ctx = safeContext(conversationId);
            if (ctx == null || blank(ctx.getString("reportId"))) {
                activateContext(cur);
            }
            if (!blank(reportName) && blank(cur.getReportName())) {
                return updateTask(cur.getReportId(), reportName, null, null, null);
            }
            return cur;
        }
        return createTaskInternal(conversationId, userId, reportName, true);
    }

    /** 新建独立任务（旧任务保留），并设为当前会话任务 */
    public ReportTask createTask(String conversationId, String userId, String reportName) {
        if (blank(conversationId)) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        return createTaskInternal(conversationId, userId, reportName, true);
    }

    private ReportTask createTaskInternal(String conversationId, String userId, String reportName, boolean activate) {
        String reportId = "RPT" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        String batchNo = "BM" + System.currentTimeMillis() + String.format("%02d", (int) (Math.random() * 100));
        pgQuery.update(
                "INSERT INTO sh_report_task (report_id, report_name, mode, conversation_id, active_batch_no, status, "
                        + "create_by, create_time, update_time, deleted) VALUES (?,?,?,?,?,?,?,NOW(),NOW(),0)",
                reportId, blankToNull(reportName), ReportTask.MODE_MATERIAL, conversationId, batchNo,
                ReportTask.STATUS_DRAFT, blankToNull(userId));
        ReportTask task = get(reportId);
        if (activate) {
            activateContext(task == null ? taskOf(reportId, reportName, batchNo, conversationId) : task);
        }
        return task;
    }

    private ReportTask taskOf(String reportId, String reportName, String batchNo, String conversationId) {
        ReportTask t = new ReportTask();
        t.setReportId(reportId);
        t.setReportName(reportName);
        t.setMode(ReportTask.MODE_MATERIAL);
        t.setActiveBatchNo(batchNo);
        t.setConversationId(conversationId);
        t.setStatus(ReportTask.STATUS_DRAFT);
        return t;
    }

    public ReportTask switchTask(String conversationId, String reportId, String userId) {
        if (blank(conversationId)) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        ReportTask task = get(reportId);
        if (task == null) {
            throw new IllegalArgumentException("资料报告任务不存在：" + reportId);
        }
        if (!blank(task.getConversationId()) && !task.getConversationId().equals(conversationId)) {
            throw new IllegalArgumentException("不能切换到其它会话的报告任务");
        }
        if (!blank(userId) && !blank(task.getCreateBy()) && !task.getCreateBy().equals(userId)) {
            throw new IllegalArgumentException("无权访问该报告任务");
        }
        activateContext(task);
        return task;
    }

    /** 把任务写入会话 reportContext，并清理旧流域/旧提纲上下文，避免两模式字段同时生效 */
    private void activateContext(ReportTask task) {
        if (task == null || blank(task.getConversationId())) {
            return;
        }
        try {
            JSONObject ctx = sessionStore.getOrCreate(task.getConversationId(), task.getActiveBatchNo());
            if (ctx == null) {
                ctx = new JSONObject(true);
            }
            ctx.put("reportId", task.getReportId());
            if (task.getReportName() != null) {
                ctx.put("reportName", task.getReportName());
            } else {
                ctx.remove("reportName");
            }
            ctx.put("reportMode", task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL);
            ctx.put("activeBatchNo", task.getActiveBatchNo());
            ctx.put("batchNo", task.getActiveBatchNo());
            if (task.isHybrid()) {
                ctx.put("lybm", task.getLybm());
                ctx.put("lymc", task.getLymc());
                ctx.put("wsmc", task.getLymc());
            } else {
                ctx.remove("lybm");
                ctx.remove("lymc");
                ctx.remove("wsmc");
            }
            ctx.remove("outline");
            ctx.remove("pendingOutline");
            ctx.remove("pendingAction");
            ctx.remove("pendingMaterialOutline");
            ctx.remove("materialAgent");
            sessionStore.save(task.getConversationId(), ctx);
        } catch (Exception e) {
            log.debug("切换资料报告任务时更新会话上下文失败 task={}: {}", task.getReportId(), e.getMessage());
        }
    }

    // ==================================================== 更新 / 关联流域

    public ReportTask updateTask(String reportId, String reportName, String watershedName,
                                 String countyName, Integer surveyYear) {
        return updateTask(reportId, reportName, watershedName, countyName, surveyYear, null);
    }

    public ReportTask updateTask(String reportId, String reportName, String watershedName,
                                 String countyName, Integer surveyYear, String metaJson) {
        ReportTask task = get(reportId);
        if (task == null) {
            throw new IllegalArgumentException("资料报告任务不存在：" + reportId);
        }
        String newName = reportName == null ? task.getReportName() : blankToNull(reportName);
        String newWs = watershedName == null ? task.getWatershedName() : blankToNull(watershedName);
        String newCounty = countyName == null ? task.getCountyName() : blankToNull(countyName);
        Integer newYear = surveyYear == null ? task.getSurveyYear() : surveyYear;
        String newMeta = metaJson == null ? task.getMetaJson() : metaJson;
        pgQuery.update(
                "UPDATE sh_report_task SET report_name=?, watershed_name=?, county_name=?, survey_year=?, meta_json=?, "
                        + "update_time=NOW() WHERE report_id=? AND deleted=0",
                newName, newWs, newCounty, newYear, newMeta, reportId);
        ReportTask updated = get(reportId);
        syncCurrentContext(updated);
        return updated;
    }

    public void updateStatus(String reportId, String status) {
        if (blank(reportId) || blank(status)) {
            return;
        }
        try {
            pgQuery.update("UPDATE sh_report_task SET status=?, update_time=NOW() WHERE report_id=? AND deleted=0",
                    status, reportId);
        } catch (Exception e) {
            log.debug("更新资料任务状态失败 task={}: {}", reportId, e.getMessage());
        }
    }

    /** 可选关联一张图流域：校验 wscd 存在，任务切到 hybrid 模式 */
    public ReportTask linkWatershed(String reportId, String lybm, String lymc) {
        if (blank(lybm)) {
            throw new IllegalArgumentException("流域编码不能为空");
        }
        ReportTask task = get(reportId);
        if (task == null) {
            throw new IllegalArgumentException("资料报告任务不存在：" + reportId);
        }
        Map<String, Object> row = null;
        if (pgMapper != null) {
            try {
                row = pgMapper.selectWatershedByCode(lybm);
            } catch (Exception e) {
                log.debug("校验流域编码失败 lybm={}: {}", lybm, e.getMessage());
            }
        }
        if (row == null || row.isEmpty()) {
            throw new IllegalArgumentException("一张图流域库中不存在该流域：" + lybm);
        }
        String name = blank(lymc)
                ? org.jeecg.modules.airag.shreport.service.ShReportPgQueryService.displayName(
                row.get("wsnm"), row.get("alias_name"))
                : lymc;
        // 若未传 lybm/名称且该流域在库中别名命中，也允许按名称反查
        pgQuery.update(
                "UPDATE sh_report_task SET mode=?, lybm=?, lymc=?, update_time=NOW() WHERE report_id=? AND deleted=0",
                ReportTask.MODE_HYBRID, lybm, name, reportId);
        ReportTask updated = get(reportId);
        syncCurrentContext(updated);
        return updated;
    }

    /** 按流域名称或编码关联：优先编码精确命中，其次按名称模糊命中唯一流域 */
    public ReportTask linkWatershedByName(String reportId, String nameOrCode, String lymc) {
        if (blank(nameOrCode)) {
            throw new IllegalArgumentException("流域名称或编码不能为空");
        }
        if (pgMapper == null) {
            return linkWatershed(reportId, nameOrCode, lymc);
        }
        Map<String, Object> row = null;
        try {
            row = pgMapper.selectWatershedByCode(nameOrCode);
            if (row != null && !row.isEmpty()) {
                return linkWatershed(reportId, nameOrCode, lymc);
            }
            List<Map<String, Object>> hits = pgMapper.selectWatershedsExact(nameOrCode);
            if (hits == null || hits.isEmpty()) {
                hits = pgMapper.selectWatershedsLike("%" + nameOrCode + "%", "%" + nameOrCode + "%");
            }
            if (hits != null && !hits.isEmpty()) {
                row = hits.get(0);
            }
        } catch (Exception e) {
            log.debug("按名称解析流域失败 name={}: {}", nameOrCode, e.getMessage());
        }
        if (row == null || row.isEmpty()) {
            throw new IllegalArgumentException("一张图流域库中未找到该流域：" + nameOrCode);
        }
        String code = str(row.get("wscd"));
        String resolvedName = blank(lymc)
                ? org.jeecg.modules.airag.shreport.service.ShReportPgQueryService.displayName(
                row.get("wsnm"), row.get("alias_name"))
                : lymc;
        return linkWatershed(reportId, code, resolvedName);
    }

    /** 取消关联回到纯资料模式；已生成章节保留，重新生成按纯资料模式处理 */
    public ReportTask unlinkWatershed(String reportId) {
        ReportTask task = get(reportId);
        if (task == null) {
            throw new IllegalArgumentException("资料报告任务不存在：" + reportId);
        }
        pgQuery.update(
                "UPDATE sh_report_task SET mode=?, lybm=NULL, lymc=NULL, update_time=NOW() WHERE report_id=? AND deleted=0",
                ReportTask.MODE_MATERIAL, reportId);
        ReportTask updated = get(reportId);
        syncCurrentContext(updated);
        return updated;
    }

    /** 识别结果回写：仅填充空字段或显式覆盖，避免覆盖用户手工修改 */
    public ReportTask applyInferredMeta(String reportId, String reportName, String watershedName,
                                        String countyName, Integer surveyYear, String metaJson, boolean overwrite) {
        ReportTask task = get(reportId);
        if (task == null) {
            return null;
        }
        String name = (!overwrite && !blank(task.getReportName())) ? task.getReportName()
                : (!blank(reportName) ? reportName : task.getReportName());
        String ws = (!overwrite && !blank(task.getWatershedName())) ? task.getWatershedName()
                : (!blank(watershedName) ? watershedName : task.getWatershedName());
        String county = (!overwrite && !blank(task.getCountyName())) ? task.getCountyName()
                : (!blank(countyName) ? countyName : task.getCountyName());
        Integer year = (!overwrite && task.getSurveyYear() != null) ? task.getSurveyYear() : surveyYear;
        String meta = metaJson == null ? task.getMetaJson() : metaJson;
        pgQuery.update(
                "UPDATE sh_report_task SET report_name=?, watershed_name=?, county_name=?, survey_year=?, meta_json=?, "
                        + "update_time=NOW() WHERE report_id=? AND deleted=0",
                name, ws, county, year, meta, reportId);
        ReportTask updated = get(reportId);
        syncCurrentContext(updated);
        return updated;
    }

    /** 任务若为会话当前任务，把展示字段同步回 reportContext */
    private void syncCurrentContext(ReportTask task) {
        if (task == null || blank(task.getConversationId())) {
            return;
        }
        try {
            JSONObject ctx = sessionStore.get(task.getConversationId());
            if (ctx == null) {
                return;
            }
            String rid = ctx.getString("reportId");
            if (blank(rid) || !rid.equals(task.getReportId())) {
                return;
            }
            if (task.getReportName() != null) {
                ctx.put("reportName", task.getReportName());
            }
            ctx.put("reportMode", task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL);
            ctx.put("activeBatchNo", task.getActiveBatchNo());
            if (task.isHybrid()) {
                ctx.put("lybm", task.getLybm());
                ctx.put("lymc", task.getLymc());
                ctx.put("wsmc", task.getLymc());
            } else {
                ctx.remove("lybm");
                ctx.remove("lymc");
                ctx.remove("wsmc");
            }
            sessionStore.save(task.getConversationId(), ctx);
        } catch (Exception e) {
            log.debug("同步资料任务上下文失败 task={}: {}", task.getReportId(), e.getMessage());
        }
    }

    // ==================================================== 批次

    /** 资料任务批次：显式传入优先，否则 task.active_batch_no；缺失时新建 BM 批次并落库 */
    public String resolveBatchNo(String reportId, String batchNo) {
        if (!blank(batchNo)) {
            return batchNo.trim();
        }
        if (blank(reportId)) {
            return null;
        }
        ReportTask task = get(reportId);
        if (task != null && !blank(task.getActiveBatchNo())) {
            return task.getActiveBatchNo();
        }
        String created = "BM" + System.currentTimeMillis() + String.format("%02d", (int) (Math.random() * 100));
        try {
            pgQuery.update("UPDATE sh_report_task SET active_batch_no=?, update_time=NOW() WHERE report_id=? AND deleted=0",
                    created, reportId);
        } catch (Exception e) {
            log.debug("生成资料任务批次失败 task={}: {}", reportId, e.getMessage());
        }
        return created;
    }

    /** 读取任务 meta_json（解析失败返回空对象） */
    public JSONObject meta(ReportTask task) {
        if (task == null || blank(task.getMetaJson())) {
            return new JSONObject(true);
        }
        try {
            JSONObject o = JSON.parseObject(task.getMetaJson());
            return o == null ? new JSONObject(true) : o;
        } catch (Exception e) {
            return new JSONObject(true);
        }
    }

    /** 任务返回给前端的展示名：report_name 为空时使用兜底名 */
    public static String displayName(ReportTask task) {
        if (task == null) {
            return "";
        }
        if (!blank(task.getReportName())) {
            return task.getReportName();
        }
        if (!blank(task.getWatershedName())) {
            return task.getWatershedName();
        }
        if (!blank(task.getLymc())) {
            return task.getLymc();
        }
        return "资料报告_" + new SimpleDateFormat("yyyyMMdd_HHmm").format(new Date());
    }

    public Map<String, Object> toPublic(ReportTask task) {
        if (task == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", task.getId());
        m.put("reportId", task.getReportId());
        m.put("reportName", displayName(task));
        m.put("watershedName", task.getWatershedName());
        m.put("countyName", task.getCountyName());
        m.put("surveyYear", task.getSurveyYear());
        m.put("mode", task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL);
        m.put("reportMode", task.isHybrid() ? ReportTask.MODE_HYBRID : ReportTask.MODE_MATERIAL);
        m.put("lybm", task.getLybm());
        m.put("lymc", task.getLymc());
        m.put("conversationId", task.getConversationId());
        m.put("activeBatchNo", task.getActiveBatchNo());
        m.put("batchNo", task.getActiveBatchNo());
        m.put("status", task.getStatus());
        m.put("metaJson", task.getMetaJson());
        m.put("createBy", task.getCreateBy());
        m.put("createTime", task.getCreateTime());
        m.put("updateTime", task.getUpdateTime());
        return m;
    }

    private JSONObject safeContext(String conversationId) {
        try {
            return sessionStore.get(conversationId);
        } catch (Exception e) {
            return null;
        }
    }

    private static ReportTask toTask(Map<String, Object> r) {
        if (r == null) {
            return null;
        }
        ReportTask t = new ReportTask();
        Object id = r.get("id");
        if (id instanceof Number n) {
            t.setId(n.longValue());
        }
        t.setReportId(str(r.get("report_id")));
        t.setReportName(blankToNull(str(r.get("report_name"))));
        t.setWatershedName(blankToNull(str(r.get("watershed_name"))));
        t.setCountyName(blankToNull(str(r.get("county_name"))));
        Object y = r.get("survey_year");
        if (y instanceof Number n) {
            t.setSurveyYear(n.intValue());
        } else if (!blank(str(y))) {
            try {
                t.setSurveyYear(Integer.parseInt(str(y).trim()));
            } catch (NumberFormatException ignore) {
            }
        }
        t.setMode(blank(str(r.get("mode"))) ? ReportTask.MODE_MATERIAL : str(r.get("mode")));
        t.setLybm(blankToNull(str(r.get("lybm"))));
        t.setLymc(blankToNull(str(r.get("lymc"))));
        t.setConversationId(str(r.get("conversation_id")));
        t.setActiveBatchNo(blankToNull(str(r.get("active_batch_no"))));
        t.setStatus(str(r.get("status")));
        t.setMetaJson(blankToNull(str(r.get("meta_json"))));
        t.setCreateBy(blankToNull(str(r.get("create_by"))));
        t.setCreateTime(r.get("create_time"));
        t.setUpdateTime(r.get("update_time"));
        Object d = r.get("deleted");
        t.setDeleted(d instanceof Number n ? n.intValue() : 0);
        return t;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return blank(s) ? null : s.trim();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}