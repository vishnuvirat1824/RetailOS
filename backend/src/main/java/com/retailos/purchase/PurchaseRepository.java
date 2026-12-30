package com.retailos.purchase;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import static com.retailos.purchase.PurchaseModels.*;

@Repository
class PurchaseRepository {
    private static final String ORDER_FROM = """
        FROM purchases p JOIN suppliers s ON s.id = p.supplier_id AND s.store_id = p.store_id
        WHERE p.store_id = :store
        """;
    private static final RowMapper<Supplier> SUPPLIER = (rs, row) -> new Supplier(rs.getLong("id"),
        rs.getString("supplier_code"), rs.getString("supplier_name"), rs.getString("gstin"),
        rs.getString("contact_person"), rs.getString("email"), rs.getString("phone"),
        rs.getString("address_line_1"), rs.getString("address_line_2"), rs.getString("city"),
        rs.getString("state_name"), rs.getString("postal_code"), rs.getInt("payment_terms_days"),
        rs.getBoolean("active"), rs.getLong("version"));
    private static final RowMapper<Order> ORDER = (rs, row) -> {
        Timestamp received = rs.getTimestamp("received_at");
        return new Order(rs.getLong("id"), rs.getLong("supplier_id"), rs.getString("supplier_name"),
            rs.getString("purchase_number"), rs.getString("supplier_invoice_number"),
            Status.valueOf(rs.getString("status")), rs.getObject("order_date", LocalDate.class),
            rs.getObject("expected_delivery_date", LocalDate.class), received == null ? null : received.toInstant(),
            new Totals(rs.getBigDecimal("subtotal"), rs.getBigDecimal("discount_amount"),
                rs.getBigDecimal("taxable_amount"), rs.getBigDecimal("cgst_amount"), rs.getBigDecimal("sgst_amount"),
                rs.getBigDecimal("igst_amount"), rs.getBigDecimal("total_amount")),
            rs.getString("notes"), rs.getLong("created_by"), rs.getLong("version"));
    };

    private final NamedParameterJdbcTemplate jdbc;

    PurchaseRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean lockStore(long store) {
        return !jdbc.queryForList("SELECT id FROM store_settings WHERE id = :store AND active FOR SHARE",
            new MapSqlParameterSource("store", store), Long.class).isEmpty();
    }

    boolean lockActor(long store, long user) {
        return !jdbc.queryForList("""
            SELECT id FROM users WHERE store_id = :store AND id = :id AND status = 'ACTIVE' FOR SHARE
            """, keys(store, user), Long.class).isEmpty();
    }

    Optional<Supplier> supplier(long store, long id, boolean writeLock) {
        String sql = "SELECT * FROM suppliers WHERE store_id = :store AND id = :id";
        return jdbc.query(writeLock ? sql + " FOR UPDATE" : sql, keys(store, id), SUPPLIER).stream().findFirst();
    }

    boolean activeSupplier(long store, long id) {
        return !jdbc.queryForList("""
            SELECT id FROM suppliers WHERE store_id = :store AND id = :id AND active FOR SHARE
            """, keys(store, id), Long.class).isEmpty();
    }

    Page<Supplier> suppliers(long store, String search, boolean inactive, int page, int size) {
        String pattern = "%" + search.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return page("SELECT * ", """
            FROM suppliers WHERE store_id = :store AND (:inactive OR active)
                AND (supplier_name LIKE :search ESCAPE '!' OR supplier_code LIKE :search ESCAPE '!'
                    OR gstin LIKE :search ESCAPE '!')
            """, "supplier_name, id", paging(store, page, size).addValue("search", pattern)
                .addValue("inactive", inactive), SUPPLIER, page, size);
    }

    Page<Order> orders(long store, Long supplier, Status status, int page, int size) {
        var params = paging(store, page, size);
        String from = ORDER_FROM;
        if (supplier != null) {
            from += " AND p.supplier_id = :supplier";
            params.addValue("supplier", supplier);
        }
        if (status != null) {
            from += " AND p.status = :status";
            params.addValue("status", status.name());
        }
        return page("SELECT p.*, s.supplier_name ", from, "p.order_date DESC, p.id DESC", params, ORDER, page, size);
    }

    Optional<Order> order(long store, long id, boolean lock) {
        String sql = "SELECT p.*, s.supplier_name " + ORDER_FROM + " AND p.id = :id";
        return jdbc.query(lock ? sql + " FOR UPDATE OF p" : sql, keys(store, id), ORDER).stream().findFirst();
    }

    List<Item> items(long order) {
        return jdbc.query("SELECT * FROM purchase_items WHERE purchase_id = :id ORDER BY product_id",
            new MapSqlParameterSource("id", order), (rs, row) -> new Item(rs.getLong("product_id"),
                rs.getBigDecimal("quantity_ordered"), rs.getBigDecimal("quantity_received"),
                rs.getBigDecimal("unit_cost"), rs.getBigDecimal("discount_amount"), rs.getBigDecimal("gst_rate"),
                rs.getBigDecimal("tax_amount"), rs.getBigDecimal("line_total")));
    }

    Optional<BigDecimal> productGst(long store, long product) {
        return jdbc.queryForList("""
            SELECT gst_rate FROM products WHERE store_id = :store AND id = :id AND active AND track_inventory FOR SHARE
            """, keys(store, product), BigDecimal.class).stream().findFirst();
    }

    void saveItem(long purchase, Item item) {
        update("""
            INSERT INTO purchase_items (purchase_id, product_id, quantity_ordered, unit_cost, discount_amount,
                gst_rate, tax_amount, line_total)
            VALUES (:id, :product, :quantity, :cost, :discount, :gst, :tax, :total)
            """, new MapSqlParameterSource("id", purchase).addValue("product", item.productId())
            .addValue("quantity", item.quantityOrdered()).addValue("cost", item.unitCost())
            .addValue("discount", item.discount()).addValue("gst", item.gstRate())
            .addValue("tax", item.tax()).addValue("total", item.lineTotal()));
    }

    void receiveItem(long purchase, long product, BigDecimal quantity) {
        update("""
            UPDATE purchase_items SET quantity_received = quantity_received + :quantity
            WHERE purchase_id = :id AND product_id = :product
            """, new MapSqlParameterSource("id", purchase).addValue("product", product).addValue("quantity", quantity));
    }

    void changeStatus(long store, long id, Status status, Instant receivedAt) {
        update("""
            UPDATE purchases SET status = :status, received_at = :received, version = version + 1
            WHERE store_id = :store AND id = :id
            """, keys(store, id).addValue("status", status.name())
            .addValue("received", receivedAt == null ? null : Timestamp.from(receivedAt)));
    }

    long insert(String sql, MapSqlParameterSource params) {
        var key = new GeneratedKeyHolder();
        jdbc.update(sql, params, key, new String[]{"id"});
        return key.getKey().longValue();
    }

    void update(String sql, MapSqlParameterSource params) {
        jdbc.update(sql, params);
    }

    static MapSqlParameterSource keys(long store, long id) {
        return new MapSqlParameterSource("store", store).addValue("id", id);
    }

    private static MapSqlParameterSource paging(long store, int page, int size) {
        return new MapSqlParameterSource("store", store).addValue("size", size).addValue("offset", (long) page * size);
    }

    private <T> Page<T> page(String select, String from, String order, MapSqlParameterSource params,
                             RowMapper<T> mapper, int page, int size) {
        long total = jdbc.queryForObject("SELECT COUNT(*) " + from, params, Long.class);
        return new Page<>(jdbc.query(select + from + " ORDER BY " + order + " LIMIT :size OFFSET :offset",
            params, mapper), page, size, total);
    }
}
