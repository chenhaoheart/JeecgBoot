package org.jeecg.modules.airag.shreport.task;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.shreport.component.ShReportSessionStore;
import org.jeecg.modules.airag.shreport.mapper.ShReportPgMapper;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 资料报告任务服务：当前任务、切换归属校验、可选关联流域、批次解析。
 */
class ReportTaskServiceTest {

    private ReportTaskService service;
    private ShReportPgQueryService pgQuery;
    private ShReportSessionStore sessionStore;
    private ShReportPgMapper pgMapper;

    @BeforeEach
    void setUp() {
        pgQuery = mock(ShReportPgQueryService.class);
        sessionStore = mock(ShReportSessionStore.class);
        pgMapper = mock(ShReportPgMapper.class);
        service = new ReportTaskService();
        ReflectionTestUtils.setField(service, "pgQuery", pgQuery);
        ReflectionTestUtils.setField(service, "sessionStore", sessionStore);
        ReflectionTestUtils.setField(service, "pgMapper", pgMapper);
    }

    @Test
    void currentForConversationPrefersContextReportId() {
        JSONObject ctx = new JSONObject(true);
        ctx.put("reportId", "RPT001");
        when(sessionStore.get("c1")).thenReturn(ctx);
        when(pgQuery.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(taskRow(
                "RPT001", "北川河020小流域", "material", "c1", "BM1", null, null)));

        ReportTask task = service.currentForConversation("c1");
        assertNotNull(task);
        assertEquals("RPT001", task.getReportId());
        assertEquals("北川河020小流域", task.getReportName());
        assertEquals("material", task.getMode());
    }

    @Test
    void switchTaskRejectsOtherConversation() {
        when(pgQuery.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(taskRow(
                "RPT001", "北川河020小流域", "material", "c2", "BM1", null, null)));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.switchTask("c1", "RPT001", "u1"));
        assertTrue(ex.getMessage().contains("其它会话"));
    }

    @Test
    void linkWatershedValidatesWatershedExistsAndSwitchesHybrid() {
        boolean[] hybrid = {false};
        when(pgQuery.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> List.of(taskRow(
                "RPT001", "北川河020小流域", hybrid[0] ? "hybrid" : "material", "c1", "BM1",
                hybrid[0] ? "WFD001" : null, hybrid[0] ? "北川河020小流域" : null)));
        when(pgQuery.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("SET mode=?")) {
                hybrid[0] = true;
            }
            return 1;
        });
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("wscd", "WFD001");
        row.put("wsnm", "北川河020小流域");
        row.put("alias_name", "北川河");
        when(pgMapper.selectWatershedByCode("WFD001")).thenReturn(row);

        ReportTask linked = service.linkWatershed("RPT001", "WFD001", null);
        assertNotNull(linked);
        assertEquals("hybrid", linked.getMode());
        verify(pgQuery).update(anyString(), eq("hybrid"), eq("WFD001"), eq("北川河流域"), eq("RPT001"));
    }

    @Test
    void linkWatershedRejectsUnknownCode() {
        when(pgQuery.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(taskRow(
                "RPT001", "北川河020小流域", "material", "c1", "BM1", null, null)));
        when(pgMapper.selectWatershedByCode("NOPE")).thenReturn(Map.of());
        assertThrows(IllegalArgumentException.class,
                () -> service.linkWatershed("RPT001", "NOPE", null));
    }

    @Test
    void resolveBatchNoUsesTaskActiveBatch() {
        when(pgQuery.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(taskRow(
                "RPT001", "北川河020小流域", "material", "c1", "BM999", null, null)));
        assertEquals("BM999", service.resolveBatchNo("RPT001", null));
        assertEquals("BM_explicit", service.resolveBatchNo("RPT001", "BM_explicit"));
    }

    @Test
    void displayNameFallsBackWhenReportNameBlank() {
        ReportTask task = new ReportTask();
        task.setReportId("RPT001");
        assertTrue(ReportTaskService.displayName(task).startsWith("资料报告_"));
    }

    private static Map<String, Object> taskRow(String reportId, String reportName, String mode,
                                               String conversationId, String activeBatch, String lybm, String lymc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", 1L);
        m.put("report_id", reportId);
        m.put("report_name", reportName);
        m.put("watershed_name", reportName);
        m.put("county_name", "大通");
        m.put("survey_year", 2025);
        m.put("mode", mode);
        m.put("lybm", lybm);
        m.put("lymc", lymc);
        m.put("conversation_id", conversationId);
        m.put("active_batch_no", activeBatch);
        m.put("status", "draft");
        m.put("meta_json", null);
        m.put("create_by", "u1");
        m.put("create_time", null);
        m.put("update_time", null);
        m.put("deleted", 0);
        return m;
    }
}