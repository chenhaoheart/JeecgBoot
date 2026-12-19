package org.jeecg.modules.airag.shreport.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 调查数据 MCP 只读查询的 SQL 校验回归用例
 */
class ShReportDataMcpServiceTest {

    @Test
    void allowsSelectAndWithQueries() {
        assertEquals("SELECT count(*) FROM sh_survey_object",
                ShReportDataMcpService.validateReadOnlySql(" SELECT count(*) FROM sh_survey_object; "));
        String with = ShReportDataMcpService.validateReadOnlySql(
                "WITH w AS (SELECT wscd FROM sh_map_watershed) SELECT count(*) FROM sh_survey_object o JOIN w ON o.wscd = w.wscd");
        assertTrue(with.startsWith("WITH"));
        assertTrue(ShReportDataMcpService.validateReadOnlySql(
                "SELECT count(*) FROM sh_survey_object o JOIN sh_map_watershed w ON o.wscd = w.wscd").startsWith("SELECT"));
    }

    @Test
    void rejectsWriteMultiStatementAndSystemTables() {
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("DELETE FROM sh_survey_object"));
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("SELECT 1; DROP TABLE sh_survey_object"));
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("SELECT * FROM pg_user"));
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("SELECT 1 -- comment"));
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("SELECT * FROM sys_user"));
        assertThrows(IllegalArgumentException.class, () -> ShReportDataMcpService.validateReadOnlySql("  "));
    }
}