package org.jeecg.modules.airag.shreport.agent;

import org.jeecg.modules.airag.shreport.constants.ShReportConstants;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 通用智能体工具的纯逻辑：不依赖 Spring 和数据库，便于单测。
 * 工具的注册与执行在 jeecg-system-biz 的 GeneralAgentTools（需要菜单、权限、流域库等系统服务）。
 *
 * @Author: zcode
 * @Date: 2026/12/19
 */
public final class GeneralAgentToolSupport {

    private GeneralAgentToolSupport() {
    }

    public static final String TOOL_OPEN_PAGE = "open_page";
    public static final String TOOL_GENERATE_FLOOD_REPORT = "generate_flood_report";
    public static final String TOOL_FLOOD_REPORT_STATUS = "get_flood_report_status";
    public static final String TOOL_REPORT_MATERIAL = "report_material";

    /** 山洪调查数据库 MCP 工具名（见 ShReportDataMcpController） */
    public static final String TOOL_DESCRIBE_TABLES = "shreport_describe_tables";
    public static final String TOOL_QUERY_DATA = "shreport_query_data";

    /** 山洪两个菜单的路径（菜单没有权限码，按菜单授权判断能不能用对应工具） */
    public static final String URL_ONE_MAP = "/super/airag/shreport/ShReportOneMap";
    public static final String URL_REPORT_ASSISTANT = "/super/airag/shreport/ShReportAssistant";

    /** 工具卡片、思考过程里显示的中文名；顺带补上系统原有 Java 工具的中文名 */
    public static final Map<String, String> TOOL_DISPLAY_NAMES = Map.ofEntries(
            Map.entry(TOOL_OPEN_PAGE, "打开页面"),
            Map.entry(TOOL_GENERATE_FLOOD_REPORT, "生成山洪报告"),
            Map.entry(TOOL_FLOOD_REPORT_STATUS, "查询报告进度"),
            Map.entry(TOOL_REPORT_MATERIAL, "流域资料管理"),
            Map.entry(TOOL_DESCRIBE_TABLES, "查看调查数据表结构"),
            Map.entry(TOOL_QUERY_DATA, "查询调查数据"),
            Map.entry("query_user_by_name", "查询用户"),
            Map.entry("add_user", "添加用户"),
            Map.entry("query_all_roles", "查询角色"),
            Map.entry("grant_user_roles", "授予角色"),
            Map.entry("list_knowledge", "列出知识库"),
            Map.entry("query_knowledge", "检索知识库"));

    /** 可供打开的页面（来自当前用户有权限的菜单） */
    public record Page(String title, String path) {
    }

    /** 歧义时最多列给用户的候选页面数 */
    public static final int MAX_PAGE_CANDIDATES = 5;
    /** 页面名称至少要覆盖到这个程度才算命中，避免「管理」匹配到一串页面里的某一个 */
    private static final int MIN_PAGE_SCORE = 75;

    private static final Pattern KEYWORD_PREFIX = Pattern.compile(
            "^(请|帮我|帮忙|麻烦你|麻烦|我要|我想|打开|进入|跳转到|跳转|到|去|看一下|看下|查看|找到)+");
    private static final Pattern KEYWORD_SUFFIX = Pattern.compile("(的)?(页面|界面|功能|模块|菜单)+$");

    // ================= 打开页面 =================

    /**
     * 在用户有权限的页面里按关键词挑页面。
     *
     * @return 唯一的最优页面；没有命中或前两名同分（有歧义）时返回 null，候选见 {@link #candidatePages}
     */
    public static Page pickPage(String keyword, List<Page> pages) {
        List<Scored> ranked = rank(keyword, pages);
        if (ranked.isEmpty() || ranked.get(0).score < MIN_PAGE_SCORE) {
            return null;
        }
        if (ranked.size() > 1 && ranked.get(1).score == ranked.get(0).score) {
            return null;
        }
        return ranked.get(0).page;
    }

    /** 关键词相关的候选页面（按匹配度），没有命中时返回空列表 */
    public static List<Page> candidatePages(String keyword, List<Page> pages) {
        List<Page> out = new ArrayList<>();
        for (Scored scored : rank(keyword, pages)) {
            if (out.size() >= MAX_PAGE_CANDIDATES) {
                break;
            }
            out.add(scored.page);
        }
        return out;
    }

    private record Scored(Page page, int score) {
    }

    private static List<Scored> rank(String keyword, List<Page> pages) {
        List<Scored> scored = new ArrayList<>();
        String key = cleanKeyword(keyword);
        if (key.isEmpty() || pages == null) {
            return scored;
        }
        Set<String> seen = new HashSet<>();
        for (Page page : pages) {
            String title = normalize(page.title());
            String path = page.path();
            if (title.isEmpty() || path == null || path.isBlank() || !seen.add(path)) {
                continue;
            }
            int score;
            if (title.equals(key)) {
                score = 100;
            } else if (key.length() >= 2 && title.contains(key)) {
                score = (int) Math.round(70 + 20.0 * key.length() / title.length());
            } else if (title.length() >= 2 && key.contains(title)) {
                score = (int) Math.round(55 + 15.0 * title.length() / key.length());
            } else {
                continue;
            }
            scored.add(new Scored(page, score));
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed().thenComparing(s -> s.page().title()));
        return scored;
    }

    /** 去掉「打开」「页面」这类口语前后缀，只留页面名称 */
    public static String cleanKeyword(String keyword) {
        String key = normalize(keyword);
        if (key.isEmpty()) {
            return "";
        }
        String cleaned;
        do {
            cleaned = key;
            key = KEYWORD_PREFIX.matcher(cleaned).replaceFirst("");
            key = KEYWORD_SUFFIX.matcher(key).replaceFirst("");
        } while (!key.equals(cleaned));
        return key;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase().replaceAll("[\\s·•・\\-_/（）()【】\\[\\]]+", "");
    }

    // ================= 生成报告 =================

    /**
     * 交给山洪报告助手的指令。报告助手先按规则识别明确指令，所以这里用的都是它能直接识别的说法：
     * 整份用「生成整份报告」（流域已由工作台绑定）；单章用「修改第N章：要求」。
     *
     * @param chapterNo   章节号 1-7；生成整份报告时传 null 或 0
     * @param requirement 单章修改要求，可为空
     */
    public static String buildGenerateMessage(Integer chapterNo, String requirement) {
        if (chapterNo != null && chapterNo >= 1) {
            return "修改第" + chapterNo + "章"
                    + (requirement == null || requirement.isBlank() ? "" : "：" + requirement.trim());
        }
        return "生成整份报告";
    }

    /**
     * 流域检索结果里确定唯一流域：只有一条直接用；多条时优先名称完全一致的（忽略末尾的“流域”）；
     * 仍有歧义返回 null，由调用方把候选列给用户确认
     */
    public static Map<String, Object> pickWatershed(String name, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        if (rows.size() == 1) {
            return rows.get(0);
        }
        String key = stripWatershedSuffix(name);
        for (Map<String, Object> row : rows) {
            if (!key.isEmpty() && key.equals(stripWatershedSuffix(text(row.get("lymc"))))) {
                return row;
            }
        }
        return null;
    }

    private static String stripWatershedSuffix(String name) {
        String s = text(name).trim();
        if (s.endsWith("小流域")) {
            return s.substring(0, s.length() - 3);
        }
        if (s.endsWith("流域")) {
            return s.substring(0, s.length() - 2);
        }
        return s;
    }

    /** 章节号是否有效（1-7） */
    public static boolean validChapterNo(Integer chapterNo) {
        return chapterNo == null || chapterNo == 0
                || (chapterNo >= 1 && chapterNo <= ShReportConstants.CHAPTER_COUNT);
    }

    // ================= 报告进度 =================

    /** 把章节状态整理成给模型和用户看的文本；rows 为空表示还没有生成任何章节 */
    public static String buildStatusText(String lymc, String batchNo, List<Map<String, Object>> rows) {
        String name = lymc == null || lymc.isBlank() ? "（未指定流域）" : lymc;
        if (rows == null || rows.isEmpty()) {
            return "「" + name + "」的这次报告（批次 " + batchNo + "）还没有生成任何章节。";
        }
        StringBuilder sb = new StringBuilder("「").append(name).append("」最近一次报告（批次 ").append(batchNo).append("）的章节状态：\n");
        int done = 0;
        for (Map<String, Object> row : rows) {
            String status = text(row.get("status"));
            if (status.isEmpty()) {
                status = "未生成";
            }
            if (ShReportConstants.STATUS_PASS.equals(status)) {
                done++;
            }
            sb.append("- ").append(text(first(row.get("chapter_name"), row.get("chapterName"))))
                    .append("：").append(status);
            if (ShReportConstants.STATUS_FAILED.equals(status) && !text(row.get("fail_reason")).isEmpty()) {
                sb.append("（").append(row.get("fail_reason")).append("）");
            }
            sb.append('\n');
        }
        return sb.toString() + "已通过 " + done + "/" + rows.size() + " 章。";
    }

    private static Object first(Object a, Object b) {
        return a != null ? a : b;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
