package org.jeecg.modules.airag.shreport.materialagent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 资料报告 Agent 独立提示词：从 classpath shreport/material-agent/prompts 加载，
 * 不读取 airag_flow.design，避免与 ai_flow 章节流程提示词相互影响。
 */
@Slf4j
@Component
public class MaterialReportPrompts {

    private static final String FALLBACK_EXTRACT =
            "你是山洪灾害调查资料的结构化证据抽取助手。只输出 JSON 数组，每个元素包含 "
                    + "type/key/value/unit/year/quote/chapterNos/confidence；quote 必须逐字来自原文；没有事实输出 []。";
    private static final String FALLBACK_CHAPTER =
            "你是山洪灾害风险隐患调查报告编制专家。只输出本章正文；具体数字、年份、灾情、地点必须写明来源"
                    + "（格式 [来源:文件名#定位]）；资料与数据包都没有的数据写「暂无调查数据」，严禁编造；"
                    + "与实测数据包冲突时标注「以此为准」的资料优先，否则以数据包为准。";

    private final String extractTemplate;
    private final String chapterTemplate;

    public MaterialReportPrompts() {
        this.extractTemplate = load("shreport/material-agent/prompts/extract.txt", FALLBACK_EXTRACT);
        this.chapterTemplate = load("shreport/material-agent/prompts/chapter.txt", FALLBACK_CHAPTER);
    }

    public String extractSystemPrompt() {
        return extractTemplate;
    }

    public String chapterSystemPrompt() {
        return chapterTemplate;
    }

    private static String load(String path, String fallback) {
        try {
            ClassPathResource res = new ClassPathResource(path);
            if (!res.exists()) {
                return fallback;
            }
            try (InputStream in = res.getInputStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                return text.isEmpty() ? fallback : text;
            }
        } catch (Exception e) {
            log.warn("加载资料报告提示词失败 {}，使用内置兜底：{}", path, e.getMessage());
            return fallback;
        }
    }
}