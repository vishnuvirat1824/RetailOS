package com.retailos.billing;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.openpdf.text.*;
import org.openpdf.text.pdf.*;
import org.springframework.stereotype.Component;

@Component
class InvoicePdf {
    private static final Color INK = new Color(22, 39, 58);
    private static final Color MUTED = new Color(80, 98, 116);
    private static final Color RULE = new Color(222, 230, 237);
    private static final Color LIGHT = new Color(242, 247, 251);
    private static final Font TITLE = new Font(Font.HELVETICA, 27, Font.BOLD, INK);
    private static final Font BODY = new Font(Font.HELVETICA, 9, Font.NORMAL, INK);
    private static final Font SMALL = new Font(Font.HELVETICA, 8, Font.NORMAL, MUTED);
    private static final Font LABEL = new Font(Font.HELVETICA, 9, Font.BOLD, INK);
    private static final Font WHITE = new Font(Font.HELVETICA, 8, Font.BOLD, Color.WHITE);

    byte[] render(InvoiceService.InvoiceData data) {
        var invoice = data.invoice();
        var bytes = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 36, 36, 36, 45);
        try {
            var writer = PdfWriter.getInstance(document, bytes);
            writer.setPageEvent(new PdfPageEventHelper() {
                @Override
                public void onEndPage(PdfWriter page, Document doc) {
                    ColumnText.showTextAligned(page.getDirectContent(), Element.ALIGN_LEFT,
                        new Phrase("RetailOS  /  " + invoice.number(), SMALL), doc.left(), 27, 0);
                    ColumnText.showTextAligned(page.getDirectContent(), Element.ALIGN_RIGHT,
                        new Phrase("Page " + page.getPageNumber(), SMALL), doc.right(), 27, 0);
                }
            });
            document.addTitle("GST invoice " + invoice.number());
            document.open();
            addHeader(document, invoice);
            addItems(document, data);
            addTotals(document, invoice);
            document.close();
            return bytes.toByteArray();
        } catch (DocumentException exception) {
            throw new IllegalStateException("Could not render invoice", exception);
        } finally {
            if (document.isOpen()) {
                document.close();
            }
        }
    }

    private static void addHeader(Document document, InvoiceService.Invoice invoice) throws DocumentException {
        document.add(new Paragraph("RetailOS  /  POINT OF SALE", LABEL));
        document.add(new Paragraph("GST invoice", TITLE));
        String date = DateTimeFormatter.ofPattern("dd MMM uuuu, HH:mm z", Locale.ENGLISH)
            .withZone(zone(invoice.timezone())).format(invoice.date());
        var metadata = new Paragraph(invoice.number() + "   |   " + date + "   |   " + invoice.status(), BODY);
        metadata.setSpacingAfter(16);
        document.add(metadata);

        var parties = table(1, 1);
        parties.addCell(cell("SELLER", LABEL, LIGHT, Element.ALIGN_LEFT));
        parties.addCell(cell("BILL TO", LABEL, LIGHT, Element.ALIGN_LEFT));
        parties.addCell(cell(party(invoice.seller(), invoice.sellerAddress(), invoice.sellerGstin()), BODY, Color.WHITE,
            Element.ALIGN_LEFT));
        parties.addCell(cell(party(or(invoice.buyer(), "Walk-in customer"), invoice.buyerAddress(), invoice.buyerGstin()),
            BODY, Color.WHITE, Element.ALIGN_LEFT));
        document.add(parties);
        String info = "Order " + invoice.orderNumber();
        if (invoice.supplyState() != null) {
            info += "   |   Supply state: " + invoice.supplyState();
        }
        var order = new Paragraph(info + "   |   " + or(invoice.currency(), "INR"), SMALL);
        order.setSpacingBefore(8);
        order.setSpacingAfter(14);
        document.add(order);
    }

    private static void addItems(Document document, InvoiceService.InvoiceData data) throws DocumentException {
        var table = table(2.9f, .85f, 1.05f, 1.05f, 1.1f, .7f, 1.2f);
        for (String column : new String[]{"ITEM / HSN", "QTY", "UNIT", "DISCOUNT", "TAXABLE", "GST", "TOTAL"}) {
            table.addCell(cell(column, WHITE, INK, Element.ALIGN_LEFT));
        }
        table.setHeaderRows(1);
        int row = 0;
        for (var item : data.items()) {
            Color background = row++ % 2 == 0 ? Color.WHITE : LIGHT;
            String hsn = item.hsn() == null ? "" : " / HSN " + item.hsn();
            table.addCell(cell(item.name() + "\n" + item.sku() + hsn, BODY, background, Element.ALIGN_LEFT));
            for (String value : new String[]{item.quantity().stripTrailingZeros().toPlainString(), amount(item.price()),
                amount(item.discount()), amount(item.taxable()), item.gstRate().stripTrailingZeros().toPlainString() + "%",
                amount(item.total())}) {
                table.addCell(cell(value, BODY, background, Element.ALIGN_RIGHT));
            }
        }
        document.add(table);
    }

    private static void addTotals(Document document, InvoiceService.Invoice invoice) throws DocumentException {
        var totals = table(3, 2);
        totals.setWidthPercentage(53);
        totals.setHorizontalAlignment(Element.ALIGN_RIGHT);
        totals.setSpacingBefore(14);
        totals.setKeepTogether(true);
        totalRow(totals, "Subtotal", invoice.subtotal(), false);
        totalRow(totals, "Discount", invoice.discount(), false);
        totalRow(totals, "Taxable amount", invoice.taxable(), false);
        totalRow(totals, "CGST", invoice.cgst(), false);
        totalRow(totals, "SGST", invoice.sgst(), false);
        totalRow(totals, "IGST", invoice.igst(), false);
        totalRow(totals, "Invoice total " + or(invoice.currency(), "INR"), invoice.total(), true);
        if (invoice.refunded().signum() > 0) {
            totalRow(totals, "Refunded", invoice.refunded(), false);
        }
        document.add(totals);
        var note = new Paragraph("RetailOS demo checkout. Payment and refund activity is simulated.", SMALL);
        note.setSpacingBefore(12);
        document.add(note);
    }

    private static void totalRow(PdfPTable table, String label, BigDecimal value, boolean emphasized) {
        Color bg = emphasized ? INK : LIGHT;
        Font font = emphasized ? WHITE : BODY;
        table.addCell(cell(label, font, bg, Element.ALIGN_LEFT));
        table.addCell(cell(amount(value), font, bg, Element.ALIGN_RIGHT));
    }

    private static PdfPTable table(float... widths) {
        var table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setSplitLate(false);
        return table;
    }

    private static PdfPCell cell(String value, Font font, Color background, int alignment) {
        var cell = new PdfPCell(new Phrase(value, font));
        cell.setPadding(7);
        cell.setBackgroundColor(background);
        cell.setBorderColor(RULE);
        cell.setBorderWidth(.45f);
        cell.setHorizontalAlignment(alignment);
        return cell;
    }

    private static String party(String name, String address, String gstin) {
        return or(name, "RetailOS store") + (address == null ? "" : "\n" + address)
            + (gstin == null ? "" : "\nGSTIN: " + gstin);
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String amount(BigDecimal amount) {
        BigDecimal normalized = amount.stripTrailingZeros();
        return normalized.setScale(Math.max(2, normalized.scale()), RoundingMode.UNNECESSARY).toPlainString();
    }

    private static ZoneId zone(String timezone) {
        try {
            return timezone == null ? ZoneOffset.UTC : ZoneId.of(timezone);
        } catch (DateTimeException exception) {
            return ZoneOffset.UTC;
        }
    }
}
