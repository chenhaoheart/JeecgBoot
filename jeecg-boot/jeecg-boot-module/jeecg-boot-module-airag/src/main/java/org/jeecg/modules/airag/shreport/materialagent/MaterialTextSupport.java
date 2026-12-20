package org.jeecg.modules.airag.shreport.materialagent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资料报告 Agent 纯文本工具：模型输出清理、章节范围裁剪（独立实现，不依赖 ai_flow）。
 */
public final class MaterialTextSupport {

    private static final Pattern CHAPTER_HEADING = Pattern.compile("(?m)^#{1,6}\\s*([一二三四五六七八])\\s*、");
    private static final Pattern APPENDIX_HEADING = Pattern.compile("(?m)^#{1,6}\\s*(附录|附件)\\s*(：|:|$)");
    private static final String CN_NUMERALS = "一二三四五六七八";

    private MaterialTextSupport() {
    }

    public static String stripCodeFence(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl > 0) {
                t = t.substring(firstNl + 1);
            } else {
                t = t.substring(3);
            }
            if (t.endsWith("```")) {
                t = t.substring(0, t.length() - 3);
            }
            t = t.trim();
        }
        return t;
    }

    /**
     * 把模型输出裁剪到指定章节范围（复用原报告落库防线逻辑，独立维护）。
     */
    public static String trimToChapter(String content, int chapterNo) {
        if (content == null || content.isEmpty() || chapterNo < 1 || chapterNo > 7) {
            return content;
        }
        List<int[]> heads = new ArrayList<>();
        Matcher ch = CHAPTER_HEADING.matcher(content);
        while (ch.find()) {
            heads.add(new int[]{CN_NUMERALS.indexOf(ch.group(1)) + 1, ch.start()});
        }
        if (chapterNo <= 6) {
            Matcher ap = APPENDIX_HEADING.matcher(content);
            while (ap.find()) {
                heads.add(new int[]{0, ap.start()});
            }
            heads.sort((a, b) -> Integer.compare(a[1], b[1]));
        }
        if (heads.isEmpty()) {
            return promoteChapterTitle(content, chapterNo);
        }
        int ownStart = -1;
        for (int[] h : heads) {
            if (h[0] == chapterNo) {
                ownStart = h[1];
                break;
            }
        }
        int bodyStart = 0;
        if (ownStart >= 0) {
            if (chapterNo > 1) {
                bodyStart = ownStart;
            } else {
                String prefix = content.substring(0, ownStart);
                bodyStart = prefix.contains("前言") ? 0 : ownStart;
            }
        }
        int tailCut = content.length();
        for (int[] h : heads) {
            if (h[1] > Math.max(bodyStart, 0) && h[0] != chapterNo) {
                tailCut = h[1];
                break;
            }
        }
        String trimmed = content.substring(bodyStart, tailCut).trim();
        return promoteChapterTitle(trimmed.isEmpty() ? content.trim() : trimmed, chapterNo);
    }

    public static String promoteChapterTitle(String content, int chapterNo) {
        if (content == null || content.isEmpty() || chapterNo < 1 || chapterNo > CN_NUMERALS.length()) {
            return content;
        }
        String cn = String.valueOf(CN_NUMERALS.charAt(chapterNo - 1));
        Matcher m = Pattern.compile("(?m)^(#{2,6})[ \\t]+((?:第\\s*)?" + cn + "(?:\\s*章)?[、.．\\s].*)$")
                .matcher(content);
        if (!m.find()) {
            return content;
        }
        return content.substring(0, m.start()) + "# " + m.group(2) + content.substring(m.end());
    }
}