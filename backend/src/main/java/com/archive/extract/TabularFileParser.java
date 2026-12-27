package com.archive.extract;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class TabularFileParser {
    private TabularFileParser() {
    }

    public static List<Map<String, Object>> parse(byte[] content, String filename) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".csv")) {
            return recordsFromRows(readCsv(content == null ? new byte[0] : content));
        }
        if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
            return recordsFromRows(readExcel(content == null ? new byte[0] : content));
        }
        throw new IllegalArgumentException("请上传 CSV 或 Excel 文件");
    }

    private static List<List<String>> readCsv(byte[] content) {
        String text = new String(stripBom(content), StandardCharsets.UTF_8);
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(cell.toString().trim());
                cell.setLength(0);
            } else if (ch == '\n') {
                row.add(cell.toString().trim());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (ch != '\r') {
                cell.append(ch);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("CSV 引号未闭合");
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString().trim());
            rows.add(row);
        }
        return rows;
    }

    private static List<List<String>> readExcel(byte[] content) {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new IllegalArgumentException("Excel 文件没有工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();
            List<List<String>> rows = new ArrayList<>();
            int lastRow = sheet.getLastRowNum();
            for (int rowIndex = 0; rowIndex <= lastRow; rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) {
                    rows.add(List.of());
                    continue;
                }
                int lastCell = Math.max(row.getLastCellNum(), 0);
                List<String> values = new ArrayList<>();
                for (int cellIndex = 0; cellIndex < lastCell; cellIndex++) {
                    Cell cell = row.getCell(cellIndex);
                    values.add(cell == null ? "" : formatter.formatCellValue(cell).trim());
                }
                rows.add(values);
            }
            return rows;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("无法读取 Excel 文件");
        }
    }

    private static List<Map<String, Object>> recordsFromRows(List<List<String>> rows) {
        int headerIndex = firstNonEmpty(rows);
        if (headerIndex < 0) {
            throw new IllegalArgumentException("表格缺少表头");
        }
        List<String> headers = uniqueHeaders(rows.get(headerIndex));
        if (headers.stream().allMatch(String::isBlank)) {
            throw new IllegalArgumentException("表格缺少表头");
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (int i = headerIndex + 1; i < rows.size(); i++) {
            List<String> values = rows.get(i);
            if (values.stream().allMatch(String::isBlank)) {
                continue;
            }
            Map<String, Object> record = new LinkedHashMap<>();
            List<String> textParts = new ArrayList<>();
            for (int column = 0; column < headers.size(); column++) {
                String header = headers.get(column);
                if (header.isBlank()) {
                    continue;
                }
                String value = column < values.size() ? values.get(column) : "";
                if (value.isBlank()) {
                    continue;
                }
                record.put(header, value);
                textParts.add(value);
            }
            if (record.isEmpty()) {
                continue;
            }
            record.put("text", String.join(" ", textParts));
            records.add(record);
        }
        if (records.isEmpty()) {
            throw new IllegalArgumentException("表格没有数据行");
        }
        return records;
    }

    private static List<String> uniqueHeaders(List<String> raw) {
        List<String> headers = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int i = 0; i < raw.size(); i++) {
            String header = raw.get(i) == null ? "" : raw.get(i).trim();
            if (header.isBlank()) {
                header = "列" + (i + 1);
            }
            int count = seen.getOrDefault(header, 0) + 1;
            seen.put(header, count);
            headers.add(count == 1 ? header : header + "_" + count);
        }
        return headers;
    }

    private static int firstNonEmpty(List<List<String>> rows) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).stream().anyMatch(value -> value != null && !value.isBlank())) {
                return i;
            }
        }
        return -1;
    }

    private static byte[] stripBom(byte[] content) {
        if (content.length >= 3
            && (content[0] & 0xFF) == 0xEF
            && (content[1] & 0xFF) == 0xBB
            && (content[2] & 0xFF) == 0xBF) {
            byte[] stripped = new byte[content.length - 3];
            System.arraycopy(content, 3, stripped, 0, stripped.length);
            return stripped;
        }
        return content;
    }
}
