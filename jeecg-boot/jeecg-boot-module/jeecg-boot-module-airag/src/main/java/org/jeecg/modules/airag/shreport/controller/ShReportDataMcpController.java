package org.jeecg.modules.airag.shreport.controller;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.config.shiro.IgnoreAuth;
import org.jeecg.modules.airag.shreport.service.ShReportDataMcpService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 山洪调查数据库 MCP 服务（Streamable HTTP，JSON-RPC 2.0）。
 * 在「MCP管理」里是一条普通 MCP 配置（type=http），模型通过它调用：
 *   shreport_describe_tables  查看调查成果库的表和字段
 *   shreport_query_data       按问题执行只读 SELECT 查询（最多 200 行）
 * 不再由后端预置固定的统计 SQL。
 */
@Slf4j
@RestController
@RequestMapping("/sh/report")
public class ShReportDataMcpController {

    private static final String PROTOCOL_VERSION = "2025-03-26";

    @Autowired
    private ShReportDataMcpService dataMcpService;

    /** 内部 MCP 调用凭证（请求头 X-Shreport-Mcp-Key），在 MCP 配置的 headers 中设置 */
    @Value("${shreport.agent.data-mcp-key:shreport-data-mcp-local}")
    private String mcpKey;

    @IgnoreAuth
    @PostMapping(value = "/data-mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> handle(
            @RequestHeader(value = "X-Shreport-Mcp-Key", required = false) String key,
            @RequestBody(required = false) JSONObject body) {
        if (mcpKey != null && !mcpKey.isBlank() && !mcpKey.equals(key)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (body == null) {
            return ResponseEntity.badRequest().build();
        }
        String method = body.getString("method");
        Object id = body.get("id");
        // MCP 通知（无 id 或 notifications/*）：返回 202 空响应
        if (method == null || method.startsWith("notifications/") || id == null) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        JSONObject response = new JSONObject(true);
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        try {
            JSONObject params = body.getJSONObject("params");
            switch (method) {
                case "initialize": {
                    String requested = params == null ? null : params.getString("protocolVersion");
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("protocolVersion", requested == null || requested.isBlank() ? PROTOCOL_VERSION : requested);
                    result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
                    result.put("serverInfo", Map.of("name", "shreport-data-mcp", "version", "1.0.0"));
                    response.put("result", result);
                    return ResponseEntity.ok(response);
                }
                case "ping":
                    response.put("result", new LinkedHashMap<>());
                    return ResponseEntity.ok(response);
                case "tools/list": {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("tools", toolDefinitions());
                    response.put("result", result);
                    return ResponseEntity.ok(response);
                }
                case "tools/call": {
                    String toolName = params == null ? null : params.getString("name");
                    JSONObject arguments = params == null ? null : params.getJSONObject("arguments");
                    String text = callTool(toolName, arguments);
                    Map<String, Object> contentItem = new LinkedHashMap<>();
                    contentItem.put("type", "text");
                    contentItem.put("text", text);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("content", List.of(contentItem));
                    result.put("isError", false);
                    response.put("result", result);
                    return ResponseEntity.ok(response);
                }
                default: {
                    Map<String, Object> error = new LinkedHashMap<>();
                    error.put("code", -32601);
                    error.put("message", "未知方法：" + method);
                    response.put("error", error);
                    return ResponseEntity.ok(response);
                }
            }
        } catch (Exception e) {
            log.warn("山洪调查数据 MCP 请求失败 method={}: {}", method, e.getMessage());
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", -32603);
            error.put("message", e.getMessage());
            response.put("error", error);
            return ResponseEntity.ok(response);
        }
    }

    private String callTool(String toolName, JSONObject arguments) {
        if ("shreport_describe_tables".equals(toolName)) {
            return dataMcpService.describeTables();
        }
        if ("shreport_query_data".equals(toolName)) {
            String sql = arguments == null ? null : arguments.getString("sql");
            return dataMcpService.queryData(sql);
        }
        JSONObject out = new JSONObject(true);
        out.put("ok", false);
        out.put("error", "未知工具：" + toolName);
        return out.toJSONString();
    }

    private List<Map<String, Object>> toolDefinitions() {
        List<Map<String, Object>> tools = new ArrayList<>();

        Map<String, Object> describe = new LinkedHashMap<>();
        describe.put("name", "shreport_describe_tables");
        describe.put("description", "查看山洪调查成果库（PostgreSQL）可查询的表和字段说明。"
                + "写查询 SQL 前可先调用它了解表名、字段名、类型及业务含义（如 sh_map_watershed 小流域表、sh_survey_object 防治对象表、"
                + "sh_map_hazard_point 隐患点表、sh_survey_road 桥涵坝表等）。无参数。");
        Map<String, Object> describeSchema = new LinkedHashMap<>();
        describeSchema.put("type", "object");
        describeSchema.put("properties", new LinkedHashMap<>());
        describeSchema.put("required", List.of());
        describe.put("inputSchema", describeSchema);
        tools.add(describe);

        Map<String, Object> query = new LinkedHashMap<>();
        query.put("name", "shreport_query_data");
        query.put("description", "在山洪调查成果库（PostgreSQL）执行一条只读 SELECT 查询并返回 JSON 结果（columns/rows，最多 200 行）。"
                + "用于回答数量、分布、清单、排名、汇总等任意数据问题：按用户问题自由编写 SELECT（支持 WHERE、GROUP BY、ORDER BY、聚合、JOIN、子查询）。"
                + "限制：只能是单条 SELECT/WITH 语句，不能带分号或注释，禁止任何写操作与系统表；只能查询 sh_survey_*、sh_map_*、sh_report_chapter 表。"
                + "写 SQL 前如不确定结构，先调用 shreport_describe_tables。统计数字必须来自查询结果，不要编造。");
        Map<String, Object> querySchema = new LinkedHashMap<>();
        querySchema.put("type", "object");
        Map<String, Object> sqlProp = new LinkedHashMap<>();
        sqlProp.put("type", "string");
        sqlProp.put("description", "PostgreSQL 只读 SELECT 查询语句（不要带分号）");
        querySchema.put("properties", Map.of("sql", sqlProp));
        querySchema.put("required", List.of("sql"));
        query.put("inputSchema", querySchema);
        tools.add(query);

        return tools;
    }
}