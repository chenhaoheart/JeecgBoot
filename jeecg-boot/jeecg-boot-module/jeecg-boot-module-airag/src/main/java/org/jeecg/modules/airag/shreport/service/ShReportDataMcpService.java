package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 山洪调查成果库的 MCP 数据查询工具实现（只读）。
 * 不再预置固定类别的 SQL：由模型按用户问题自行编写 SELECT，只用这里的只读校验、表白名单和限行保护兜底。
 * 暴露给模型的两个工具见 {@link org.jeecg.modules.airag.shreport.controller.ShReportDataMcpController}。
 */
@Slf4j
@Service
public class ShReportDataMcpService {

    /** 单次最多返回给模型的行数 */
    static final int MAX_ROWS = 200;
    /** 单次查询超时（秒） */
    private static final int QUERY_TIMEOUT_SECONDS = 15;
    /** 单元格文本最大长度，避免一个字段把工具结果撑爆 */
    private static final int MAX_CELL_CHARS = 300;

    private static final Pattern SELECT_OR_WITH = Pattern.compile("(?is)^\\s*(select|with)\\b");
    private static final Pattern FORBIDDEN_WORDS = Pattern.compile(
            "(?i)\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|copy|call|do|execute|vacuum|analyze"
                    + "|comment|set|reset|begin|commit|rollback|savepoint|lock|listen|notify|merge|refresh|cluster|reindex"
                    + "|security|prepare|deallocate|discard|into|pg_sleep|set_config|current_setting"
                    + "|dblink|lo_import|lo_export|lo_unlink)\\b");
    private static final Pattern SYSTEM_SCHEMA = Pattern.compile("(?i)\\b(pg_[a-z0-9_]+|information_schema|pg_catalog)\\b");
    private static final Pattern TABLE_REF = Pattern.compile("(?i)\\b(?:from|join)\\s+([a-zA-Z_][a-zA-Z0-9_]*)");
    private static final Pattern CTE_NAME = Pattern.compile("(?i)(?:^|,|\\(|\\bwith\\b|\\brecursive\\b)\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*(?:\\([^()]*\\))?\\s+as\\s*\\(");

    /** 表说明：让模型知道表和常用字段的业务含义（列本身来自 information_schema 动态读取） */
    private static final Map<String, String> TABLE_NOTES = new LinkedHashMap<>();

    static {
        TABLE_NOTES.put("sh_map_watershed",
                "小流域边界表。wscd 流域编码；wsnm 流域全称；alias_name 别名/简称（用户常直接说简称，如「吕家河」「大崖沟」）；wsarea 面积；wsslp 比降；river_name 所属河流；jizhen_count 集镇数；village_count 村庄数；gully_count 沟道数。");
        TABLE_NOTES.put("sh_survey_object",
                "防治对象（受山洪威胁的居民户、学校、医院、企事业单位等）明细。fnm 对象名称；ftp 对象类型；county_name 县区；town_name 乡镇；pcount 人口；rvnm 所在河流；wscd 所在小流域编码（关联 sh_map_watershed.wscd）；wsnm 所在流域；risk_flags 风险隐患标签数组（壅水/漫流/泥石流/滑坡/沟滩占地/束窄/改道等）；lgtd/lttd 经纬度。");
        TABLE_NOTES.put("sh_map_hazard_point",
                "隐患点表。name 隐患点名称；hz_type 隐患类型；rvname 河流；wscd 流域编码；fcd/fnm 所在村；lgtd/lttd 经纬度。");
        TABLE_NOTES.put("sh_map_danger_zone", "危险区。name 名称；adcd 行政区划代码；wscd 流域编码。");
        TABLE_NOTES.put("sh_map_prevention_area", "防治区。obj_name 对象名称；obj_type 类型；pcount 人口；wscd 流域编码。");
        TABLE_NOTES.put("sh_survey_gully", "沟滩占地调查。name 名称；stype 类型；zsmj 占地；wsnm/wscd 流域；county_name/town_name 县区乡镇。");
        TABLE_NOTES.put("sh_survey_road",
                "跨沟道路桥涵坝调查。name 名称；stype 类型；channelw/channeld 沟道宽/深；obstruction_area_ratio 阻水比；backwater_objname 壅水对象；burst_objname 溃决对象；overflow_objname 漫溢对象；wsnm/wscd 流域。");
        TABLE_NOTES.put("sh_report_chapter",
                "报告章节表。batch_no 批次；chapter_no 章节号；chapter_name 章节名称；content 正文；status 状态；lybm 流域编码；lymc 流域名称。");
    }

    @Autowired
    private ShReportPgQueryService pgQueryService;

    /**
     * 返回可查询的表和字段（列从数据库动态读取，附业务说明）
     */
    public String describeTables() {
        List<Map<String, Object>> rows = pgQueryService.queryForList(
                "SELECT table_name, column_name, data_type FROM information_schema.columns "
                        + "WHERE table_schema = current_schema() "
                        + "AND (table_name LIKE 'sh_survey_%' OR table_name LIKE 'sh_map_%' OR table_name = 'sh_report_chapter') "
                        + "ORDER BY table_name, ordinal_position");
        Map<String, JSONObject> tables = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String name = String.valueOf(row.get("table_name"));
            JSONObject table = tables.computeIfAbsent(name, key -> {
                JSONObject t = new JSONObject(true);
                t.put("name", key);
                if (TABLE_NOTES.containsKey(key)) {
                    t.put("description", TABLE_NOTES.get(key));
                }
                t.put("columns", new JSONArray());
                return t;
            });
            JSONObject column = new JSONObject(true);
            column.put("name", String.valueOf(row.get("column_name")));
            column.put("type", String.valueOf(row.get("data_type")));
            table.getJSONArray("columns").add(column);
        }
        JSONObject out = new JSONObject(true);
        out.put("tables", new JSONArray(new ArrayList<>(tables.values())));
        return out.toJSONString();
    }

    /**
     * 执行模型生成的只读查询；错误以 {"ok":false,"error":...} 返回给模型，便于模型修正后重试
     */
    public String queryData(String sql) {
        JSONObject out = new JSONObject(true);
        try {
            String safeSql = validateReadOnlySql(sql);
            String wrapped = "SELECT * FROM (" + safeSql + ") AS _shreport_q LIMIT " + (MAX_ROWS + 1);
            List<Map<String, Object>> rows = pgQueryService.queryForListLimited(wrapped, MAX_ROWS + 1, QUERY_TIMEOUT_SECONDS);
            boolean truncated = rows.size() > MAX_ROWS;
            if (truncated) {
                rows = new ArrayList<>(rows.subList(0, MAX_ROWS));
            }
            JSONArray columns = new JSONArray();
            JSONArray data = new JSONArray();
            if (!rows.isEmpty()) {
                columns.addAll(rows.get(0).keySet());
                for (Map<String, Object> row : rows) {
                    JSONArray line = new JSONArray();
                    for (Object column : columns) {
                        Object value = row.get(column);
                        if (value == null && !row.containsKey(column)) {
                            value = row.get(String.valueOf(column).toLowerCase());
                        }
                        line.add(normalizeValue(value));
                    }
                    data.add(line);
                }
            }
            out.put("ok", true);
            out.put("columns", columns);
            out.put("rowCount", data.size());
            out.put("rows", data);
            if (truncated) {
                out.put("truncated", true);
                out.put("note", "结果超过 " + MAX_ROWS + " 行，只返回前 " + MAX_ROWS + " 行；统计类问题请使用聚合函数或添加过滤/排序条件。");
            }
            return out.toJSONString();
        } catch (Exception e) {
            log.warn("山洪数据 MCP 查询失败: {} | sql={}", e.getMessage(), sql);
            out.put("ok", false);
            out.put("error", e.getMessage());
            return out.toJSONString();
        }
    }

    /**
     * 只读校验：单条 SELECT/WITH、无注释/分号、无写操作和系统表/危险函数，FROM/JOIN 只用成果库表。
     */
    static String validateReadOnlySql(String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException("sql 不能为空");
        }
        String s = sql.trim();
        if (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.isEmpty()) {
            throw new IllegalArgumentException("sql 不能为空");
        }
        if (s.indexOf(';') >= 0) {
            throw new IllegalArgumentException("只允许单条 SQL，不能包含分号");
        }
        if (s.contains("--") || s.contains("/*") || s.contains("*/")) {
            throw new IllegalArgumentException("不允许包含 SQL 注释");
        }
        if (!SELECT_OR_WITH.matcher(s).find()) {
            throw new IllegalArgumentException("只允许 SELECT 或 WITH 开头的只读查询");
        }
        Matcher forbidden = FORBIDDEN_WORDS.matcher(s);
        if (forbidden.find()) {
            throw new IllegalArgumentException("只读查询不允许使用关键字：" + forbidden.group(1));
        }
        Matcher system = SYSTEM_SCHEMA.matcher(s);
        if (system.find()) {
            throw new IllegalArgumentException("不允许访问系统表或系统函数：" + system.group(1));
        }
        Set<String> cteNames = new LinkedHashSet<>();
        Matcher cte = CTE_NAME.matcher(s);
        while (cte.find()) {
            cteNames.add(cte.group(1).toLowerCase());
        }
        Matcher ref = TABLE_REF.matcher(s);
        while (ref.find()) {
            String table = ref.group(1);
            String lower = table.toLowerCase();
            if (isAllowedTable(lower) || cteNames.contains(lower)) {
                continue;
            }
            throw new IllegalArgumentException("不允许查询表：" + table + "（只能查询 sh_survey_*、sh_map_*、sh_report_chapter）");
        }
        return s;
    }

    static boolean isAllowedTable(String lowerName) {
        return "sh_report_chapter".equals(lowerName)
                || lowerName.startsWith("sh_survey_")
                || lowerName.startsWith("sh_map_");
    }

    private static Object normalizeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Array sqlArray) {
            try {
                Object array = sqlArray.getArray();
                List<Object> list = new ArrayList<>();
                if (array instanceof Object[] objects) {
                    for (Object o : objects) {
                        list.add(normalizeValue(o));
                    }
                } else {
                    list.add(truncate(String.valueOf(array)));
                }
                return list;
            } catch (Exception e) {
                return "[array]";
            }
        }
        if (value instanceof Timestamp || value instanceof Date) {
            return value.toString();
        }
        if (value instanceof byte[]) {
            return "[binary]";
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return truncate(JSON.toJSONString(value));
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().toPlainString();
        }
        return truncate(String.valueOf(value));
    }

    private static String truncate(String text) {
        if (text == null || text.length() <= MAX_CELL_CHARS) {
            return text;
        }
        return text.substring(0, MAX_CELL_CHARS) + "…";
    }
}