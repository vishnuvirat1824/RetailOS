package com.retailos.analytics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import static com.retailos.analytics.AnalyticsModels.*;

@Component
class AnalyticsExcel {
    private static final String[] METRICS = {"Orders", "Paid incl. GST", "Refunded incl. GST", "Net collected",
        "Net revenue ex. GST", "Cost of goods", "Est. gross profit", "Orders missing cost"};

    byte[] export(Report report) {
        try (var workbook = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var styles = new Styles(workbook);
            Sheet summary = sheet(workbook, "Summary", "RetailOS sales report", styles, 27, 22, 25, 23, 23, 23, 24, 23);
            row(summary, 2, styles, report.from(), report.to(), report.timezone(), report.currency());
            row(summary, 1, styles, "From", "Through", "Store timezone", "Currency");
            header(summary, 4, styles, METRICS);
            row(summary, 5, styles, values(report.totals()));
            row(summary, 7, styles, "Revenue is grouped by original sale date. Refunds are applied to that sale.");
            row(summary, 8, styles, "Cost and profit are blank when any order lacks a saved cost.");

            Sheet trend = sheet(workbook, "Sales trend", "Sales by " + report.groupBy().name().toLowerCase(java.util.Locale.ROOT),
                styles, 17, 13, 21, 21, 20, 23, 20, 23, 24);
            var trendHeaders = new String[METRICS.length + 1];
            trendHeaders[0] = "Period start";
            System.arraycopy(METRICS, 0, trendHeaders, 1, METRICS.length);
            header(trend, 3, styles, trendHeaders);
            int index = 4;
            for (Period period : report.trend()) {
                Object[] data = new Object[trendHeaders.length];
                data[0] = period.periodStart();
                System.arraycopy(values(period.totals()), 0, data, 1, METRICS.length);
                row(trend, index++, styles, data);
            }
            filter(trend, 3, index - 1, trendHeaders.length);

            Sheet top = sheet(workbook, "Top products", "Top products by units sold", styles, 9, 24, 49, 18, 26);
            header(top, 3, styles, "Rank", "SKU", "Product", "Units sold", "Booked sales ex. GST");
            index = 4;
            for (Product product : report.topProducts()) {
                row(top, index, styles, (long) index - 3, product.sku(), product.name(), product.unitsSold(),
                    product.bookedSalesExGst());
                index++;
            }
            filter(top, 3, index - 1, 5);
            workbook.write(bytes);
            return bytes.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not export sales workbook", exception);
        }
    }

    private static Object[] values(Totals totals) {
        return new Object[]{totals.orders(), totals.paid(), totals.refunded(), totals.netCollected(),
            totals.netRevenueExGst(), totals.costOfGoods(), totals.estimatedGrossProfit(), totals.ordersWithoutCost()};
    }

    private static Sheet sheet(Workbook workbook, String name, String title, Styles styles, int... widths) {
        Sheet sheet = workbook.createSheet(name);
        sheet.setDisplayGridlines(false);
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
        }
        Row row = sheet.createRow(0);
        row.setHeightInPoints(25);
        Cell cell = row.createCell(0);
        cell.setCellStyle(styles.title);
        cell.setCellValue(title);
        return sheet;
    }

    private static void header(Sheet sheet, int index, Styles styles, String... labels) {
        Row row = sheet.createRow(index);
        row.setHeightInPoints(23);
        for (int i = 0; i < labels.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(labels[i]);
            cell.setCellStyle(styles.header);
        }
    }

    private static void row(Sheet sheet, int index, Styles styles, Object... values) {
        Row row = sheet.createRow(index);
        row.setHeightInPoints(16);
        for (int i = 0; i < values.length; i++) {
            Cell cell = row.createCell(i);
            switch (values[i]) {
                case LocalDate date -> {
                    cell.setCellValue(date);
                    cell.setCellStyle(styles.date);
                }
                case BigDecimal decimal -> {
                    cell.setCellValue(decimal.doubleValue());
                    cell.setCellStyle(styles.decimal);
                }
                case Number number -> {
                    cell.setCellValue(number.doubleValue());
                    cell.setCellStyle(styles.integer);
                }
                case String text -> {
                    cell.setCellValue(text);
                    cell.setCellStyle(styles.text);
                }
                case null -> cell.setCellStyle(styles.decimal);
                default -> throw new IllegalArgumentException("Unexpected analytics value");
            }
        }
    }

    private static void filter(Sheet sheet, int header, int last, int columns) {
        sheet.createFreezePane(0, header + 1);
        sheet.setAutoFilter(new CellRangeAddress(header, last, 0, columns - 1));
    }

    private static final class Styles {
        final CellStyle title;
        final CellStyle header;
        final CellStyle text;
        final CellStyle date;
        final CellStyle decimal;
        final CellStyle integer;

        Styles(Workbook workbook) {
            title = style(workbook, 16, true, IndexedColors.DARK_BLUE);
            header = style(workbook, 10, true, IndexedColors.WHITE);
            header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setAlignment(HorizontalAlignment.CENTER);
            text = style(workbook, 10, false, IndexedColors.BLACK);
            date = number(workbook, "yyyy-mm-dd");
            decimal = number(workbook, "#,##0.00##;[Red](#,##0.00##);0.00");
            integer = number(workbook, "#,##0");
        }

        private static CellStyle number(Workbook workbook, String format) {
            var style = style(workbook, 10, false, IndexedColors.BLACK);
            style.setAlignment(HorizontalAlignment.RIGHT);
            style.setDataFormat(workbook.createDataFormat().getFormat(format));
            return style;
        }

        private static CellStyle style(Workbook workbook, int size, boolean bold, IndexedColors color) {
            var font = workbook.createFont();
            font.setFontName("Calibri");
            font.setFontHeightInPoints((short) size);
            font.setBold(bold);
            font.setColor(color.getIndex());
            var style = workbook.createCellStyle();
            style.setFont(font);
            style.setVerticalAlignment(VerticalAlignment.CENTER);
            return style;
        }
    }
}
