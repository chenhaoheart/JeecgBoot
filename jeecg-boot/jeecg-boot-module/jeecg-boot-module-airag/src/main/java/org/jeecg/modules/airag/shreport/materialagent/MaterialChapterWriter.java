package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.llm.handler.AIChatHandler;
import org.jeecg.modules.airag.shreport.component.ShReportConcurrencyLimiter;
import org.jeecg.modules.airag.shreport.constants.ShReportConstants;
import org.jeecg.modules.airag.shreport.service.ShReportOutlineService;
import org.jeecg.modules.airag.shreport.util.ShReportTextChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 资料报告章节写作器：直接调用 AIChatHandler（不经过 LiteFlow / airag_flow），
 * 输入 = 资料证据束 + 可选 Java 实测数据包 + 提纲 + 要求 + 上一稿（修订）。
 */
@Slf4j
@Component
public class MaterialChapterWriter {

    public static final String AGENT_VERSION = "material-agent@v1";

    public static class Result {
        public String content = "";
        public JSONArray citations = new JSONArray();
        public String materialVer = "";
        public int evidenceCount = 0;
    }

    @Autowired
    private AIChatHandler aiChatHandler;

    @Autowired
    private MaterialEvidenceService evidenceService;

    @Autowired
    private MaterialReportPrompts prompts;

    @Autowired
    private MaterialTableService tableService;

    @Autowired(required = false)
    private ShReportConstants.ShReportDataPacketService dataPacketService;

    @Autowired(required = false)
    private ShReportConcurrencyLimiter concurrencyLimiter;

    @Value("${shreport.material-agent.model-id:}")
    private String agentModelId;

    @Value("${shreport.material-agent.use-data-packet:true}")
    private boolean useDataPacket = true;

    public Result write(MaterialReportAgentState state, int chapterNo, String requirement,
                        String prevDraft, Consumer<JSONObject> usageSink) {
        Result result = new Result();
        String reportId = state.reportId();
        boolean materialOnly = state.materialOnly();
        String reportName = state.reportName();
        MaterialEvidenceService.EvidenceBundle bundle =
                evidenceService.bundleForChapterFor(reportId, state.lybm(), state.batchNo(), chapterNo);
        result.citations = bundle.citations;
        result.materialVer = bundle.materialVer;
        result.evidenceCount = bundle.count;

        String packet = "";
        // 资料独立模式不构建实测数据包；仅 hybrid / 旧流域模式允许叠加
        if (useDataPacket && dataPacketService != null && !materialOnly
                && state.lybm() != null && !state.lybm().isBlank()) {
            try {
                boolean hasHistory = evidenceService.hasHistoryMaterialsFor(reportId, state.lybm(), state.batchNo());
                packet = dataPacketService.buildPacket(chapterNo, state.lybm(),
                        reportName.isBlank() ? state.lymc() : reportName, hasHistory);
            } catch (Exception e) {
                log.debug("资料 Agent 构建实测数据包失败 chapter={}：{}", chapterNo, e.getMessage());
            }
        }
        String outlinePrompt = ShReportOutlineService.toChapterPrompt(state.outline(), chapterNo);

        StringBuilder user = new StringBuilder();
        if (materialOnly) {
            user.append("报告：").append(reportName.isBlank() ? "资料报告" : reportName)
                    .append("（资料独立模式）\n");
            user.append("模式说明：本报告为资料独立模式，无一张图实测数据包；所有事实必须来自上传资料，"
                    + "资料中没有的数据统一写「暂无调查数据」，严禁编造或引用其它流域数据。\n");
        } else {
            user.append("流域：").append(reportName.isBlank() ? state.lymc() : reportName)
                    .append(state.lybm().isBlank() ? "" : "（" + state.lybm() + "）").append("\n");
            user.append("模式说明：资料 + 关联一张图流域实测数据包（hybrid），冲突时以此为准资料优先，否则以数据包为准。\n");
        }
        user.append("章节：").append(chapterNo).append(". ").append(ShReportConstants.chapterName(chapterNo)).append("\n");
        if (requirement != null && !requirement.isBlank()) {
            user.append("用户要求：").append(requirement).append("\n");
        }
        if (outlinePrompt != null && !outlinePrompt.isBlank()) {
            user.append("\n").append(outlinePrompt).append("\n");
        }
        if (chapterNo == 3) {
            String tableGuide = reportId.isBlank()
                    ? tableService.promptGuidance(state.lybm(), state.batchNo())
                    : tableService.promptGuidanceForTask(reportId, state.batchNo());
            if (tableGuide != null && !tableGuide.isBlank()) {
                user.append("\n").append(tableGuide).append("\n");
            }
        }
        user.append("\n【资料证据】\n");
        user.append(bundle.block.isBlank()
                ? "（本报告上传资料中暂无本章可用证据；涉及资料数据的表述一律写「暂无调查数据」，严禁编造。）"
                : bundle.block);
        if (materialOnly) {
            user.append("\n\n【实测数据包】\n（资料独立模式：无一张图实测数据包，禁止写入数据包中不存在的实测数据。）");
        } else {
            user.append("\n\n【实测数据包】\n");
            user.append(packet == null || packet.isBlank() ? "（无实测数据包）" : packet);
        }
        if (chapterNo == 7) {
            Map<Integer, String> chapters = state.chapters();
            if (chapters.size() < 6) {
                chapters = new LinkedHashMap<>(chapters);
                chapters.putAll(evidenceService.loadChapterContentsForPromptFor(reportId, state.batchNo(), state.lybm()));
            }
            user.append("\n\n【前六章正文（第七章汇总依据，请据此撰写成果与建议）】\n");
            for (int i = 1; i <= 6; i++) {
                String c = chapters.get(i);
                if (c != null && !c.isBlank()) {
                    user.append("## 第").append(i).append("章 ")
                            .append(ShReportConstants.chapterName(i)).append("\n")
                            .append(clip(c, 3000)).append("\n\n");
                }
            }
        }
        if (prevDraft != null && !prevDraft.isBlank()) {
            user.append("\n\n【上一稿】上一版存在问题，请依据问题清单修订重写，尽量保留正确内容、体例与数字：\n");
            user.append(prevDraft);
        }
        if (requirement != null && requirement.contains("上一版存在以下问题")) {
            user.append("\n\n请特别落实用户要求中的问题清单。");
        }
        user.append("\n\n请直接输出本章 Markdown 正文。");

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(prompts.chapterSystemPrompt()));
        messages.add(UserMessage.from(user.toString()));

        AIChatParams params = new AIChatParams();
        params.setTemperature(0.3);
        String thought = state.thoughtLevel();
        boolean showThinking = thought != null && !thought.isBlank() && !"off".equalsIgnoreCase(thought.trim());
        params.setNoThinking(!showThinking);
        if (showThinking) {
            params.setReturnThinking(true);
        }
        String modelId = !state.modelId().isBlank() ? state.modelId()
                : (agentModelId == null || agentModelId.isBlank() ? null : agentModelId.trim());
        try {
            JSONObject resp;
            if (concurrencyLimiter != null) {
                resp = concurrencyLimiter.withLlmPermit(
                        () -> aiChatHandler.completionsWithUsage(modelId, messages, params));
            } else {
                resp = aiChatHandler.completionsWithUsage(modelId, messages, params);
            }
            if (usageSink != null && resp != null) {
                JSONObject u = new JSONObject();
                u.put("scene", "material_chapter");
                u.put("chapterNo", chapterNo);
                u.put("inputTokens", resp.getLongValue("inputTokens"));
                u.put("outputTokens", resp.getLongValue("outputTokens"));
                u.put("estimated", resp.getBooleanValue("estimated"));
                if (modelId != null) {
                    u.put("model", modelId);
                }
                usageSink.accept(u);
            }
            String text = resp == null ? null : resp.getString("text");
            if (text == null || text.isBlank()) {
                result.content = "【系统默认内容】本章生成失败（模型未返回内容）。";
                return result;
            }
            String cleaned = MaterialTextSupport.stripCodeFence(text);
            result.content = MaterialTextSupport.trimToChapter(cleaned, chapterNo);
            if (chapterNo == 3 && !ShReportTextChecker.isPlaceholder(result.content)) {
                // 外业调查成果表格按上传 Excel 原表确定性写入，避免模型漏表/漏行/改列
                result.content = reportId.isBlank()
                        ? tableService.appendTables(result.content, state.lybm(), state.batchNo())
                        : tableService.appendTablesForTask(result.content, reportId, state.batchNo());
            }
            return result;
        } catch (Exception e) {
            log.error("资料 Agent 章节写作失败 batch={} chapter={}: {}", state.batchNo(), chapterNo, e.getMessage());
            result.content = "【系统默认内容】本章生成异常：" + clip(e.getMessage(), 200);
            return result;
        }
    }

    private static String clip(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n);
    }
}