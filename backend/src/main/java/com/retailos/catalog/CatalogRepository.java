package com.retailos.catalog;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import static com.retailos.catalog.CatalogModels.*;

@Repository
class CatalogRepository {
    static final RowMapper<Category> CATEGORY = (rs, row) -> new Category(rs.getLong("id"),
        rs.getObject("parent_id", Long.class), rs.getString("category_code"), rs.getString("category_name"),
        rs.getString("description"), rs.getInt("display_order"), rs.getBoolean("active"), rs.getLong("version"));
    static final RowMapper<Product> PRODUCT = (rs, row) -> new Product(rs.getLong("id"),
        rs.getLong("category_id"), rs.getString("sku"), rs.getString("barcode"), rs.getString("product_name"),
        rs.getString("description"), rs.getString("brand"), rs.getString("unit_of_measure"),
        rs.getString("hsn_code"), rs.getBigDecimal("purchase_price"), rs.getBigDecimal("selling_price"),
        rs.getBigDecimal("mrp"), rs.getBigDecimal("gst_rate"), rs.getBoolean("track_inventory"),
        rs.getBoolean("active"), rs.getLong("version"));

    private final NamedParameterJdbcTemplate jdbc;

    CatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean lockStore(long store) {
        return !jdbc.queryForList("SELECT id FROM store_settings WHERE id = :store AND active = TRUE FOR UPDATE",
            new MapSqlParameterSource("store", store), Long.class).isEmpty();
    }

    Optional<Category> category(long store, long id) {
        return jdbc.query("SELECT * FROM categories WHERE store_id = :store AND id = :id",
            keys(store, id), CATEGORY).stream().findFirst();
    }

    Optional<Product> product(long store, long id) {
        return jdbc.query("SELECT * FROM products WHERE store_id = :store AND id = :id",
            keys(store, id), PRODUCT).stream().findFirst();
    }

    Page<Category> categories(long store, String search, boolean includeInactive, int page, int size) {
        var params = filters(store, search, includeInactive, page, size);
        String from = """
            FROM categories WHERE store_id = :store AND (:includeInactive OR active = TRUE)
            AND (category_name LIKE :search ESCAPE '!' OR category_code LIKE :search ESCAPE '!')
            """;
        return page(from, "display_order, category_name, id", params, CATEGORY, page, size);
    }

    Page<Product> products(long store, String search, Long category, boolean includeInactive,
                           int page, int size, String order) {
        var params = filters(store, search, includeInactive, page, size);
        String from = """
            FROM products WHERE store_id = :store AND (:includeInactive OR active = TRUE)
            AND (product_name LIKE :search ESCAPE '!' OR sku LIKE :search ESCAPE '!'
                OR barcode LIKE :search ESCAPE '!')
            """;
        if (category != null) {
            from += " AND category_id = :category";
            params.addValue("category", category);
        }
        return page(from, order + ", id", params, PRODUCT, page, size);
    }

    private <T> Page<T> page(String from, String order, MapSqlParameterSource params, RowMapper<T> mapper,
                             int page, int size) {
        long total = jdbc.queryForObject("SELECT COUNT(*) " + from, params, Long.class);
        List<T> items = jdbc.query("SELECT * " + from + " ORDER BY " + order + " LIMIT :size OFFSET :offset",
            params, mapper);
        return new Page<>(items, page, size, total);
    }

    long insert(String sql, MapSqlParameterSource params) {
        var key = new GeneratedKeyHolder();
        jdbc.update(sql, params, key, new String[]{"id"});
        return key.getKey().longValue();
    }

    int update(String sql, MapSqlParameterSource params) {
        return jdbc.update(sql, params);
    }

    boolean categoryInUse(long store, long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM categories WHERE store_id = :store AND parent_id = :id AND active)
                OR EXISTS(SELECT 1 FROM products WHERE store_id = :store AND category_id = :id AND active)
            """, keys(store, id), Boolean.class));
    }

    static MapSqlParameterSource keys(long store, long id) {
        return new MapSqlParameterSource("store", store).addValue("id", id);
    }

    private static MapSqlParameterSource filters(long store, String search, boolean inactive, int page, int size) {
        String literal = search.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return new MapSqlParameterSource("store", store).addValue("search", "%" + literal + "%")
            .addValue("includeInactive", inactive).addValue("size", size).addValue("offset", (long) page * size);
    }
}
