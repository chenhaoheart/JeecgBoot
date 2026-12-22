package org.jeecg.modules.airag.shreport.materialagent;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.jeecg.modules.airag.shreport.service.ShReportMaterialService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 第 3 章外业调查成果 Excel 原表抽取：
 * 直接从流域资料中的 Excel 工作簿读取指定工作表（表3.2-2、表4.1-1、表4.2-1、表4.3-1、表4.4-1、表4.5-1），
 * 合并单元格展开、表头合并、补“现场照片”列（留待后期手工粘贴），并生成 Markdown 表格。
 * 该服务不调用大模型，保证原表关键要素与全部行不被遗漏。
 */
@Slf4j
@Service
public class MaterialTableService {

    public static final String PHOTO_COLUMN = "现场照片";
    public static final String PHOTO_PLACEHOLDER = "（待粘贴照片）";

    /** 第 3 章必须包含的 Excel 原表定义（按报告展示顺序）；通用表注册表扩展其他章节表识别 */
    private static final List<TableSpec> CHAPTER3_SPECS = List.of(
            new TableSpec("3.2-2", "表3.2-2 小流域前期排查潜在隐患清单", 3, true, true,
                    List.of("3.2-2"), List.of("前期排查", "潜在隐患清单"),
                    List.of("序号", "类型", "类号", "名称", "所处防治对象", "所在沟道", "经度（°）", "纬度（°）", "类型备注", "区域备注")),
            new TableSpec("4.1-1", "表4.1-1 跨沟道路、桥涵和塘（堰）坝调查成果表", 4, true, true,
                    List.of("4.1-1"), List.of("跨沟道路", "桥涵"),
                    List.of("序号", "隐患名称", "所处防治对象", "河流水系", "经度（°）", "纬度（°）", "沟宽（m）", "沟深（m）",
                            "涵洞/桥长（m）", "涵洞/桥宽（m）", "涵洞/桥高（m）", "阻水面积比（%）", "阻水库容（万m³）",
                            "类型", "备注", "是否需进行隐患分析", "隐患分析意见")),
            new TableSpec("4.2-1", "表4.2-1 沟滩占地情况汇总表", 4, true, true,
                    List.of("4.2-1"), List.of("沟滩占地", "汇总"),
                    List.of("编号", "沟滩占地名称", "河道名称", "所处防治对象", "经度（°）", "纬度（°）", "沟宽（m）", "沟深（m）",
                            "阻水面积比（%）", "是否新增", "现场判断", "是否列为隐患", "备注")),
            new TableSpec("4.3-1", "表4.3-1 多支齐汇情况调查表", 4, true, true,
                    List.of("4.3-1"), List.of("多支齐汇"),
                    List.of("编号", "防治对象名称", "多支齐汇调查名称", "经度", "纬度", "复核情况", "现场判断", "是否列为隐患")),
            new TableSpec("4.4-1", "表4.4-1 其他隐患类型调查成果表", 4, true, true,
                    List.of("4.4-1"), List.of("其他隐患类型"),
                    List.of("编号", "隐患名称", "所处防治对象", "河道名称", "类型", "经度", "纬度", "复核情况", "是否列为风险隐患", "备注")),
            new TableSpec("4.5-1", "表4.5-1 潜在隐患点外业调查成果", 4, true, true,
                    List.of("4.5-1"), List.of("潜在隐患点", "外业调查成果"),
                    List.of("序号", "类型", "类号", "名称", "所处防治对象", "所在沟道", "经度（°）", "纬度（°）", "备注")));

    private static final Pattern TABLE_NO = Pattern.compile("^(表\\s*\\d+(?:\\.\\d+)?(?:-\\d+)?)\\s*(.*)$");
    /** 通用表号识别（如 2.1-1、3.1-1、5.2-1） */
    private static final Pattern GENERIC_TABLE_NO = Pattern.compile("表?\\s*(\\d+)\\.(\\d+)(?:-(\\d+))?");

    @Autowired
    private MaterialEvidenceService evidenceService;

    @Autowired
    private ShReportMaterialService materialService;

    private final ConcurrentHashMap<String, List<MaterialTable>> cache = new ConcurrentHashMap<>();

    public static class MaterialTable {
        public String key;
        public String tableNo;
        public int chapterNo;
        public String title;
        public List<String> headers = new ArrayList<>();
        public List<List<String>> rows = new ArrayList<>();
        public boolean fromExcel;
        public int sourceRowCount;
        public String sourceFile;

        public String markdown() {
            StringBuilder sb = new StringBuilder();
            sb.append("**").append(title).append("**\n\n");
            List<String> allHeaders = new ArrayList<>(headers);
            if (allHeaders.stream().noneMatch(PHOTO_COLUMN::equals)) {
                allHeaders.add(PHOTO_COLUMN);
            }
            sb.append("| ").append(joinRow(allHeaders)).append(" |\n");
            sb.append("|").append(" --- |".repeat(allHeaders.size())).append("\n");
            for (List<String> row : rows) {
                List<String> cells = new ArrayList<>(row);
                while (cells.size() < allHeaders.size() - 1) {
                    cells.add("");
                }
                if (cells.size() < allHeaders.size()) {
                    cells.add(PHOTO_PLACEHOLDER);
                }
                sb.append("| ").append(joinRow(cells.subList(0, allHeaders.size()))).append(" |\n");
            }
            return sb.toString();
        }

        private static String joinRow(List<String> cells) {
            List<String> out = new ArrayList<>();
            for (String c : cells) {
                out.add(escapeCell(c));
            }
            return String.join(" | ", out);
        }

        private static String escapeCell(String value) {
            if (value == null) {
                return "";
            }
            return value.replace("\r", " ").replace("\n", " ").replace("|", "｜").trim();
        }
    }

    private static final class TableSpec {
        final String key;
        final String title;
        final int chapterNo;
        final boolean autoAppend;
        final boolean photoColumn;
        final List<String> numberTokens;
        final List<String> keywords;
        final List<String> fallbackHeaders;

        TableSpec(String key, String title, int chapterNo, boolean autoAppend, boolean photoColumn,
                  List<String> numberTokens, List<String> keywords, List<String> fallbackHeaders) {
            this.key = key;
            this.title = title;
            this.chapterNo = chapterNo;
            this.autoAppend = autoAppend;
            this.photoColumn = photoColumn;
            this.numberTokens = numberTokens;
            this.keywords = keywords;
            this.fallbackHeaders = fallbackHeaders;
        }
    }

    // ==================================================== 对外接口

    /** 第 3 章需写入报告的 Excel 表格（旧流域模式兼容；未匹配类别用标准表头占位） */
    public List<MaterialTable> tablesForChapter3(String lybm, String batchNo) {
        return chapter3TablesFor(null, lybm, batchNo);
    }

    /** 资料独立任务：按 reportId 读取第 3 章 Excel 原表 */
    public List<MaterialTable> tablesForChapter3For(String reportId, String batchNo) {
        return chapter3TablesFor(reportId, null, batchNo);
    }

    /** 任务全量表格（第 3 章原表 + 其他章节识别到的表），供资料面板/提纲展示 */
    public List<MaterialTable> tablesForTask(String reportId, String batchNo) {
        List<MaterialTable> out = new ArrayList<>(chapter3TablesFor(reportId, null, batchNo));
        String cacheKey = "ALL|" + (reportId == null ? "" : reportId) + '|' + (batchNo == null ? "" : batchNo);
        List<MaterialTable> others = cache.get(cacheKey);
        if (others == null) {
            others = discoverOtherTables(reportId, null, batchNo);
            if (cache.size() > 30) {
                cache.clear();
            }
            cache.put(cacheKey, others);
        }
        out.addAll(others);
        out.sort((a, b) -> {
            if (a.chapterNo != b.chapterNo) {
                return Integer.compare(a.chapterNo, b.chapterNo);
            }
            return String.valueOf(a.key).compareTo(String.valueOf(b.key));
        });
        return out;
    }

    private List<MaterialTable> chapter3TablesFor(String reportId, String lybm, String batchNo) {
        boolean byReport = reportId != null && !reportId.isBlank();
        if (!byReport && (lybm == null || lybm.isBlank())) {
            return List.of();
        }
        List<Map<String, Object>> materials = evidenceService.readyMaterialsFor(reportId, lybm, batchNo);
        List<Map<String, Object>> excelMaterials = new ArrayList<>();
        StringBuilder cacheKey = new StringBuilder(byReport ? "R|" + reportId : "L|" + lybm)
                .append('|').append(batchNo == null ? "" : batchNo);
        for (Map<String, Object> m : materials) {
            if (isExcel(m)) {
                excelMaterials.add(m);
                cacheKey.append('|').append(m.get("id")).append(':').append(m.get("update_time"));
            }
        }
        if (excelMaterials.isEmpty()) {
            return List.of();
        }
        String key = cacheKey.toString();
        List<MaterialTable> cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        Map<String, MaterialTable> found = new LinkedHashMap<>();
        Map<String, Integer> scores = new LinkedHashMap<>();
        for (Map<String, Object> m : excelMaterials) {
            Long id = toLong(m.get("id"));
            if (id == null) {
                continue;
            }
            try {
                byte[] bytes = materialService.readMaterialBytes(id, byReport ? reportId : lybm);
                Map<String, TableCandidate> candidates = readWorkbookCandidates(bytes, String.valueOf(m.get("file_name")));
                for (TableSpec spec : CHAPTER3_SPECS) {
                    TableCandidate cand = candidates.get(spec.key);
                    if (cand == null) {
                        continue;
                    }
                    Integer oldScore = scores.get(spec.key);
                    if (oldScore == null || cand.score > oldScore) {
                        found.put(spec.key, cand.table);
                        scores.put(spec.key, cand.score);
                    }
                }
                if (found.size() == CHAPTER3_SPECS.size()) {
                    break;
                }
            } catch (Exception e) {
                log.warn("解析 Excel 资料失败 id={} file={}: {}", id, m.get("file_name"), e.getMessage());
            }
        }
        if (found.isEmpty()) {
            return List.of();
        }
        // 找到至少一张目标表时，缺失的类别用标准表头占位，避免报告漏项
        List<MaterialTable> out = new ArrayList<>();
        for (TableSpec spec : CHAPTER3_SPECS) {
            MaterialTable t = found.get(spec.key);
            if (t == null) {
                t = placeholderTable(spec);
            }
            out.add(t);
        }
        if (cache.size() > 30) {
            cache.clear();
        }
        cache.put(key, out);
        return out;
    }

    /** 其他章节识别到的表：保留表号/标题/表头摘要，不整表自动追加 */
    private List<MaterialTable> discoverOtherTables(String reportId, String lybm, String batchNo) {
        boolean byReport = reportId != null && !reportId.isBlank();
        if (!byReport && (lybm == null || lybm.isBlank())) {
            return List.of();
        }
        List<Map<String, Object>> materials = evidenceService.readyMaterialsFor(reportId, lybm, batchNo);
        Map<String, MaterialTable> found = new LinkedHashMap<>();
        for (Map<String, Object> m : materials) {
            if (!isExcel(m)) {
                continue;
            }
            Long id = toLong(m.get("id"));
            if (id == null) {
                continue;
            }
            try {
                byte[] bytes = materialService.readMaterialBytes(id, byReport ? reportId : lybm);
                Map<String, TableCandidate> candidates = readWorkbookCandidates(bytes, str(m.get("file_name")));
                for (Map.Entry<String, TableCandidate> e : candidates.entrySet()) {
                    boolean chapter3 = CHAPTER3_SPECS.stream().anyMatch(s -> s.key.equals(e.getKey()));
                    if (!chapter3 && e.getValue() != null && e.getValue().table.chapterNo != 3) {
                        found.putIfAbsent(e.getKey(), e.getValue().table);
                    }
                }
            } catch (Exception e) {
                log.debug("解析 Excel 其他章节表失败 id={}: {}", id, e.getMessage());
            }
        }
        return new ArrayList<>(found.values());
    }

    /** 纯解析入口（单测/诊断用）：从工作簿字节中抽取匹配第3章的目标表（按规范顺序） */
    List<MaterialTable> extractTables(byte[] bytes, String fileName) throws Exception {
        Map<String, TableCandidate> found = readWorkbookCandidates(bytes, fileName);
        List<MaterialTable> out = new ArrayList<>();
        for (TableSpec spec : CHAPTER3_SPECS) {
            TableCandidate c = found.get(spec.key);
            if (c != null) {
                out.add(c.table);
            }
        }
        return out;
    }

    /** 供写作提示词使用（旧流域模式）：列出将自动写入的表格及行数 */
    public String promptGuidance(String lybm, String batchNo) {
        return guidanceFor(tablesForChapter3(lybm, batchNo));
    }

    /** 供写作提示词使用（资料任务）：按 reportId 列出第3章将自动写入的表格 */
    public String promptGuidanceForTask(String reportId, String batchNo) {
        return guidanceFor(tablesForChapter3For(reportId, batchNo));
    }

    private String guidanceFor(List<MaterialTable> tables) {
        if (tables.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【第3章必须包含的 Excel 调查成果表（系统将按上传 Excel 原表自动写入正文，并已预留「现场照片」列）】\n");
        for (MaterialTable t : tables) {
            sb.append("- ").append(t.title).append("（").append(t.headers.size()).append("列，")
                    .append(t.fromExcel ? t.rows.size() + "行" : "未匹配到原表，使用标准表头占位")
                    .append("）\n");
        }
        sb.append("写作要求：\n");
        sb.append("1. 正文必须逐表说明调查成果与主要结论，明确写出每张表的表号和名称（如“详见表4.1-1”“表4.2-1统计了……”）；\n");
        sb.append("2. 上述表格数据由系统自动追加，正文中禁止自行编造、删减或改写表格行数据，也不要再手写重复的 Markdown 表格；\n");
        sb.append("3. 每类隐患需说明现场照片佐证情况（表格已预留现场照片列，照片后续手工粘贴）；\n");
        sb.append("4. 不得遗漏任何一类表格，即使某类为空也要说明“本次调查未发现/暂无调查数据”。\n");
        return sb.toString();
    }

    /** 将全部表追加到第 3 章正文末尾（旧流域模式，幂等） */
    public String appendTables(String content, String lybm, String batchNo) {
        return appendTablesInternal(content, tablesForChapter3(lybm, batchNo));
    }

    /** 将全部表追加到第 3 章正文末尾（资料任务，幂等） */
    public String appendTablesForTask(String content, String reportId, String batchNo) {
        return appendTablesInternal(content, tablesForChapter3For(reportId, batchNo));
    }

    private String appendTablesInternal(String content, List<MaterialTable> tables) {
        if (tables.isEmpty()) {
            return content;
        }
        String body = content == null ? "" : content.trim();
        // 幂等：已追加过成果表（模型/上一稿已带）则不重复追加，且不写 HTML 注释，避免 Word 导出出现字面标记
        if (body.contains("## 外业调查成果表")) {
            return body;
        }
        StringBuilder sb = new StringBuilder(body);
        sb.append("\n\n## 外业调查成果表\n\n");
        for (MaterialTable t : tables) {
            sb.append(t.markdown()).append("\n");
        }
        return sb.toString();
    }

    /** 覆盖度/资料面板用：第3章匹配到的表摘要（旧流域模式） */
    public JSONArray tableSummaries(String lybm, String batchNo) {
        return summariesOf(tablesForChapter3(lybm, batchNo));
    }

    /** 覆盖度/资料面板用：资料任务全量表格摘要（含其他章节表头摘要） */
    public JSONArray tableSummariesForTask(String reportId, String batchNo) {
        return summariesOf(tablesForTask(reportId, batchNo));
    }

    /** 第3章表格摘要（资料任务） */
    public JSONArray tableSummariesForChapter3Task(String reportId, String batchNo) {
        return summariesOf(tablesForChapter3For(reportId, batchNo));
    }

    private JSONArray summariesOf(List<MaterialTable> tables) {
        JSONArray arr = new JSONArray();
        for (MaterialTable t : tables) {
            JSONObject o = new JSONObject(true);
            o.put("key", t.key);
            o.put("tableNo", t.tableNo == null ? t.key : t.tableNo);
            o.put("chapterNo", t.chapterNo);
            o.put("title", t.title);
            o.put("columns", t.headers.size());
            o.put("rows", t.rows.size());
            o.put("fromExcel", t.fromExcel);
            o.put("sourceFile", t.sourceFile);
            if (t.headers != null && !t.headers.isEmpty()) {
                o.put("headers", t.headers);
            }
            arr.add(o);
        }
        return arr;
    }

    // ==================================================== Excel 解析

    private boolean isExcel(Map<String, Object> m) {
        String type = str(m.get("file_type"));
        String ext = str(m.get("ext")).toLowerCase(Locale.ROOT);
        String name = str(m.get("file_name")).toLowerCase(Locale.ROOT);
        return "excel".equalsIgnoreCase(type) || "xlsx".equals(ext) || "xls".equals(ext)
                || name.endsWith(".xlsx") || name.endsWith(".xls");
    }

    private static final class TableCandidate {
        final MaterialTable table;
        final int score;

        TableCandidate(MaterialTable table, int score) {
            this.table = table;
            this.score = score;
        }
    }

    private Map<String, TableCandidate> readWorkbookCandidates(byte[] bytes, String fileName) throws Exception {
        Map<String, TableCandidate> out = new LinkedHashMap<>();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            DataFormatter fmt = new DataFormatter();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet sheet = wb.getSheetAt(i);
                if (sheet == null) {
                    continue;
                }
                String name = sheet.getSheetName() == null ? "" : sheet.getSheetName().trim();
                boolean matchedChapter3 = false;
                for (TableSpec spec : CHAPTER3_SPECS) {
                    int score = matchScore(name, spec);
                    if (score <= 0) {
                        continue;
                    }
                    matchedChapter3 = true;
                    TableCandidate existing = out.get(spec.key);
                    if (existing != null && existing.score >= score) {
                        continue;
                    }
                    try {
                        MaterialTable table = parseSheet(sheet, fmt, spec, name, fileName);
                        if (table != null && !table.headers.isEmpty()) {
                            out.put(spec.key, new TableCandidate(table, score));
                        }
                    } catch (Exception e) {
                        log.warn("解析工作表失败 sheet={} file={}: {}", name, fileName, e.getMessage());
                    }
                }
                // 通用表注册：识别其他章节表（如 2.1-1、3.1-1、5.2-1），仅用于表清单/表头摘要
                if (!matchedChapter3) {
                    Matcher gm = GENERIC_TABLE_NO.matcher(name);
                    if (gm.find()) {
                        int chapter = Integer.parseInt(gm.group(1));
                        if (chapter >= 1 && chapter <= 7) {
                            String tableNo = gm.group(1) + "." + gm.group(2)
                                    + (gm.group(3) == null ? "" : "-" + gm.group(3));
                            if (!out.containsKey(tableNo)) {
                                TableSpec dyn = new TableSpec(tableNo, "表" + tableNo + " " + name, chapter,
                                        false, false, List.of(), List.of(), List.of());
                                try {
                                    MaterialTable table = parseSheet(sheet, fmt, dyn, name, fileName);
                                    if (table != null && !table.headers.isEmpty()) {
                                        out.put(tableNo, new TableCandidate(table, 1));
                                    }
                                } catch (Exception e) {
                                    log.debug("解析其他章节工作表失败 sheet={}: {}", name, e.getMessage());
                                }
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private int matchScore(String sheetName, TableSpec spec) {
        String compact = compact(sheetName);
        for (String token : spec.numberTokens) {
            if (compact.contains(compact(token))) {
                return 3;
            }
        }
        int hits = 0;
        for (String kw : spec.keywords) {
            if (compact.contains(compact(kw))) {
                hits++;
            }
        }
        if (hits == spec.keywords.size() && hits > 0) {
            return 2;
        }
        return 0;
    }

    private MaterialTable parseSheet(Sheet sheet, DataFormatter fmt, TableSpec spec, String sheetName, String fileName) {
        int maxRow = sheet.getLastRowNum();
        int maxCol = 0;
        for (int r = 0; r <= maxRow; r++) {
            Row row = sheet.getRow(r);
            if (row != null) {
                maxCol = Math.max(maxCol, row.getLastCellNum());
            }
        }
        if (maxCol <= 0 || maxRow < 0) {
            return null;
        }
        List<List<String>> grid = new ArrayList<>();
        for (int r = 0; r <= maxRow; r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>(maxCol);
            for (int c = 0; c < maxCol; c++) {
                Cell cell = row == null ? null : row.getCell(c);
                cells.add(cellText(cell, fmt));
            }
            grid.add(cells);
        }
        // 合并单元格：把左上角值填充到整个合并区域（表头合并、类型列合并都需要展开）
        try {
            for (CellRangeAddress region : sheet.getMergedRegions()) {
                int fr = region.getFirstRow();
                int fc = region.getFirstColumn();
                if (fr < 0 || fr >= grid.size() || fc < 0 || fc >= maxCol) {
                    continue;
                }
                String val = grid.get(fr).get(fc);
                if (val == null || val.isBlank()) {
                    continue;
                }
                for (int r = fr; r <= Math.min(region.getLastRow(), grid.size() - 1); r++) {
                    for (int c = fc; c <= Math.min(region.getLastColumn(), maxCol - 1); c++) {
                        if (grid.get(r).get(c).isBlank()) {
                            grid.get(r).set(c, val);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("展开合并单元格失败 sheet={}: {}", sheetName, e.getMessage());
        }

        int dataStart = detectDataStart(grid);
        int headerRows = Math.max(1, dataStart);
        MaterialTable table = new MaterialTable();
        table.key = spec.key;
        table.tableNo = spec.key;
        table.chapterNo = spec.chapterNo;
        table.title = formatTitle(sheetName, spec.title);
        table.fromExcel = true;
        table.sourceFile = fileName;

        // 每个列的最终表头 + 数据
        List<Integer> usedCols = new ArrayList<>();
        for (int c = 0; c < maxCol; c++) {
            boolean hasData = false;
            for (int r = dataStart; r < grid.size(); r++) {
                if (!grid.get(r).get(c).isBlank()) {
                    hasData = true;
                    break;
                }
            }
            String header = combineHeader(grid, headerRows, c);
            if (header.isBlank() && hasData) {
                header = inferHeader(grid, dataStart, c);
            }
            if (!header.isBlank() || hasData) {
                if (!header.isBlank() || hasData) {
                    usedCols.add(c);
                }
            }
        }
        Map<String, Integer> seenHeaders = new LinkedHashMap<>();
        for (int c : usedCols) {
            String header = combineHeader(grid, headerRows, c);
            if (header.isBlank()) {
                header = inferHeader(grid, dataStart, c);
            }
            String unique = dedupeHeader(header, seenHeaders);
            table.headers.add(unique);
        }
        if (table.headers.isEmpty()) {
            table.headers.addAll(spec.fallbackHeaders);
            usedCols.clear();
            for (int i = 0; i < table.headers.size(); i++) {
                usedCols.add(i);
            }
        }
        // 数据行：跳过完全空行；展开后的合并单元格值逐行保留
        for (int r = dataStart; r < grid.size(); r++) {
            List<String> raw = grid.get(r);
            boolean any = false;
            for (int c : usedCols) {
                if (c < raw.size() && !raw.get(c).isBlank()) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                continue;
            }
            List<String> row = new ArrayList<>();
            for (int c : usedCols) {
                row.add(c < raw.size() ? raw.get(c) : "");
            }
            table.rows.add(row);
        }
        // 如果前两行是单位/空行误判成数据，剔除首列非编号且全空的行已处理；这里仅保留真实数据
        table.sourceRowCount = table.rows.size();
        if (table.rows.isEmpty()) {
            table.rows.add(emptyRow(table.headers.size()));
        }
        if (spec.photoColumn && table.headers.stream().noneMatch(PHOTO_COLUMN::equals)) {
            table.headers.add(PHOTO_COLUMN);
            for (List<String> row : table.rows) {
                row.add(PHOTO_PLACEHOLDER);
            }
        }
        return table;
    }

    private static int detectDataStart(List<List<String>> grid) {
        for (int r = 1; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            String first = firstNonEmpty(row);
            if (first != null && first.matches("\\d+(?:\\.0+)?") && nonEmptyCount(row) >= 2) {
                return r;
            }
        }
        return grid.isEmpty() ? 0 : 1;
    }

    private static String combineHeader(List<List<String>> grid, int headerRows, int col) {
        List<String> parts = new ArrayList<>();
        for (int r = 0; r < Math.min(headerRows, grid.size()); r++) {
            List<String> row = grid.get(r);
            if (col >= row.size()) {
                continue;
            }
            String v = row.get(col);
            if (v == null || v.isBlank()) {
                continue;
            }
            v = v.trim();
            if (parts.contains(v)) {
                continue;
            }
            parts.add(v);
        }
        if (parts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() == 0) {
                sb.append(p);
            } else if (p.startsWith("（") || p.startsWith("(")) {
                sb.append(p);
            } else {
                sb.append(p);
            }
        }
        return sb.toString();
    }

    private static String inferHeader(List<List<String>> grid, int dataStart, int col) {
        List<String> vals = new ArrayList<>();
        for (int r = dataStart; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            if (col < row.size() && !row.get(col).isBlank()) {
                vals.add(row.get(col).trim());
            }
        }
        if (vals.isEmpty()) {
            return "";
        }
        boolean allYesNo = vals.stream().allMatch(v -> "是".equals(v) || "否".equals(v));
        if (allYesNo) {
            return "是否需进行隐患分析";
        }
        boolean allConclusion = vals.stream().allMatch(v -> v.startsWith("是") || v.startsWith("否"));
        if (allConclusion) {
            return "排查结论";
        }
        boolean anyAnalysis = vals.stream().anyMatch(v -> v.contains("分析"));
        if (anyAnalysis) {
            return "隐患分析意见";
        }
        boolean anyExclude = vals.stream().anyMatch(v -> v.contains("排除") || v.contains("新增"));
        if (anyExclude) {
            return "调查结论";
        }
        return "补充列" + (col + 1);
    }

    private static String dedupeHeader(String header, Map<String, Integer> seen) {
        String h = header == null ? "" : header.trim();
        if (h.isEmpty()) {
            h = "列" + (seen.size() + 1);
        }
        Integer n = seen.get(h);
        if (n == null) {
            seen.put(h, 1);
            return h;
        }
        int next = n + 1;
        seen.put(h, next);
        String unique = h + "（" + next + "）";
        while (seen.containsKey(unique)) {
            next++;
            seen.put(h, next);
            unique = h + "（" + next + "）";
        }
        seen.put(unique, 1);
        return unique;
    }

    private static String formatTitle(String sheetName, String fallback) {
        String name = sheetName == null || sheetName.isBlank() ? fallback : sheetName.trim();
        Matcher m = TABLE_NO.matcher(name);
        if (m.matches()) {
            return m.group(1).replace(" ", "") + " " + m.group(2).trim();
        }
        return name;
    }

    private MaterialTable placeholderTable(TableSpec spec) {
        MaterialTable t = new MaterialTable();
        t.key = spec.key;
        t.tableNo = spec.key;
        t.chapterNo = spec.chapterNo;
        t.title = spec.title;
        t.fromExcel = false;
        t.headers.addAll(spec.fallbackHeaders);
        t.headers.add(PHOTO_COLUMN);
        t.rows.add(emptyRow(t.headers.size()));
        t.rows.get(0).set(0, "暂无调查数据");
        t.rows.get(0).set(t.headers.size() - 1, "");
        return t;
    }

    private static List<String> emptyRow(int size) {
        List<String> row = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            row.add("");
        }
        return row;
    }

    private static String cellText(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return "";
        }
        try {
            String v = fmt.formatCellValue(cell);
            return v == null ? "" : v.replace("\r", " ").replace("\n", " ").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static String compact(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("\\s+", "")
                .replace('（', '(').replace('）', ')')
                .replace('：', ':').toLowerCase(Locale.ROOT);
    }

    private static String firstNonEmpty(List<String> row) {
        for (String v : row) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static int nonEmptyCount(List<String> row) {
        int n = 0;
        for (String v : row) {
            if (v != null && !v.isBlank()) {
                n++;
            }
        }
        return n;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static Long toLong(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return o == null ? null : Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}