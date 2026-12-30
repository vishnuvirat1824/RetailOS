package com.retailos.sale;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import static com.retailos.sale.SaleModels.*;

@Repository
class SaleRepository {
    record Product(long id, String sku, String name, String hsn, BigDecimal price, BigDecimal mrp,
                   BigDecimal gst, BigDecimal cost, boolean tracked) {}
    record Existing(long id, long creator, String fingerprint) {}
    record StockSold(long product, BigDecimal quantity) {}
    record Payment(long id, BigDecimal amount) {}

    private static final RowMapper<Order> ORDER = (rs, row) -> new Order(rs.getLong("id"),
        rs.getString("order_number"), rs.getObject("customer_id", Long.class), rs.getString("status"),
        rs.getTimestamp("order_date").toInstant(), rs.getLong("created_by"),
        amounts(rs, rs.getBigDecimal("subtotal"), "total_amount"), rs.getBigDecimal("paid_amount"),
        rs.getBigDecimal("refunded_amount"), instant(rs.getTimestamp("cancelled_at")), rs.getString("cancellation_reason"));

    private final NamedParameterJdbcTemplate jdbc;

    SaleRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Boolean> lockStore(long store) {
        return jdbc.queryForList("SELECT tax_inclusive FROM store_settings WHERE id = :store AND active FOR UPDATE",
            new MapSqlParameterSource("store", store), Boolean.class).stream().findFirst();
    }

    boolean activeActor(long store, long user) {
        return !jdbc.queryForList("""
            SELECT id FROM users WHERE store_id = :store AND id = :id AND status = 'ACTIVE' FOR SHARE
            """, keys(store, user), Long.class).isEmpty();
    }

    boolean activeCustomer(long store, long id) {
        return !jdbc.queryForList("SELECT id FROM customers WHERE store_id = :store AND id = :id AND active FOR SHARE",
            keys(store, id), Long.class).isEmpty();
    }

    Optional<Product> product(long store, long id) {
        return jdbc.query("SELECT * FROM products WHERE store_id = :store AND id = :id AND active FOR SHARE",
            keys(store, id), (rs, row) -> new Product(rs.getLong("id"), rs.getString("sku"),
                rs.getString("product_name"), rs.getString("hsn_code"), rs.getBigDecimal("selling_price"),
                rs.getBigDecimal("mrp"), rs.getBigDecimal("gst_rate"), rs.getBigDecimal("purchase_price"),
                rs.getBoolean("track_inventory")))
            .stream().findFirst();
    }

    Optional<Existing> byKey(long store, String key) {
        return jdbc.query("""
            SELECT id, created_by, checkout_fingerprint FROM orders WHERE store_id = :store AND idempotency_key = :key
            """, new MapSqlParameterSource("store", store).addValue("key", key),
            (rs, row) -> new Existing(rs.getLong(1), rs.getLong(2), rs.getString(3))).stream().findFirst();
    }

    Optional<Order> order(long store, long id, Long owner, boolean lock) {
        String sql = """
            SELECT * FROM orders WHERE store_id = :store AND id = :id AND (:owner IS NULL OR created_by = :owner)
            """;
        return jdbc.query(lock ? sql + " FOR UPDATE" : sql, keys(store, id).addValue("owner", owner), ORDER)
            .stream().findFirst();
    }

    boolean isCheckout(long store, long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT checkout_fingerprint IS NOT NULL FROM orders WHERE store_id = :store AND id = :id",
            keys(store, id), Boolean.class));
    }

    Page orders(long store, Long owner, int page, int size) {
        var params = new MapSqlParameterSource("store", store).addValue("owner", owner)
            .addValue("size", size).addValue("offset", (long) page * size);
        String filter = " FROM orders WHERE store_id = :store AND (:owner IS NULL OR created_by = :owner)";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + filter, params, Long.class);
        return new Page(jdbc.query("SELECT *" + filter + " ORDER BY order_date DESC, id DESC LIMIT :size OFFSET :offset",
            params, ORDER), page, size, total);
    }

    List<Line> lines(long order) {
        return jdbc.query("SELECT * FROM order_items WHERE order_id = :id ORDER BY product_id",
            new MapSqlParameterSource("id", order), (rs, row) -> new Line(rs.getLong("product_id"),
                rs.getString("sku_snapshot"), rs.getString("product_name_snapshot"), rs.getString("hsn_code_snapshot"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("mrp"),
                rs.getBigDecimal("gst_rate"), amounts(rs, rs.getBigDecimal("quantity").multiply(rs.getBigDecimal("unit_price"))
                    .setScale(4, RoundingMode.HALF_UP), "line_total")));
    }

    long insertOrder(long store, long actor, Long customer, String key, String fingerprint, Amounts amounts) {
        var params = totals(new MapSqlParameterSource("store", store), amounts)
            .addValue("actor", actor).addValue("customer", customer).addValue("number", "POS-" + UUID.randomUUID())
            .addValue("key", key).addValue("fingerprint", fingerprint);
        var generated = new GeneratedKeyHolder();
        jdbc.update("""
            INSERT INTO orders (store_id, customer_id, order_number, idempotency_key, checkout_fingerprint, status,
                subtotal, discount_amount, taxable_amount, cgst_amount, sgst_amount, igst_amount, total_amount,
                paid_amount, created_by)
            VALUES (:store, :customer, :number, :key, :fingerprint, 'COMPLETED', :subtotal, :discount,
                :taxable, :cgst, :sgst, :igst, :total, :total, :actor)
            """, params, generated, new String[]{"id"});
        return generated.getKey().longValue();
    }

    void insertLine(long order, Line line, BigDecimal cost) {
        var params = totals(new MapSqlParameterSource("id", order), line.amounts())
            .addValue("product", line.productId()).addValue("sku", line.sku()).addValue("name", line.name())
            .addValue("hsn", line.hsn()).addValue("quantity", line.quantity()).addValue("price", line.unitPrice())
            .addValue("mrp", line.mrp()).addValue("gst", line.gstRate()).addValue("cost", cost);
        jdbc.update("""
            INSERT INTO order_items (order_id, product_id, sku_snapshot, product_name_snapshot, hsn_code_snapshot,
                quantity, unit_price, mrp, discount_amount, taxable_amount, gst_rate, cgst_amount, sgst_amount,
                igst_amount, line_total, unit_cost_snapshot)
            VALUES (:id, :product, :sku, :name, :hsn, :quantity, :price, :mrp, :discount, :taxable,
                :gst, :cgst, :sgst, :igst, :total, :cost)
            """, params);
    }

    void recordPayment(long store, long order, long actor, BigDecimal amount) {
        jdbc.update("""
            INSERT INTO payments (store_id, order_id, payment_number, payment_method, status, amount, processed_by, paid_at)
            VALUES (:store, :id, :number, 'MOCK', 'SUCCESS', :amount, :actor, CURRENT_TIMESTAMP(6))
            """, keys(store, order).addValue("number", "PAY-" + UUID.randomUUID()).addValue("amount", amount)
            .addValue("actor", actor));
    }

    List<StockSold> stockSold(long store, long order) {
        return jdbc.query("""
            SELECT product_id, -quantity_change AS quantity FROM stock_movements
            WHERE store_id = :store AND reference_type = 'ORDER' AND reference_id = :id AND movement_type = 'SALE'
            ORDER BY product_id
            """, keys(store, order), (rs, row) -> new StockSold(rs.getLong(1), rs.getBigDecimal(2)));
    }

    List<Payment> lockMockPayments(long store, long order) {
        return jdbc.query("""
            SELECT id, amount FROM payments WHERE store_id = :store AND order_id = :id
                AND payment_method = 'MOCK' AND status = 'SUCCESS' FOR UPDATE
            """, keys(store, order), (rs, row) -> new Payment(rs.getLong(1), rs.getBigDecimal(2)));
    }

    void refundPayment(long store, long order, long actor, Payment payment, String reason) {
        var params = keys(store, order).addValue("payment", payment.id()).addValue("actor", actor)
            .addValue("number", "REF-" + UUID.randomUUID()).addValue("amount", payment.amount()).addValue("reason", reason);
        jdbc.update("""
            INSERT INTO refunds (store_id, order_id, payment_id, refund_number, status, amount, reason, processed_by, processed_at)
            VALUES (:store, :id, :payment, :number, 'SUCCESS', :amount, :reason, :actor, CURRENT_TIMESTAMP(6))
            """, params);
        jdbc.update("UPDATE payments SET status = 'REFUNDED' WHERE store_id = :store AND id = :payment", params);
    }

    void cancel(long store, long order, long actor, String reason) {
        jdbc.update("""
            UPDATE orders SET status = 'CANCELLED', cancelled_at = CURRENT_TIMESTAMP(6), cancelled_by = :actor,
                cancellation_reason = :reason, refunded_amount = paid_amount, version = version + 1
            WHERE store_id = :store AND id = :id
            """, keys(store, order).addValue("actor", actor).addValue("reason", reason));
    }

    private static MapSqlParameterSource keys(long store, long id) {
        return new MapSqlParameterSource("store", store).addValue("id", id);
    }

    private static MapSqlParameterSource totals(MapSqlParameterSource params, Amounts amounts) {
        return params.addValue("subtotal", amounts.subtotal()).addValue("discount", amounts.discount())
            .addValue("taxable", amounts.taxable()).addValue("cgst", amounts.cgst())
            .addValue("sgst", amounts.sgst()).addValue("igst", amounts.igst()).addValue("total", amounts.total());
    }

    private static Amounts amounts(ResultSet rs, BigDecimal subtotal, String total) throws SQLException {
        return new Amounts(subtotal, rs.getBigDecimal("discount_amount"), rs.getBigDecimal("taxable_amount"),
            rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"), rs.getBigDecimal("igst_amount"),
            rs.getBigDecimal(total));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
