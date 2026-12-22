package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 资料报告 Agent / 资料报告任务表结构初始化：幂等建表/补列/索引（PostgreSQL）。
 * 不触碰 airag_flow 等 ai_flow 表。
 */
@Slf4j
@Component
public class MaterialReportSchemaInitializer {

    @Autowired
    private ShReportPgQueryService pgQuery;

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        exec("CREATE TABLE IF NOT EXISTS sh_report_material_chunk ("
                + "id BIGSERIAL PRIMARY KEY, "
                + "material_id BIGINT NOT NULL, "
                + "chunk_no INT, "
                + "page_no INT, "
                + "sheet_name TEXT, "
                + "char_start INT, "
                + "char_end INT, "
                + "content TEXT, "
                + "token_estimate INT, "
                + "create_time TIMESTAMP DEFAULT now())");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_material_chunk_material "
                + "ON sh_report_material_chunk (material_id)");
        exec("CREATE TABLE IF NOT EXISTS sh_report_material_evidence ("
                + "id BIGSERIAL PRIMARY KEY, "
                + "material_id BIGINT NOT NULL, "
                + "chunk_id BIGINT, "
                + "chapter_nos TEXT, "
                + "fact_type TEXT, "
                + "fact_key TEXT, "
                + "fact_value TEXT, "
                + "unit TEXT, "
                + "year INT, "
                + "quote TEXT, "
                + "source_anchor TEXT, "
                + "confidence DOUBLE PRECISION, "
                + "content_hash TEXT, "
                + "create_time TIMESTAMP DEFAULT now())");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_material_evidence_material "
                + "ON sh_report_material_evidence (material_id)");

        // ==================================================== 资料独立报告任务表
        exec("CREATE TABLE IF NOT EXISTS sh_report_task ("
                + "id BIGSERIAL PRIMARY KEY, "
                + "report_id TEXT NOT NULL UNIQUE, "
                + "report_name TEXT, "
                + "watershed_name TEXT, "
                + "county_name TEXT, "
                + "survey_year INT, "
                + "mode TEXT DEFAULT 'material', "
                + "lybm TEXT, "
                + "lymc TEXT, "
                + "conversation_id TEXT, "
                + "active_batch_no TEXT, "
                + "status TEXT DEFAULT 'draft', "
                + "meta_json TEXT, "
                + "create_by TEXT, "
                + "create_time TIMESTAMP DEFAULT now(), "
                + "update_time TIMESTAMP DEFAULT now(), "
                + "deleted INT DEFAULT 0)");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_report_task_conv ON sh_report_task (conversation_id)");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_report_task_owner ON sh_report_task (create_by)");

        // ==================================================== 已有表增量字段
        exec("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_status TEXT DEFAULT 'pending'");
        exec("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_version TEXT");
        exec("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analyzed_at TIMESTAMP");
        exec("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS report_id TEXT");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_report_material_report ON sh_report_material (report_id)");

        exec("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS gen_engine TEXT");
        exec("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS agent_ver TEXT");
        exec("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS citation_json TEXT");
        exec("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS report_id TEXT");
        exec("CREATE INDEX IF NOT EXISTS idx_sh_report_chapter_report "
                + "ON sh_report_chapter (report_id, batch_no, chapter_no)");

        exec("ALTER TABLE sh_report_qc_issue ADD COLUMN IF NOT EXISTS report_id TEXT");
        exec("ALTER TABLE sh_report_metric ADD COLUMN IF NOT EXISTS report_id TEXT");
        log.info("资料报告 Agent / 资料报告任务表结构就绪");
    }

    private void exec(String sql) {
        try {
            pgQuery.execute(sql);
        } catch (Exception e) {
            log.warn("资料报告表结构语句执行失败（已跳过）：{} -> {}", sql.substring(0, Math.min(80, sql.length())), e.getMessage());
        }
    }
}