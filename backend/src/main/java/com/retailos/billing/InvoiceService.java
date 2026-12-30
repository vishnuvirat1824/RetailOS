package com.retailos.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InvoiceService {
    record Item(String sku, String name, String hsn, BigDecimal quantity, BigDecimal price, BigDecimal discount,
                BigDecimal taxable, BigDecimal gstRate, BigDecimal total) {}

    record Invoice(String number, String orderNumber, Instant date, String status, String seller, String sellerAddress,
                   String sellerGstin, String buyer, String buyerAddress, String buyerGstin, String supplyState,
                   String currency, String timezone, BigDecimal subtotal, BigDecimal discount, BigDecimal taxable,
                   BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal total, BigDecimal refunded) {}

    record InvoiceData(Invoice invoice, List<Item> items) {}

    private final JdbcClient jdbc;

    InvoiceService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void snapshot(long store, long order) {
        String number = "INV" + Long.toString(order, 36).toUpperCase(Locale.ROOT);
        jdbc.sql("""
            INSERT INTO invoices (store_id, order_id, invoice_number, invoice_date, store_gstin_snapshot,
                customer_name_snapshot, customer_gstin_snapshot, billing_address_snapshot, subtotal, discount_amount,
                taxable_amount, cgst_amount, sgst_amount, igst_amount, total_amount, seller_name_snapshot,
                seller_address_snapshot, currency_snapshot, timezone_snapshot, supply_state_snapshot)
            SELECT o.store_id, o.id, :number, o.order_date, s.gstin, c.customer_name, c.gstin,
                NULLIF(CONCAT_WS(', ', c.address_line_1, c.address_line_2, c.city, c.state_name, c.postal_code), ''),
                o.subtotal, o.discount_amount, o.taxable_amount, o.cgst_amount, o.sgst_amount, o.igst_amount, o.total_amount,
                COALESCE(NULLIF(s.legal_name, ''), s.store_name),
                NULLIF(CONCAT_WS(', ', s.address_line_1, s.address_line_2, s.city, s.state_name, s.postal_code), ''),
                s.currency_code, s.timezone, CASE WHEN o.igst_amount > 0 THEN c.state_name ELSE s.state_name END
            FROM orders o JOIN store_settings s ON s.id = o.store_id
            LEFT JOIN customers c ON c.id = o.customer_id AND c.store_id = o.store_id
            WHERE o.store_id = :store AND o.id = :orderId
            """).param("store", store).param("orderId", order).param("number", number).update();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void issue(long store, long order, long actor) {
        if (jdbc.sql("SELECT id FROM store_settings WHERE id = ? AND active FOR SHARE")
            .param(store).query(Long.class).optional().isEmpty()
            || jdbc.sql("SELECT id FROM users WHERE store_id = ? AND id = ? AND status = 'ACTIVE' FOR SHARE")
                .params(store, actor).query(Long.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active employee required");
        }
        String status = jdbc.sql("SELECT status FROM orders WHERE store_id = ? AND id = ? FOR UPDATE")
            .params(store, order).query(String.class).optional().orElseThrow(InvoiceService::missing);
        boolean exists = jdbc.sql("SELECT id FROM invoices WHERE store_id = ? AND order_id = ?")
            .params(store, order).query(Long.class).optional().isPresent();
        if (exists) {
            return;
        }
        if (!List.of("PAID", "COMPLETED", "PARTIALLY_REFUNDED", "REFUNDED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is not eligible for invoicing");
        }
        snapshot(store, order);
    }

    @Transactional(readOnly = true)
    public InvoiceData find(long store, long order, Long owner) {
        Invoice invoice = jdbc.sql("""
            SELECT i.*, UNIX_TIMESTAMP(i.invoice_date) AS invoice_epoch, o.order_number, o.status, o.refunded_amount
            FROM invoices i JOIN orders o ON o.id = i.order_id AND o.store_id = i.store_id
            WHERE i.store_id = :store AND i.order_id = :orderId AND (:owner IS NULL OR o.created_by = :owner)
            """).param("store", store).param("orderId", order).param("owner", owner)
            .query((rs, row) -> new Invoice(rs.getString("invoice_number"), rs.getString("order_number"),
                epoch(rs.getBigDecimal("invoice_epoch")), rs.getString("status"), rs.getString("seller_name_snapshot"),
                rs.getString("seller_address_snapshot"), rs.getString("store_gstin_snapshot"),
                rs.getString("customer_name_snapshot"), rs.getString("billing_address_snapshot"),
                rs.getString("customer_gstin_snapshot"), rs.getString("supply_state_snapshot"),
                rs.getString("currency_snapshot"), rs.getString("timezone_snapshot"), rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("cgst_amount"),
                rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"), rs.getBigDecimal("total_amount"),
                rs.getBigDecimal("refunded_amount"))).optional().orElseThrow(InvoiceService::missing);
        List<Item> items = jdbc.sql("SELECT * FROM order_items WHERE order_id = ? ORDER BY id")
            .param(order).query((rs, row) -> new Item(rs.getString("sku_snapshot"), rs.getString("product_name_snapshot"),
                rs.getString("hsn_code_snapshot"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"),
                rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("gst_rate"),
                rs.getBigDecimal("line_total"))).list();
        return new InvoiceData(invoice, items);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice or order not found");
    }

    private static Instant epoch(BigDecimal value) {
        long seconds = value.longValue();
        return Instant.ofEpochSecond(seconds, value.subtract(BigDecimal.valueOf(seconds)).movePointRight(9).longValueExact());
    }
}
