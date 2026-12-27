package com.archive.extract;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TabularFileParserTest {
    @Test
    void csvRowsBecomeStructuredRecordsWithHeaders() {
        String csv = "姓名,性别,邮箱\n林档案,女,lin@example.com\n\"赵,六\",男,zhao@example.com\n";
        List<Map<String, Object>> records = TabularFileParser.parse(csv.getBytes(StandardCharsets.UTF_8), "people.csv");

        assertEquals(2, records.size());
        assertEquals("林档案", records.get(0).get("姓名"));
        assertEquals("女", records.get(0).get("性别"));
        assertEquals("lin@example.com", records.get(0).get("邮箱"));
        assertTrue(String.valueOf(records.get(0).get("text")).contains("林档案"));
        assertEquals("赵,六", records.get(1).get("姓名"));
    }

    @Test
    void excelRowsKeepIdentifierDigits() throws Exception {
        byte[] workbook = excelBytes();
        List<Map<String, Object>> records = TabularFileParser.parse(workbook, "people.xlsx");

        assertEquals(1, records.size());
        assertEquals("林档案", records.get(0).get("姓名"));
        assertEquals("310101199003121234", records.get(0).get("证件号码"));
        assertEquals("中国", records.get(0).get("国籍"));
    }

    @Test
    void rejectsUnsupportedTabularFile() {
        IllegalArgumentException error = assertThrows(
            IllegalArgumentException.class,
            () -> TabularFileParser.parse("hello".getBytes(StandardCharsets.UTF_8), "notes.txt")
        );
        assertTrue(error.getMessage().contains("CSV") || error.getMessage().contains("Excel"));
    }

    private static byte[] excelBytes() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("人物");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("姓名");
            header.createCell(1).setCellValue("证件号码");
            header.createCell(2).setCellValue("国籍");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("林档案");
            row.createCell(1).setCellValue("310101199003121234");
            row.createCell(2).setCellValue("中国");
            workbook.write(out);
            return out.toByteArray();
        }
    }
}
