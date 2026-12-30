package com.retailos.customer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import static com.retailos.customer.CustomerModels.*;

@Repository
class CustomerRepository {
    private static final String PURCHASE_FILTER = """
        FROM orders WHERE store_id = :store AND customer_id = :id
        AND status IN ('PAID', 'COMPLETED', 'PARTIALLY_REFUNDED', 'REFUNDED') AND paid_amount > 0
        """;
    private static final RowMapper<Purchase> PURCHASE = (rs, row) -> new Purchase(rs.getLong("id"),
        rs.getString("order_number"), rs.getString("order_type"), rs.getString("status"),
        rs.getTimestamp("order_date").toInstant(), rs.getBigDecimal("total_amount"), rs.getBigDecimal("paid_amount"),
        rs.getBigDecimal("refunded_amount"), rs.getBigDecimal("paid_amount").subtract(rs.getBigDecimal("refunded_amount")));

    private final NamedParameterJdbcTemplate jdbc;

    CustomerRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean activeActor(long store, long actor) {
        return !jdbc.queryForList("""
            SELECT u.id FROM users u JOIN store_settings s ON s.id = u.store_id
            WHERE u.store_id = :store AND u.id = :id AND u.status = 'ACTIVE' AND s.active FOR SHARE
            """, keys(store, actor), Long.class).isEmpty();
    }

    long insert(long store, String code, Registration input) {
        var key = new GeneratedKeyHolder();
        jdbc.update("""
            INSERT INTO customers (store_id, customer_code, customer_name, phone, email, gstin, address_line_1,
                address_line_2, city, state_name, postal_code)
            VALUES (:store, :code, :name, :phone, :email, :gstin, :address1, :address2, :city, :state, :postal)
            """, new MapSqlParameterSource("store", store).addValue("code", code).addValue("name", input.name())
            .addValue("phone", input.phone()).addValue("email", input.email()).addValue("gstin", input.gstin())
            .addValue("address1", input.addressLine1()).addValue("address2", input.addressLine2())
            .addValue("city", input.city()).addValue("state", input.state()).addValue("postal", input.postalCode()),
            key, new String[]{"id"});
        return key.getKey().longValue();
    }

    Optional<Details> details(long store, long id, boolean includeInactive) {
        return jdbc.query("""
            SELECT * FROM customers WHERE store_id = :store AND id = :id AND (:inactive OR active)
            """, keys(store, id).addValue("inactive", includeInactive), (rs, row) -> new Details(rs.getLong("id"),
                rs.getString("customer_code"), rs.getString("customer_name"), rs.getString("phone"), rs.getString("email"),
                rs.getString("gstin"), rs.getString("address_line_1"), rs.getString("address_line_2"),
                rs.getString("city"), rs.getString("state_name"), rs.getString("postal_code"),
                rs.getLong("loyalty_points"), rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant()))
            .stream().findFirst();
    }

    Page<Summary> search(long store, String search, String phoneSearch, int page, int size) {
        var params = paging(new MapSqlParameterSource("store", store), page, size)
            .addValue("search", pattern(search)).addValue("searchPhone", pattern(phoneSearch));
        String from = """
            FROM customers WHERE store_id = :store AND active AND
            (customer_name LIKE :search ESCAPE '!' OR customer_code LIKE :search ESCAPE '!'
                OR email LIKE :search ESCAPE '!' OR phone LIKE :searchPhone ESCAPE '!')
            """;
        long total = jdbc.queryForObject("SELECT COUNT(*) " + from, params, Long.class);
        var items = jdbc.query("SELECT id, customer_code, customer_name, phone, email " + from
            + " ORDER BY customer_name, id LIMIT :size OFFSET :offset", params,
            (rs, row) -> new Summary(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
        return new Page<>(items, page, size, total);
    }

    History history(long store, long id, Instant from, Instant to, int page, int size) {
        var params = paging(keys(store, id), page, size);
        String filter = PURCHASE_FILTER;
        if (from != null) {
            filter += " AND order_date >= :fromDate";
            params.addValue("fromDate", Timestamp.from(from));
        }
        if (to != null) {
            filter += " AND order_date < :toDate";
            params.addValue("toDate", Timestamp.from(to));
        }
        var stats = jdbc.queryForObject("""
            SELECT COUNT(*), COALESCE(SUM(paid_amount), 0), COALESCE(SUM(refunded_amount), 0)
            """ + filter, params, (rs, row) -> new Totals(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3)));
        var items = jdbc.query("SELECT * " + filter + " ORDER BY order_date DESC, id DESC LIMIT :size OFFSET :offset",
            params, PURCHASE);
        return new History(items, page, size, stats.count(), stats.paid(), stats.refunded(),
            stats.paid().subtract(stats.refunded()));
    }

    Optional<PurchaseDetails> purchase(long store, long customer, long order) {
        var params = keys(store, customer).addValue("order", order);
        return jdbc.query("SELECT * " + PURCHASE_FILTER + " AND id = :order", params, PURCHASE).stream()
            .findFirst().map(purchase -> new PurchaseDetails(purchase, jdbc.query("""
                SELECT product_id, sku_snapshot, product_name_snapshot, quantity, unit_price, discount_amount,
                    gst_rate, line_total FROM order_items WHERE order_id = :order ORDER BY id
                """, params, (rs, row) -> new PurchaseItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
                    rs.getBigDecimal(8)))));
    }

    private static String pattern(String text) {
        return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static MapSqlParameterSource keys(long store, long id) {
        return new MapSqlParameterSource("store", store).addValue("id", id);
    }

    private static MapSqlParameterSource paging(MapSqlParameterSource params, int page, int size) {
        return params.addValue("size", size).addValue("offset", (long) page * size);
    }

    private record Totals(long count, java.math.BigDecimal paid, java.math.BigDecimal refunded) {}
}
