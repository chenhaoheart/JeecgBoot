package org.jeecg.modules.airag.shreport.materialagent;

import org.jeecg.modules.airag.shreport.entity.ShReportQcIssue;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资料报告引用/数字核验（纯规则，可单测）：
 * - 引用了不存在的来源文件 -> BLOCK；
 * - 数字/年份在资料证据与实测数据包中都找不到依据 -> HINT（限制条数，避免噪声）。
 */
@Component
public class ShReportCitationVerifier {

    public static final String TYPE_CITATION = "CITATION";
    public static final String TYPE_UNVERIFIED = "UNVERIFIED";

    private static final Pattern BRACKET_CITATION =
            Pattern.compile("\\[来源[:：]\\s*([^\\]\\[]+?)(?:#([^\\]]*))?\\]");
    private static final Pattern BOOK_CITATION = Pattern.compile("据《([^》]+)》");
    private static final Pattern NUMBER_WITH_UNIT = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(km²|km2|平方公里|平方千米|km|KM|公里|千米|米|m|人|户|处|个|%|‰|m³/s|m³|万元)");
    private static final Pattern YEAR = Pattern.compile("((?:19|20)\\d{2})\\s*年");

    public List<ShReportQcIssue> verify(String content, int chapterNo, String evidenceBlock, String packet,
                                        Set<String> knownFiles) {
        List<ShReportQcIssue> issues = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return issues;
        }
        Set<String> known = new LinkedHashSet<>();
        if (knownFiles != null) {
            known.addAll(knownFiles);
        }
        // 1. 引用来源存在性检查
        Matcher bc = BRACKET_CITATION.matcher(content);
        while (bc.find()) {
            String cited = cleanSource(bc.group(1));
            if (!cited.isEmpty() && !matchesKnown(cited, known)) {
                issues.add(ShReportQcIssue.block(TYPE_CITATION,
                        "引用来源《" + cited + "》不在本章可用资料清单中，请核对或改为「暂无调查数据」"));
            }
        }
        Matcher book = BOOK_CITATION.matcher(content);
        while (book.find()) {
            String cited = cleanSource(book.group(1));
            if (!cited.isEmpty() && !matchesKnown(cited, known)) {
                // 可能是通用范文/规范引用，降级为提示
                issues.add(ShReportQcIssue.hint(TYPE_CITATION,
                        "引用了《" + cited + "》，但该文件不在本章上传资料清单中，请确认出处"));
            }
        }
        // 2. 数字/年份依据检查
        String haystack = (evidenceBlock == null ? "" : evidenceBlock) + "\n" + (packet == null ? "" : packet);
        Set<String> seen = new LinkedHashSet<>();
        int hints = 0;
        Matcher nm = NUMBER_WITH_UNIT.matcher(content);
        while (nm.find() && hints < 3) {
            String token = nm.group(1);
            if (!haystack.contains(token) && seen.add("n:" + token)) {
                issues.add(ShReportQcIssue.hint(TYPE_UNVERIFIED,
                        "数字 " + token + nm.group(2) + " 未在资料证据或实测数据包中找到依据，请核对来源"));
                hints++;
            }
        }
        Matcher ym = YEAR.matcher(content);
        while (ym.find() && hints < 4) {
            String year = ym.group(1);
            if (!haystack.contains(year) && seen.add("y:" + year)) {
                issues.add(ShReportQcIssue.hint(TYPE_UNVERIFIED,
                        "年份 " + year + " 未在资料证据或实测数据包中找到依据，请核对来源"));
                hints++;
            }
        }
        return issues;
    }

    private static String cleanSource(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        while (s.startsWith("《")) {
            s = s.substring(1);
        }
        while (s.endsWith("》")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.trim();
    }

    private static boolean matchesKnown(String cited, Set<String> known) {
        if (known == null || known.isEmpty()) {
            return false;
        }
        for (String f : known) {
            if (f == null || f.isBlank()) {
                continue;
            }
            if (f.equals(cited) || f.contains(cited) || cited.contains(f)) {
                return true;
            }
        }
        return false;
    }
}