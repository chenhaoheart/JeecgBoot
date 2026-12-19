package org.jeecg.modules.airag;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.shreport.agent.GeneralAgentToolSupport;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.entity.ShReportAgentSession;
import org.jeecg.modules.airag.shreport.mapper.ShReportAgentSessionMapper;
import org.jeecg.modules.airag.shreport.service.ShReportAgentService;
import org.jeecg.modules.airag.shreport.service.ShReportDataQueryService;
import org.jeecg.modules.airag.shreport.service.ShReportGenerateService;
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
 * @Description: 通用智能体工具——打开页面、查询调查统计、生成山洪报告、查询报告进度
 *  放在 system-biz：既要菜单/权限服务（本模块），又要山洪领域服务（airag 模块）。
 *  当前用户名在请求线程上解析后传入；工具在异步线程里执行，取不到请求上下文，也不能再调用 Shiro。
 *  返回值统一为 JSON：ok/action 等字段由前端识别并跳转，answer/message/candidates 给模型组织回复。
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
    private ShReportDataQueryService shReportDataQueryService;

    @Autowired
    private ShReportAgentSessionMapper shReportAgentSessionMapper;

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
        boolean mapAllowed = menuUrls.contains(GeneralAgentToolSupport.URL_ONE_MAP);
        if (reportAllowed || mapAllowed) {
            tools.put(queryStatsSpec(), queryStatsExecutor());
        }
        if (reportAllowed) {
            tools.put(generateReportSpec(), generateReportExecutor());
            tools.put(reportStatusSpec(), reportStatusExecutor(username));
        }
        return tools;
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

    // ============================================================ 查询调查统计 ============================================================

    private ToolSpecification queryStatsSpec() {
        return ToolSpecification.builder()
                .name(GeneralAgentToolSupport.TOOL_QUERY_SURVEY_STATS)
                .description("查询山洪灾害风险隐患调查的统计数据：小流域数量、防治对象、隐患点、风险隐患类型、县区/乡镇分布、清单等，返回带出处的统计表。"
                        + "\n\n - 用户问到数量、多少个、分布、清单、统计时必须调用本工具，禁止凭记忆给出数字。"
                        + "\n\n - question 传用户的原话；用户提到某个小流域时用 watershed 传流域名称，没提到就不传（表示全域）。"
                        + "\n\n - 回答以 answer 字段的内容为准，可以整理成表格，但数字不要改动，并说明数据来自调查成果库。")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("question", "用户的原话，必填")
                        .addStringProperty("watershed", "小流域名称，可选，例如：大崖沟流域")
                        .addStringProperty("dataQuery", "查询类别，可选，不确定就不传（系统按问题自动判断）：overview 总体概况、by_type 按类型、by_county 按县区、"
                                + "by_town 按乡镇、risk 风险隐患、culvert 桥涵坝阻水、gully 沟滩占地、list_objects 防治对象清单、list_watersheds 小流域清单")
                        .addStringProperty("county", "县区过滤，可选")
                        .addStringProperty("town", "乡镇过滤，可选")
                        .addStringProperty("ftp", "防治对象类型过滤，可选，例如：居民户、学校、医院")
                        .addStringProperty("keyword", "名称关键词过滤，可选")
                        .required("question")
                        .build())
                .build();
    }

    private ToolExecutor queryStatsExecutor() {
        return (toolExecutionRequest, memoryId) -> {
            JSONObject args = args(toolExecutionRequest.arguments());
            JSONObject out = new JSONObject();
            try {
                String lybm = null;
                String lymc = null;
                String watershed = StringUtils.trimToNull(args.getString("watershed"));
                if (watershed != null) {
                    Map<String, Object> picked = GeneralAgentToolSupport.pickWatershed(watershed,
                            shReportGenerateService.searchWatersheds(watershed));
                    if (picked == null) {
                        return watershedNotFound(watershed);
                    }
                    lybm = String.valueOf(picked.get("lybm"));
                    lymc = String.valueOf(picked.get("lymc"));
                }
                String dataQuery = args.getString("dataQuery");
                if (!ShReportConstants.SUPPORTED_DATA_QUERIES.contains(dataQuery)) {
                    dataQuery = ShReportAgentService.guessDataQuery(args.getString("question"));
                }
                String answer = shReportDataQueryService.query(dataQuery,
                        StringUtils.trimToNull(args.getString("county")), StringUtils.trimToNull(args.getString("town")),
                        StringUtils.trimToNull(args.getString("ftp")), StringUtils.trimToNull(args.getString("keyword")), lybm);
                out.put("ok", true);
                out.put("answer", answer);
                out.put("dataQuery", dataQuery);
                if (lybm != null) {
                    out.put("scope", "bound");
                    out.put("lybm", lybm);
                    out.put("lymc", lymc);
                } else {
                    out.put("scope", "all");
                }
            } catch (Exception e) {
                log.warn("【通用智能体】调查统计查询失败: {}", e.getMessage());
                out.put("ok", false);
                out.put("message", "调查统计查询失败：" + e.getMessage());
            }
            return out.toJSONString();
        };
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
                // 会话表里 user_id 存的是登录用户名
                ShReportAgentSession session = shReportAgentSessionMapper.selectLatestWithBatch(username,
                        StringUtils.trimToNull(args.getString("batchNo")));
                if (session == null) {
                    return fail("你还没有生成过山洪报告。可以告诉我流域名称（例如「帮我生成大崖沟流域的报告」），我来为你生成。");
                }
                String batchNo = session.getBatchNo();
                String lybm = session.getLybm();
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
                out.put("lymc", session.getLymc());
                out.put("batchNo", batchNo);
                out.put("chapters", chapters);
                out.put("answer", GeneralAgentToolSupport.buildStatusText(session.getLymc(), batchNo, rows));
            } catch (Exception e) {
                log.warn("【通用智能体】查询报告进度失败: {}", e.getMessage());
                out.put("ok", false);
                out.put("message", "查询报告进度失败：" + e.getMessage());
            }
            return out.toJSONString();
        };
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
