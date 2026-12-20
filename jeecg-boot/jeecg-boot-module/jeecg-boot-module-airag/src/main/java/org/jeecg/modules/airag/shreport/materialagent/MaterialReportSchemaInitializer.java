package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.shreport.service.ShReportPgQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 资料报告 Agent 表结构初始化：幂等建表/补列/索引（PostgreSQL）。
 * 不触碰 airag_flow 等 ai_flow 表。
 */
@Slf4j
@Component
public class MaterialReportSchemaInitializer {

    @Autowired
    private ShReportPgQueryService pgQuery;

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        try {
            pgQuery.execute("CREATE TABLE IF NOT EXISTS sh_report_material_chunk ("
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
            pgQuery.execute("CREATE INDEX IF NOT EXISTS idx_sh_material_chunk_material "
                    + "ON sh_report_material_chunk (material_id)");
            pgQuery.execute("CREATE TABLE IF NOT EXISTS sh_report_material_evidence ("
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
            pgQuery.execute("CREATE INDEX IF NOT EXISTS idx_sh_material_evidence_material "
                    + "ON sh_report_material_evidence (material_id)");
            pgQuery.execute("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_status TEXT DEFAULT 'pending'");
            pgQuery.execute("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analysis_version TEXT");
            pgQuery.execute("ALTER TABLE sh_report_material ADD COLUMN IF NOT EXISTS analyzed_at TIMESTAMP");
            pgQuery.execute("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS gen_engine TEXT");
            pgQuery.execute("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS agent_ver TEXT");
            pgQuery.execute("ALTER TABLE sh_report_chapter ADD COLUMN IF NOT EXISTS citation_json TEXT");
            log.info("资料报告 Agent 表结构就绪");
        } catch (Exception e) {
            log.warn("资料报告 Agent 表结构初始化失败: {}", e.getMessage());
        }
    }
}