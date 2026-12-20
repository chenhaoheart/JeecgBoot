package org.jeecg.modules.airag.shreport.materialagent;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 3 章 Excel 原表抽取：表头合并、单位行、合并单元格展开、现场照片列、重复表头处理。
 */
class MaterialTableServiceTest {

    private final MaterialTableService service = new MaterialTableService();

    @Test
    void extractsChapter3SheetsWithPhotoColumnAndMergedCells() throws Exception {
        byte[] bytes = buildWorkbook();
        List<MaterialTableService.MaterialTable> tables = service.extractTables(bytes, "报告表格.xlsx");
        assertEquals(2, tables.size());

        MaterialTableService.MaterialTable t451 = tables.stream()
                .filter(t -> "4.5-1".equals(t.key)).findFirst().orElseThrow();
        assertTrue(t451.title.contains("表4.5-1"));
        assertTrue(t451.headers.contains("所在沟道"));
        assertTrue(t451.headers.contains("现场照片"));
        assertEquals(2, t451.rows.size());
        // 合并单元格 B3:B4（跨沟桥涵）应展开到两行
        int typeIdx = t451.headers.indexOf("类型");
        assertTrue(t451.rows.get(0).get(typeIdx).startsWith("跨沟桥涵"));
        assertTrue(t451.rows.get(1).get(typeIdx).startsWith("跨沟桥涵"));
        int photoIdx = t451.headers.indexOf("现场照片");
        assertEquals(MaterialTableService.PHOTO_PLACEHOLDER, t451.rows.get(0).get(photoIdx));

        MaterialTableService.MaterialTable t411 = tables.stream()
                .filter(t -> "4.1-1".equals(t.key)).findFirst().orElseThrow();
        assertTrue(t411.headers.contains("沟宽（m）"));
        assertTrue(t411.headers.contains("阻水库容（万m³）"));
        assertTrue(t411.headers.stream().anyMatch(h -> h.startsWith("是否需进行隐患分析")));
        assertTrue(t411.headers.stream().anyMatch(h -> h.startsWith("隐患分析意见")));
        assertTrue(t411.headers.contains("现场照片"));
        assertEquals(1, t411.rows.size());
        assertTrue(t411.rows.get(0).contains("7"));

        String md = t451.markdown();
        assertTrue(md.contains("**表4.5-1 潜在隐患点外业调查成果**"));
        assertTrue(md.contains("现场照片"));
        assertTrue(md.contains(MaterialTableService.PHOTO_PLACEHOLDER));
        assertFalse(md.contains("null"));
    }

    private byte[] buildWorkbook() throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s451 = wb.createSheet("表4.5-1潜在隐患点外业调查成果");
            setRow(s451, 0, "序号", "类型", "类号", "名称", "所处防治对象", "所在", "经度（°）", "纬度（°）", "备注");
            setRow(s451, 1, "", "", "", "", "", "沟道", "", "", "");
            setRow(s451, 2, "1", "跨沟桥涵（2）", "1", "甲村跨沟桥涵1", "甲村", "甲沟", "101.1", "36.1", "");
            setRow(s451, 3, "2", "", "2", "甲村跨沟桥涵2", "甲村", "甲沟", "101.2", "36.2", "");
            s451.addMergedRegion(new CellRangeAddress(2, 3, 1, 1));

            Sheet s411 = wb.createSheet("表4.1-1跨沟道路、桥涵和塘(堰)坝调查成果表");
            setRow(s411, 0, "序号", "隐患名称", "所处防治对象", "河流水系", "经度（°）", "纬度（°）", "沟宽", "沟深",
                    "涵洞/桥长（m）", "涵洞/桥宽（m）", "涵洞/桥高（m）", "阻水面积比（%）", "阻水库容", "类型", "备注", "", "", "河流水系");
            setRow(s411, 1, "", "", "", "", "", "", "（m）", "（m）", "", "", "", "", "（万m³）", "", "", "", "", "");
            setRow(s411, 2, "1", "甲村跨沟桥涵1", "甲村", "甲沟", "101.1", "36.1", "7", "3.87", "7.5", "7", "3.9", "13", "0.14",
                    "跨沟桥涵", "调查新增", "是", "需进行隐患分析", "甲村主沟");
            try {
                wb.write(out);
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            return out.toByteArray();
        }
    }

    private static void setRow(Sheet sheet, int r, String... values) {
        Row row = sheet.createRow(r);
        for (int i = 0; i < values.length; i++) {
            row.createCell(i).setCellValue(values[i]);
        }
    }
}