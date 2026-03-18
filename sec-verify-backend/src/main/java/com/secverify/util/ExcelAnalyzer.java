package com.secverify.util;

import lombok.extern.slf4j.Slf4j;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Excel 文件分析工具类
 * 读取 .xlsx/.xls 文件，输出结构化文本摘要
 * 摘要直接存入 OcrResult.ocrText 以复用现有匹配流程
 */
@Slf4j
public class ExcelAnalyzer {

    /** IP 地址正则 */
    private static final Pattern IP_PATTERN =
            Pattern.compile("\\b(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})\\b");

    /** 最大采样行数 */
    private static final int MAX_SAMPLE_ROWS = 5;

    /** 每个单元格最大读取字符数 */
    private static final int MAX_CELL_LENGTH = 200;

    /**
     * 分析 Excel 文件，返回文本摘要
     *
     * @param excelFile Excel 文件 (.xlsx 或 .xls)
     * @return 结构化文本摘要，包含工作表信息、行列数、样本数据、IP 统计等
     */
    public static String analyzeExcel(File excelFile) throws IOException {
        String fileName = excelFile.getName().toLowerCase();
        boolean isXlsx = fileName.endsWith(".xlsx");

        try (FileInputStream fis = new FileInputStream(excelFile);
             BufferedInputStream bis = new BufferedInputStream(fis);
             Workbook workbook = isXlsx ? new XSSFWorkbook(bis) : new HSSFWorkbook(bis)) {

            StringBuilder sb = new StringBuilder();
            sb.append("【Excel文件分析】").append(excelFile.getName()).append("\n");
            sb.append("工作表数量: ").append(workbook.getNumberOfSheets()).append("\n\n");

            int totalIpCount = 0;
            int totalRows = 0;

            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                String sheetName = sheet.getSheetName();
                int lastRow = sheet.getLastRowNum();
                int rowCount = lastRow + 1;
                totalRows += rowCount;

                sb.append("--- 工作表: ").append(sheetName).append(" ---\n");
                sb.append("行数: ").append(rowCount).append("\n");

                // 读取列名（第一行）
                Row headerRow = sheet.getRow(0);
                List<String> headers = new ArrayList<>();
                int colCount = 0;
                if (headerRow != null) {
                    colCount = headerRow.getLastCellNum();
                    sb.append("列数: ").append(colCount).append("\n");
                    sb.append("列名: ");
                    for (int c = 0; c < colCount && c < 20; c++) {
                        Cell cell = headerRow.getCell(c);
                        String val = getCellText(cell);
                        headers.add(val);
                        if (c > 0) sb.append(" | ");
                        sb.append(val);
                    }
                    if (colCount > 20) {
                        sb.append(" | ... (共").append(colCount).append("列)");
                    }
                    sb.append("\n");
                }

                // 样本数据（前 5 行数据，跳过表头）
                int sampleCount = 0;
                sb.append("样本数据:\n");
                for (int r = 1; r <= lastRow && sampleCount < MAX_SAMPLE_ROWS; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) continue;

                    sb.append("  第").append(r + 1).append("行: ");
                    int cols = Math.min(row.getLastCellNum(), colCount > 0 ? colCount : 20);
                    for (int c = 0; c < cols && c < 20; c++) {
                        Cell cell = row.getCell(c);
                        String val = getCellText(cell);
                        if (c > 0) sb.append(" | ");
                        sb.append(val);
                    }
                    sb.append("\n");
                    sampleCount++;
                }

                // 统计 IP 地址数量
                int sheetIpCount = countIpAddresses(sheet);
                totalIpCount += sheetIpCount;
                if (sheetIpCount > 0) {
                    sb.append("IP地址数量: ").append(sheetIpCount).append("\n");
                }

                sb.append("\n");
            }

            // 汇总统计
            sb.append("=== 汇总 ===\n");
            sb.append("总行数: ").append(totalRows).append("\n");
            if (totalIpCount > 0) {
                sb.append("总IP地址数量: ").append(totalIpCount).append(" (共计 ")
                        .append(totalIpCount).append(" 条IP记录)\n");
            }

            return sb.toString();
        }
    }

    /**
     * 获取单元格文本值
     */
    private static String getCellText(Cell cell) {
        if (cell == null) return "";

        try {
            switch (cell.getCellType()) {
                case STRING:
                    String s = cell.getStringCellValue();
                    return s.length() > MAX_CELL_LENGTH ? s.substring(0, MAX_CELL_LENGTH) + "..." : s;
                case NUMERIC:
                    if (DateUtil.isCellDateFormatted(cell)) {
                        return cell.getLocalDateTimeCellValue().toString();
                    }
                    double d = cell.getNumericCellValue();
                    // 整数不显示小数点
                    if (d == Math.floor(d) && !Double.isInfinite(d)) {
                        return String.valueOf((long) d);
                    }
                    return String.valueOf(d);
                case BOOLEAN:
                    return String.valueOf(cell.getBooleanCellValue());
                case FORMULA:
                    try {
                        return cell.getStringCellValue();
                    } catch (Exception e) {
                        try {
                            return String.valueOf(cell.getNumericCellValue());
                        } catch (Exception e2) {
                            return "[公式]";
                        }
                    }
                case BLANK:
                    return "";
                default:
                    return "";
            }
        } catch (Exception e) {
            return "[读取失败]";
        }
    }

    /**
     * 统计工作表中的 IP 地址数量
     */
    private static int countIpAddresses(Sheet sheet) {
        int count = 0;
        for (int r = 0; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;

            for (int c = 0; c < row.getLastCellNum(); c++) {
                Cell cell = row.getCell(c);
                if (cell == null) continue;

                String text = "";
                try {
                    if (cell.getCellType() == CellType.STRING) {
                        text = cell.getStringCellValue();
                    } else if (cell.getCellType() == CellType.NUMERIC) {
                        text = String.valueOf(cell.getNumericCellValue());
                    }
                } catch (Exception ignored) {
                }

                if (!text.isEmpty()) {
                    Matcher matcher = IP_PATTERN.matcher(text);
                    while (matcher.find()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
