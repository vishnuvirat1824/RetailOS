package com.retailos.inventory;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.retailos.inventory.InventoryModels.*;

@Repository
class InventoryRepository {
    private static final String STOCK_COLUMNS = """
        SELECT p.id AS product_id, p.sku, p.product_name, COALESCE(i.quantity_on_hand, 0.000) AS on_hand,
            COALESCE(i.reserved_quantity, 0.000) AS reserved, COALESCE(i.available_quantity, 0.000) AS available,
            COALESCE(i.reorder_level, s.low_stock_threshold) AS threshold, COALESCE(i.version, 0) AS stock_version
        """;
    private static final String STOCK_FROM = """
        FROM products p JOIN store_settings s ON s.id = p.store_id
        LEFT JOIN inventory i ON i.product_id = p.id AND i.store_id = p.store_id
        WHERE p.store_id = :store AND p.active AND p.track_inventory AND s.active
        """;
    private static final RowMapper<Stock> STOCK = (rs, row) -> {
        BigDecimal available = rs.getBigDecimal("available");
        BigDecimal threshold = rs.getBigDecimal("threshold");
        return new Stock(rs.getLong("product_id"), rs.getString("sku"), rs.getString("product_name"),
            rs.getBigDecimal("on_hand"), rs.getBigDecimal("reserved"), available, threshold,
            available.compareTo(threshold) <= 0, rs.getLong("stock_version"));
    };

    record Balance(long id, BigDecimal onHand, BigDecimal reserved, BigDecimal reorderLevel, long version) {
        boolean low() {
            return onHand.subtract(reserved).compareTo(reorderLevel) <= 0;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    InventoryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Stock> stock(long store, long product) {
        return jdbc.query(STOCK_COLUMNS + STOCK_FROM + " AND p.id = :product", keys(store, product), STOCK)
            .stream().findFirst();
    }

    Page<Stock> stocks(long store, boolean lowOnly, int page, int size) {
        var params = paging(store, page, size);
        String from = STOCK_FROM;
        if (lowOnly) {
            from += " AND COALESCE(i.available_quantity, 0) <= COALESCE(i.reorder_level, s.low_stock_threshold)";
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) " + from, params, Long.class);
        var items = jdbc.query(STOCK_COLUMNS + from + " ORDER BY p.product_name, p.id LIMIT :size OFFSET :offset", params, STOCK);
        return new Page<>(items, page, size, total);
    }

    boolean ownsProduct(long store, long product) {
        return !jdbc.queryForList("""
            SELECT id FROM products WHERE store_id = :store AND id = :product
            """, keys(store, product), Long.class).isEmpty();
    }

    Page<Movement> movements(long store, long product, int page, int size) {
        var params = paging(store, page, size).addValue("product", product);
        String from = " FROM stock_movements WHERE store_id = :store AND product_id = :product";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + from, params, Long.class);
        var items = jdbc.query("SELECT *" + from + " ORDER BY occurred_at DESC, id DESC LIMIT :size OFFSET :offset",
            params, (rs, row) -> new Movement(rs.getLong("id"), rs.getLong("product_id"),
                rs.getString("movement_type"), rs.getBigDecimal("quantity_change"), rs.getBigDecimal("quantity_before"),
                rs.getBigDecimal("quantity_after"), rs.getString("reason"), rs.getObject("performed_by", Long.class),
                rs.getTimestamp("occurred_at").toInstant(), rs.getString("reference_type"),
                rs.getObject("reference_id", Long.class)));
        return new Page<>(items, page, size, total);
    }

    Optional<Integer> lockStore(long store) {
        return jdbc.queryForList("SELECT low_stock_threshold FROM store_settings WHERE id = :store AND active FOR SHARE",
            new MapSqlParameterSource("store", store), Integer.class).stream().findFirst();
    }

    Optional<Boolean> lockProduct(long store, long product) {
        return jdbc.queryForList("""
            SELECT active AND track_inventory FROM products WHERE store_id = :store AND id = :product FOR UPDATE
            """, keys(store, product), Boolean.class).stream().findFirst();
    }

    Optional<Balance> lockBalance(long store, long product) {
        return jdbc.query("""
            SELECT id, quantity_on_hand, reserved_quantity, reorder_level, version FROM inventory
            WHERE store_id = :store AND product_id = :product FOR UPDATE
            """, keys(store, product), (rs, row) -> new Balance(rs.getLong(1), rs.getBigDecimal(2),
                rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getLong(5))).stream().findFirst();
    }

    void initialize(long store, long product, BigDecimal threshold) {
        jdbc.update("""
            INSERT INTO inventory (store_id, product_id, reorder_level) VALUES (:store, :product, :threshold)
            """, keys(store, product).addValue("threshold", threshold));
    }

    void updateQuantity(long store, long product, BigDecimal quantity, Instant now) {
        jdbc.update("""
            UPDATE inventory SET quantity_on_hand = :quantity, version = version + 1, last_stock_update_at = :now
            WHERE store_id = :store AND product_id = :product
            """, keys(store, product).addValue("quantity", quantity).addValue("now", Timestamp.from(now)));
    }

    void updateThreshold(long store, long product, BigDecimal threshold) {
        jdbc.update("""
            UPDATE inventory SET reorder_level = :threshold, version = version + 1
            WHERE store_id = :store AND product_id = :product
            """, keys(store, product).addValue("threshold", threshold));
    }

    boolean activeActor(long store, long user) {
        return !jdbc.queryForList("""
            SELECT id FROM users WHERE store_id = :store AND id = :user AND status = 'ACTIVE' FOR SHARE
            """, new MapSqlParameterSource("store", store).addValue("user", user), Long.class).isEmpty();
    }

    void insertMovement(long store, long product, long user, Balance before, BigDecimal after, String reason,
                        Instant now, String movementType, String referenceType, Long referenceId) {
        BigDecimal delta = after.subtract(before.onHand());
        jdbc.update("""
            INSERT INTO stock_movements (store_id, inventory_id, product_id, movement_type,
                quantity_change, quantity_before, quantity_after, reason, performed_by, occurred_at,
                reference_type, reference_id)
            VALUES (:store, :inventory, :product, :type, :delta, :before, :after, :reason, :user, :now,
                :referenceType, :referenceId)
            """, keys(store, product).addValue("inventory", before.id()).addValue("user", user)
            .addValue("type", movementType)
            .addValue("referenceType", referenceType)
            .addValue("referenceId", referenceId)
            .addValue("delta", delta).addValue("before", before.onHand()).addValue("after", after)
            .addValue("reason", reason).addValue("now", Timestamp.from(now)));
    }

    private static MapSqlParameterSource keys(long store, long product) {
        return new MapSqlParameterSource("store", store).addValue("product", product);
    }

    private static MapSqlParameterSource paging(long store, int page, int size) {
        return new MapSqlParameterSource("store", store).addValue("size", size).addValue("offset", (long) page * size);
    }
}
