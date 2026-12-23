package org.jeecg.modules.airag;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.shreport.agent.GeneralAgentToolSupport;
import org.jeecg.modules.airag.shreport.entity.ShReportAgentSession;
import org.jeecg.modules.airag.shreport.mapper.ShReportAgentSessionMapper;
import org.jeecg.modules.airag.shreport.service.ShReportAgentSessionService;
import org.jeecg.modules.airag.shreport.service.ShReportGenerateService;
import org.jeecg.modules.airag.shreport.service.ShReportMaterialService;
import org.jeecg.modules.system.entity.SysPermission;
import org.jeecg.modules.system.entity.SysUser;
import org.jeecg.modules.system.service.ISysPermissionService;
import org.jeecg.modules.system.service.ISysUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @Description: 通用智能体工具——打开页面、生成山洪报告、查询报告进度
 *  数据查询由模型调用 MCP 工具（shreport_describe_tables / shreport_query_data）完成，不再在这里写死统计 SQL。
 *  放在 system-biz：既要菜单/权限服务（本模块），又要山洪领域服务（airag 模块）。
 *  当前用户名在请求线程上解析后传入；工具在异步线程里执行，取不到请求上下文，也不能再调用 Shiro。
 *  返回值统一为 JSON：ok/action 等字段由前端识别并跳转，message/candidates 给模型组织回复。
 * @Author: zcode
 * @Date: 2026/12/19
 */
@Slf4j
@Component
// 与 JeecgBizToolsProvider 相同的装配条件：仅在 classpath 存在 airag 模块时注册
@ConditionalOnClass(name = "org.jeecg.modules.airag.llm.handler.JeecgToolsProvider")
public class GeneralAgentTools {

    @Autowired
    private ISysPermissionService sysPermissionService;

    @Autowired
    private ISysUserService sysUserService;

    @Autowired
    private ShReportGenerateService shReportGenerateService;

    @Autowired
    private ShReportAgentSessionMapper shReportAgentSessionMapper;

    @Autowired(required = false)
    private ShReportAgentSessionService shReportAgentSessionService;

    @Autowired(required = false)
    private ShReportMaterialService shReportMaterialService;

    /**
     * 当前用户可用的通用智能体工具，按菜单授权注册：没有对应菜单权限的用户根本看不到这些工具
     *
     * @param username 当前登录用户名
     * @return
     * @author zcode
     * @date 2026/12/19
     */
    public Map<ToolSpecification, ToolExecutor> build(String username) {
        Map<ToolSpecification, ToolExecutor> tools = new HashMap<>();
        if (StringUtils.isBlank(username)) {
            return tools;
        }
        // 菜单查询按用户 id 走（与 SysPermissionController 一致），先由用户名查出用户
        SysUser user = sysUserService.getUserByName(username);
        if (user == null) {
            return tools;
        }
        // 菜单只查一次：页面导航只在当前用户有权限的菜单里找，山洪工具也按菜单授权判断（这两个菜单没有权限码）
        List<SysPermission> menus = userMenus(user.getId());
        Set<String> menuUrls = new HashSet<>();
        for (SysPermission menu : menus) {
            if (StringUtils.isNotBlank(menu.getUrl())) {
                menuUrls.add(menu.getUrl());
            }
        }
        List<GeneralAgentToolSupport.Page> pages = routePages(menus);
        if (!pages.isEmpty()) {
            tools.put(openPageSpec(), openPageExecutor(pages));
        }
        boolean reportAllowed = menuUrls.contains(GeneralAgentToolSupport.URL_REPORT_ASSISTANT);
        if (reportAllowed) {
            tools.put(generateReportSpec(), generateReportExecutor());
            tools.put(reportStatusSpec(), reportStatusExecutor(username));
            if (shReportMaterialService != null && shReportMaterialService.enabled()) {
                tools.put(reportMaterialSpec(), reportMaterialExecutor());
            }
        }
        return tools;
    }

    /**
     * 只读描述本工具集里定义的全部工具规格（不执行、不依赖当前登录用户）。
     * 供路由运营台能力台账使用；实际可执行工具仍由 {@link #build(String)} 按用户菜单授权动态注册。
     */
    public List<ToolSpecification> describeToolSpecs() {
        List<ToolSpecification> specs = new ArrayList<>();
        specs.add(openPageSpec());
        specs.add(generateReportSpec());
        specs.add(reportStatusSpec());
        specs.add(reportMaterialSpec());
        return specs;
    }

    // ============================================================ 打开页面 ============================================================

    private ToolSpecification openPageSpec() {
        return ToolSpecification.builder()
                .name(GeneralAgentToolSupport.TOOL_OPEN_PAGE)
                .description("打开系统里的某个页面。用户想进入、打开或查看系统的某个功能页面时调用（例如「打开一张图」「打开图像识别」「进入用户管理」）。"
                        + "\n\n - keyword 传页面的名称，只传名称本身，不要带「打开」「页面」等字样。"
                        + "\n\n - 返回 ok=true 表示页面已经打开，用一句话告知用户即可，不要复述 path。"
                        + "\n\n - 返回 candidates 时，把候选页面名称列给用户，等用户选择后再调用，不要自己猜。"
                        + "\n\n - 本工具只能打开当前用户有权限的页面；没有权限的页面请如实告知。")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("keyword", "页面名称，必填，例如：一张图、图像识别、用户管理")
                        .required("keyword")
                        .build())
                .build();
    }

    private ToolExecutor openPageExecutor(List<GeneralAgentToolSupport.Page> pages) {
        return (toolExecutionRequest, memoryId) -> {
            JSONObject args = args(toolExecutionRequest.arguments());
            String keyword = StringUtils.defaultString(args.getString("keyword"));
            GeneralAgentToolSupport.Page page = GeneralAgentToolSupport.pickPage(keyword, pages);
            JSONObject out = new JSONObject();
            if (page != null) {
                out.put("ok", true);
                out.put("action", "navigate");
                out.put("title", page.title());
                out.put("path", page.path());
                out.put("message", "已打开「" + page.title() + "」");
            } else {
                List<String> candidates = titles(GeneralAgentToolSupport.candidatePages(keyword, pages));
                out.put("ok", false);
                out.put("message", candidates.isEmpty()
                        ? "没有找到与「" + keyword + "」匹配的页面。"
                        : "有多个页面与「" + keyword + "」匹配，请让用户选择。");
                out.put("candidates", candidates);
            }
            return out.toJSONString();
        };
    }

    /** 当前用户的菜单（角色授权 + 部门角色授权），查询失败时按没有菜单处理；入参是用户 id */
    private List<SysPermission> userMenus(String userId) {
        try {
            List<SysPermission> menus = sysPermissionService.queryByUser(userId);
            return menus == null ? new ArrayList<>() : menus;
        } catch (Exception e) {
            log.warn("【通用智能体】读取用户菜单失败: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * 当前用户可以打开的页面：只收可跳转的页面菜单，排除按钮、外链、已停用和隐藏的路由（如 online 表单的详情页）
     */
    private List<GeneralAgentToolSupport.Page> routePages(List<SysPermission> menus) {
        List<GeneralAgentToolSupport.Page> pages = new ArrayList<>();
        for (SysPermission menu : menus) {
            if (menu.getMenuType() == null || menu.getMenuType() == 2 || !menu.isRoute()
                    || menu.isHidden() || menu.isInternalOrExternal()) {
                continue;
            }
            if (menu.getStatus() != null && !"1".equals(menu.getStatus())) {
                continue;
            }
            String url = menu.getUrl();
            if (StringUtils.isBlank(url) || !url.startsWith("/") || url.contains(":")) {
                continue;
            }
            pages.add(new GeneralAgentToolSupport.Page(menu.getName(), url));
        }
        return pages;
    }

    // ============================================================ 生成山洪报告 ============================================================

    private ToolSpecification generateReportSpec() {
        return ToolSpecification.builder()
                .name(GeneralAgentToolSupport.TOOL_GENERATE_FLOOD_REPORT)
                .description("生成或修改山洪灾害调查报告。调用后系统会自动跳转到「山洪报告助手」工作台并开始处理，后续的进度、审核、导出都在那里完成。"
                        + "\n\n - 用户明确要求生成、撰写、编写整份报告时调用，watershed 传小流域名称（必填）。"
                        + "\n\n - 用户要求修改、重写、细化、补充报告的某一章时调用，传 watershed、chapterNo（1-7）和 requirement（具体的修改要求）。"
                        + "\n\n - 用户只是询问报告怎么写、报告的原理，或只是问进度时不要调用（问进度用 get_flood_report_status）。"
                        + "\n\n - 返回 candidates 时，把候选流域列给用户确认，不要自己替用户选。"
                        + "\n\n - 调用成功后告诉用户「已打开报告工作台，正在为某某流域处理」，不要替用户写报告正文。")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("watershed", "小流域名称，必填，例如：大崖沟流域")
                        .addIntegerProperty("chapterNo", "章节号 1-7，可选；只处理某一章时传，生成整份报告时不传")
                        .addStringProperty("requirement", "单章的修改要求，可选；生成整份报告时不传")
                        .required("watershed")
                        .build())
                .build();
    }

    private ToolExecutor generateReportExecutor() {
        return (toolExecutionRequest, memoryId) -> {
            JSONObject args = args(toolExecutionRequest.arguments());
            String watershed = StringUtils.trimToNull(args.getString("watershed"));
            if (watershed == null) {
                return fail("请告诉我要为哪个小流域生成报告。");
            }
            Integer chapterNo = args.getInteger("chapterNo");
            if (!GeneralAgentToolSupport.validChapterNo(chapterNo)) {
                return fail("章节号必须是 1-7。");
            }
            try {
                Map<String, Object> picked = GeneralAgentToolSupport.pickWatershed(watershed,
                        shReportGenerateService.searchWatersheds(watershed));
                if (picked == null) {
                    return watershedNotFound(watershed);
                }
                int chapter = chapterNo == null ? 0 : chapterNo;
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("action", "report");
                out.put("lybm", String.valueOf(picked.get("lybm")));
                out.put("lymc", String.valueOf(picked.get("lymc")));
                out.put("chapterNo", chapter);
                // 交给报告助手的指令：必须是它能按规则直接识别的明确指令（见 GeneralAgentToolSupport#buildGenerateMessage）
                out.put("message", GeneralAgentToolSupport.buildGenerateMessage(chapter, args.getString("requirement")));
                out.put("notice", "已为用户打开报告工作台，正在为「" + picked.get("lymc") + "」"
                        + (chapter > 0 ? "处理第" + chapter + "章" : "生成整份报告") + "，请简短告知用户，后续进度在报告工作台里查看。");
                return out.toJSONString();
            } catch (Exception e) {
                log.warn("【通用智能体】生成山洪报告失败: {}", e.getMessage());
                return fail("生成山洪报告失败：" + e.getMessage());
            }
        };
    }

    // ============================================================ 查询报告进度 ============================================================

    private ToolSpecification reportStatusSpec() {
        return ToolSpecification.builder()
                .name(GeneralAgentToolSupport.TOOL_FLOOD_REPORT_STATUS)
                .description("查询山洪报告的生成进度。用户问报告生成好了吗、进行到哪一步、哪一章失败时调用，返回用户最近一次报告的各章状态。")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("batchNo", "报告批次号，可选；不传取用户最近一次报告")
                        .build())
                .build();
    }

    private ToolExecutor reportStatusExecutor(String username) {
        return (toolExecutionRequest, memoryId) -> {
            JSONObject args = args(toolExecutionRequest.arguments());
            JSONObject out = new JSONObject();
            try {
                String batchArg = StringUtils.trimToNull(args.getString("batchNo"));
                String batchNo = null;
                String lybm = null;
                String lymc = null;
                boolean found = false;
                if (shReportAgentSessionService != null) {
                    for (JSONObject s : shReportAgentSessionService.listSummaries(username)) {
                        String bn = s.getString("batchNo");
                        if (StringUtils.isBlank(bn)) {
                            continue;
                        }
                        if (batchArg != null && !batchArg.equals(bn)) {
                            continue;
                        }
                        if (batchArg == null) {
                            List<Map<String, Object>> probe = shReportGenerateService.listChapters(bn, s.getString("lybm"));
                            if (probe == null || probe.isEmpty()) {
                                continue;
                            }
                        }
                        batchNo = bn;
                        lybm = s.getString("lybm");
                        lymc = s.getString("lymc");
                        found = true;
                        break;
                    }
                }
                if (!found && shReportAgentSessionMapper != null) {
                    // 兼容兜底：旧 PG 会话表（尚未迁移或服务未就绪时）
                    ShReportAgentSession session = shReportAgentSessionMapper.selectLatestWithBatch(username, batchArg);
                    if (session != null) {
                        batchNo = session.getBatchNo();
                        lybm = session.getLybm();
                        lymc = session.getLymc();
                        found = true;
                    }
                }
                if (!found) {
                    return fail("你还没有生成过山洪报告。可以告诉我流域名称（例如「帮我生成大崖沟流域的报告」），我来为你生成。");
                }
                List<Map<String, Object>> rows = shReportGenerateService.listChapters(batchNo, lybm);
                JSONArray chapters = new JSONArray();
                for (Map<String, Object> row : rows) {
                    JSONObject one = new JSONObject();
                    one.put("chapterNo", row.get("chapter_no") == null ? row.get("chapterNo") : row.get("chapter_no"));
                    one.put("chapterName", row.get("chapter_name") == null ? row.get("chapterName") : row.get("chapter_name"));
                    one.put("status", row.get("status"));
                    one.put("failReason", row.get("fail_reason") == null ? row.get("failReason") : row.get("fail_reason"));
                    chapters.add(one);
                }
                out.put("ok", true);
                out.put("lymc", lymc);
                out.put("batchNo", batchNo);
                out.put("chapters", chapters);
                out.put("answer", GeneralAgentToolSupport.buildStatusText(lymc, batchNo, rows));
            } catch (Exception e) {
                log.warn("【通用智能体】查询报告进度失败: {}", e.getMessage());
                out.put("ok", false);
                out.put("message", "查询报告进度失败：" + e.getMessage());
            }
            return out.toJSONString();
        };
    }

    // ============================================================ 流域资料工具 ============================================================

    private ToolSpecification reportMaterialSpec() {
        return ToolSpecification.builder()
                .name(GeneralAgentToolSupport.TOOL_REPORT_MATERIAL)
                .description("查看或管理山洪报告工作台的流域资料（上传的 Excel/PDF/Word/图片资料及解析状态）。"
                        + "\n\n - action=list：列出当前流域/批次的资料清单与解析状态（默认）。"
                        + "\n\n - action=delete：删除指定资料，需要 id。"
                        + "\n\n - action=reparse：重新解析指定资料，需要 id。"
                        + "\n\n - action=update：调整资料标签，需要 id，可选 category、chapterNos、dataOverride。"
                        + "\n\n - action=upload：不在对话中接收文件，返回引导让用户到报告工作台的「流域资料」面板上传。")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("action", "操作类型：list/delete/reparse/update/upload，默认 list")
                        .addStringProperty("watershed", "小流域名称（可选，默认当前会话绑定流域）")
                        .addStringProperty("watershedCode", "小流域编码（可选）")
                        .addStringProperty("batchNo", "批次号（可选）")
                        .addStringProperty("id", "资料 id（delete/reparse/update 必填）")
                        .addStringProperty("category", "资料类别（update 可选）：基础数据/历史山洪调查/现场照片图纸/其他")
                        .addStringProperty("chapterNos", "适用章节号，逗号分隔如 1,3,5（update 可选）")
                        .addStringProperty("dataOverride", "是否以此为准 true/false（update 可选）")
                        .build())
                .build();
    }

    private ToolExecutor reportMaterialExecutor() {
        return (toolExecutionRequest, memoryId) -> {
            JSONObject args = args(toolExecutionRequest.arguments());
            String convId = memoryId == null ? null : String.valueOf(memoryId);
            String action = StringUtils.defaultIfBlank(args.getString("action"), "list").trim().toLowerCase();
            JSONObject out = new JSONObject();
            try {
                if ("upload".equals(action)) {
                    out.put("ok", false);
                    out.put("message", "资料上传请在报告工作台的「流域资料」面板选择文件或文件夹上传，上传后会自动解析。");
                    return out.toJSONString();
                }
                if ("list".equals(action) || "status".equals(action)) {
                    String lybm = StringUtils.trimToNull(args.getString("watershedCode"));
                    String watershed = StringUtils.trimToNull(args.getString("watershed"));
                    if (lybm == null && watershed != null) {
                        Map<String, Object> picked = GeneralAgentToolSupport.pickWatershed(watershed,
                                shReportGenerateService.searchWatersheds(watershed));
                        if (picked != null) {
                            lybm = String.valueOf(picked.get("lybm"));
                        }
                    }
                    String batchNo = StringUtils.trimToNull(args.getString("batchNo"));
                    List<Map<String, Object>> rows = shReportMaterialService.list(convId, lybm, batchNo);
                    JSONArray list = new JSONArray();
                    for (Map<String, Object> row : rows) {
                        JSONObject one = new JSONObject();
                        one.put("id", row.get("id"));
                        one.put("fileName", row.get("fileName"));
                        one.put("lybm", row.get("lybm"));
                        one.put("lymc", row.get("lymc"));
                        one.put("batchNo", row.get("batchNo"));
                        one.put("category", row.get("category"));
                        one.put("chapterNos", row.get("chapterNos"));
                        one.put("parseStatus", row.get("parseStatus"));
                        one.put("failReason", row.get("failReason"));
                        list.add(one);
                    }
                    out.put("ok", true);
                    out.put("action", action);
                    out.put("count", list.size());
                    out.put("materials", list);
                    out.put("message", list.isEmpty() ? "当前流域暂无资料。" : "共 " + list.size() + " 份资料。");
                    return out.toJSONString();
                }
                Long id = parseLong(args.get("id"));
                if (id == null) {
                    out.put("ok", false);
                    out.put("message", "请提供资料 id。");
                    return out.toJSONString();
                }
                if ("delete".equals(action)) {
                    shReportMaterialService.delete(id, convId);
                    out.put("ok", true);
                    out.put("message", "已删除资料 #" + id);
                } else if ("reparse".equals(action)) {
                    shReportMaterialService.reparse(id, convId);
                    out.put("ok", true);
                    out.put("message", "已提交资料 #" + id + " 重新解析");
                } else if ("update".equals(action)) {
                    Boolean override = args.get("dataOverride") == null
                            ? null : Boolean.valueOf(String.valueOf(args.get("dataOverride")));
                    shReportMaterialService.updateTags(id, convId, StringUtils.trimToNull(args.getString("category")),
                            StringUtils.trimToNull(args.getString("chapterNos")), override);
                    out.put("ok", true);
                    out.put("message", "已更新资料 #" + id);
                } else {
                    out.put("ok", false);
                    out.put("message", "不支持的资料操作：" + action);
                }
            } catch (Exception e) {
                log.warn("【通用智能体】资料工具执行失败: {}", e.getMessage());
                out.put("ok", false);
                out.put("message", "资料操作失败：" + e.getMessage());
            }
            return out.toJSONString();
        };
    }

    private static Long parseLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(raw).trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ============================================================ 公共方法 ============================================================

    private String watershedNotFound(String watershed) {
        List<String> names = new ArrayList<>();
        try {
            for (Map<String, Object> row : shReportGenerateService.suggestWatersheds(watershed)) {
                names.add(String.valueOf(row.get("lymc")));
            }
        } catch (Exception e) {
            log.warn("【通用智能体】推荐相似流域失败: {}", e.getMessage());
        }
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("message", names.isEmpty()
                ? "没有找到叫「" + watershed + "」的小流域，请让用户确认流域名称。"
                : "没有精确找到叫「" + watershed + "」的小流域，请让用户从相近的流域里确认。");
        out.put("candidates", names);
        return out.toJSONString();
    }

    private static String fail(String message) {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("message", message);
        return out.toJSONString();
    }

    private static JSONObject args(String arguments) {
        if (StringUtils.isBlank(arguments)) {
            return new JSONObject();
        }
        try {
            JSONObject parsed = JSONObject.parseObject(arguments);
            return parsed == null ? new JSONObject() : parsed;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static List<String> titles(List<GeneralAgentToolSupport.Page> pages) {
        List<String> names = new ArrayList<>();
        for (GeneralAgentToolSupport.Page page : pages) {
            names.add(page.title());
        }
        return names;
    }
}
