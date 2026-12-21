package org.jeecg.modules.airag.shreport.util;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileInputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外业调查成果表导出 Word 时补齐序号，且列与表头不错位。
 */
class ReportWordBuilderSerialTest {

    @TempDir
    File tempDir;

    @Test
    void serialColumnIsInsertedWithoutShiftingPhotoAndRemarkCells() throws Exception {
        String content = "# 三、外业调查成果\n\n"
                + "**表3-2 高阻水桥涵坝调查表**\n\n"
                + "| 名称 | 编码 | 备注 | 现场照片 |\n"
                + "| --- | --- | --- | --- |\n"
                + "| 甲村桥涵 | 001 | 桥体受损 | 【照片:001】 |\n"
                + "| 乙村桥涵 | 002 | 淤积严重 | 【照片:002】 |\n";
        Map<String, Object> chapter = new LinkedHashMap<>();
        chapter.put("chapter_no", 3);
        chapter.put("chapter_name", "三、外业调查成果");
        chapter.put("content", content);
        chapter.put("status", "待审核");
        chapter.put("lymc", "测试流域");

        File docx = ReportWordBuilder.build(List.of(chapter), tempDir.getAbsolutePath(), "serial-test");
        assertTrue(docx.isFile());

        try (FileInputStream in = new FileInputStream(docx); XWPFDocument doc = new XWPFDocument(in)) {
            assertEquals(1, doc.getTables().size());
            XWPFTable table = doc.getTables().get(0);
            assertEquals(5, table.getRow(0).getTableCells().size());
            assertEquals("序号", table.getRow(0).getCell(0).getText());
            assertEquals("名称", table.getRow(0).getCell(1).getText());
            assertEquals("备注", table.getRow(0).getCell(3).getText());
            assertEquals("现场照片", table.getRow(0).getCell(4).getText());

            assertEquals("1", table.getRow(1).getCell(0).getText());
            assertEquals("甲村桥涵", table.getRow(1).getCell(1).getText());
            assertEquals("桥体受损", table.getRow(1).getCell(3).getText());
            assertEquals("【照片:001】", table.getRow(1).getCell(4).getText());
            assertEquals("2", table.getRow(2).getCell(0).getText());
            assertEquals("【照片:002】", table.getRow(2).getCell(4).getText());
        }
    }

    @Test
    void existingSerialColumnIsRenumbered() throws Exception {
        String content = "# 三、外业调查成果\n\n"
                + "**表4.1-1 跨沟道路、桥涵和塘（堰）坝调查成果表**\n\n"
                + "| 编号 | 隐患名称 | 备注 | 现场照片 |\n"
                + "| --- | --- | --- | --- |\n"
                + "| 9 | 甲村桥涵 | 需复核 | （待粘贴照片） |\n";
        Map<String, Object> chapter = new LinkedHashMap<>();
        chapter.put("chapter_no", 3);
        chapter.put("chapter_name", "三、外业调查成果");
        chapter.put("content", content);
        chapter.put("status", "待审核");
        chapter.put("lymc", "测试流域");

        File docx = ReportWordBuilder.build(List.of(chapter), tempDir.getAbsolutePath(), "serial-existing-test");
        try (FileInputStream in = new FileInputStream(docx); XWPFDocument doc = new XWPFDocument(in)) {
            XWPFTable table = doc.getTables().get(0);
            assertEquals("编号", table.getRow(0).getCell(0).getText());
            assertEquals("现场照片", table.getRow(0).getCell(3).getText());
            assertEquals("1", table.getRow(1).getCell(0).getText());
            assertEquals("甲村桥涵", table.getRow(1).getCell(1).getText());
            assertEquals("需复核", table.getRow(1).getCell(2).getText());
            assertEquals("（待粘贴照片）", table.getRow(1).getCell(3).getText());
        }
    }
}
