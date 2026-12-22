package org.jeecg.modules.airag.shreport.task;

import com.alibaba.fastjson.JSONObject;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 资料独立报告任务接口：创建/查询/切换/修改识别信息/可选关联一张图流域。
 */
@Slf4j
@Tag(name = "山洪报告-资料报告任务")
@RestController
@RequestMapping("/sh/report/task")
public class ReportTaskController {

    @Autowired
    private ReportTaskService taskService;

    @Autowired
    private ShReportSessionStore sessionStore;

    @Operation(summary = "当前会话资料报告任务（不存在返回空）")
    @GetMapping("/current")
    public Result<Map<String, Object>> current(@RequestParam(required = false) String conversationId) {
        try {
            ReportTask task = taskService.currentForConversation(conversationId);
            return Result.OK(task == null ? null : taskService.toPublic(task));
        } catch (Exception e) {
            log.error("查询当前资料任务失败 conv={}", conversationId, e);
            return Result.error("查询失败：" + e.getMessage());
        }
    }

    @Operation(summary = "确保当前会话存在资料报告任务（可传报告名）")
    @PostMapping("/ensure")
    public Result<Map<String, Object>> ensure(@RequestBody(required = false) JSONObject body) {
        try {
            JSONObject b = body == null ? new JSONObject() : body;
            String conversationId = b.getString("conversationId");
            String userId = resolveUser(conversationId, b.getString("userId"));
            ReportTask task = taskService.ensureForConversation(conversationId, userId, b.getString("reportName"));
            return Result.OK(task == null ? null : taskService.toPublic(task));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("创建/获取资料任务失败", e);
            return Result.error("操作失败：" + e.getMessage());
        }
    }

    @Operation(summary = "新建资料报告任务并设为当前")
    @PostMapping("/create")
    public Result<Map<String, Object>> create(@RequestBody(required = false) JSONObject body) {
        try {
            JSONObject b = body == null ? new JSONObject() : body;
            String conversationId = b.getString("conversationId");
            String userId = resolveUser(conversationId, b.getString("userId"));
            ReportTask task = taskService.createTask(conversationId, userId, b.getString("reportName"));
            return Result.OK(task == null ? null : taskService.toPublic(task));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("新建资料任务失败", e);
            return Result.error("新建失败：" + e.getMessage());
        }
    }

    @Operation(summary = "切换会话当前资料任务")
    @PostMapping("/switch")
    public Result<Map<String, Object>> switchTask(@RequestBody JSONObject body) {
        try {
            String conversationId = body.getString("conversationId");
            String reportId = body.getString("reportId");
            if (reportId == null || reportId.isBlank()) {
                return Result.error("reportId 不能为空");
            }
            String userId = resolveUser(conversationId, body.getString("userId"));
            ReportTask task = taskService.switchTask(conversationId, reportId, userId);
            return Result.OK(taskService.toPublic(task));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("切换资料任务失败", e);
            return Result.error("切换失败：" + e.getMessage());
        }
    }

    @Operation(summary = "修改报告名/识别字段")
    @PostMapping("/update")
    public Result<Map<String, Object>> update(@RequestBody JSONObject body) {
        try {
            String reportId = body.getString("reportId");
            if (reportId == null || reportId.isBlank()) {
                return Result.error("reportId 不能为空");
            }
            ReportTask task = taskService.get(reportId);
            if (task == null) {
                return Result.error("资料报告任务不存在");
            }
            // 按会话校验归属（可选参数）
            String conv = body.getString("conversationId");
            if (conv != null && !conv.isBlank()
                    && task.getConversationId() != null && !conv.equals(task.getConversationId())) {
                return Result.error("无权修改其它会话的报告任务");
            }
            Integer year = body.get("surveyYear") == null ? null : body.getIntValue("surveyYear");
            ReportTask updated = taskService.updateTask(reportId, body.getString("reportName"),
                    body.getString("watershedName"), body.getString("countyName"), year,
                    body.getString("metaJson"));
            return Result.OK(taskService.toPublic(updated));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("修改资料任务失败", e);
            return Result.error("更新失败：" + e.getMessage());
        }
    }

    @Operation(summary = "可选关联一张图流域（hybrid 模式）")
    @PostMapping("/linkWatershed")
    public Result<Map<String, Object>> linkWatershed(@RequestBody JSONObject body) {
        try {
            String reportId = body.getString("reportId");
            if (reportId == null || reportId.isBlank()) {
                return Result.error("reportId 不能为空");
            }
            String lybm = body.getString("lybm");
            String lymc = body.getString("lymc");
            if (lybm == null || lybm.isBlank()) {
                lybm = body.getString("watershed") != null ? body.getString("watershed") : body.getString("wscd");
            }
            ReportTask task = taskService.linkWatershedByName(reportId, lybm, lymc);
            return Result.OK(taskService.toPublic(task));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("关联流域失败", e);
            return Result.error("关联失败：" + e.getMessage());
        }
    }

    @Operation(summary = "取消关联一张图流域（回到纯资料模式）")
    @PostMapping("/unlinkWatershed")
    public Result<Map<String, Object>> unlinkWatershed(@RequestBody JSONObject body) {
        try {
            String reportId = body.getString("reportId");
            if (reportId == null || reportId.isBlank()) {
                return Result.error("reportId 不能为空");
            }
            ReportTask task = taskService.unlinkWatershed(reportId);
            return Result.OK(taskService.toPublic(task));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("取消关联流域失败", e);
            return Result.error("操作失败：" + e.getMessage());
        }
    }

    @Operation(summary = "当前会话/用户的资料任务列表")
    @GetMapping("/list")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String conversationId) {
        try {
            String userId = resolveUser(conversationId, null);
            List<Map<String, Object>> out = new ArrayList<>();
            for (ReportTask t : taskService.listByConversation(conversationId, userId)) {
                out.add(taskService.toPublic(t));
            }
            return Result.OK(out);
        } catch (Exception e) {
            log.error("查询资料任务列表失败 conv={}", conversationId, e);
            return Result.error("查询失败：" + e.getMessage());
        }
    }

    private String resolveUser(String conversationId, String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit;
        }
        try {
            return sessionStore.resolveUser(conversationId);
        } catch (Exception e) {
            return null;
        }
    }
}