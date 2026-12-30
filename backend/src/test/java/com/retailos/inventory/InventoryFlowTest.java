package com.retailos.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.retailos.RetailOsApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class InventoryFlowTest {
    private static final String BASE = "/api/v1/inventory";

    @Test
    void protectsStockAndRecordsThresholdCrossingsOnMysql() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .apply(springSecurity()).build();
            String storeCode = "STOCK-" + UUID.randomUUID();
            jdbc.update("INSERT INTO store_settings (store_code, store_name, low_stock_threshold) VALUES (?, 'Inventory test', 2)",
                storeCode);
            long store = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, storeCode);
            try {
                long product = createProduct(jdbc, store);
                var manager = actor(store, createUser(jdbc, store), "MANAGER");
                var staff = actor(store, 1, "STAFF");
                String stock = BASE + "/" + product;
                String movements = stock + "/movements";

                mvc.perform(get(stock).with(staff)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(0))
                    .andExpect(jsonPath("$.lowStock").value(true));
                mvc.perform(get(BASE + "/low-stock").with(staff)).andExpect(status().isForbidden());
                mvc.perform(get(BASE + "/low-stock").with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1));
                mvc.perform(get(stock).with(actor(Long.MAX_VALUE, 1, "STAFF"))).andExpect(status().isNotFound());
                mvc.perform(post(movements).with(staff).contentType("application/json")
                    .content(change("ADD", 10))).andExpect(status().isForbidden());
                mvc.perform(post(movements).with(manager).contentType("application/json")
                    .content(change("REDUCE", 1))).andExpect(status().isConflict());
                assertEquals(0, count(jdbc, "SELECT COUNT(*) FROM inventory WHERE store_id = ?", store));
                mvc.perform(post(movements).with(manager).contentType("application/json")
                    .content(change("ADD", 10))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(10))
                    .andExpect(jsonPath("$.lowStock").value(false));

                assertConcurrentReductions(mvc, movements, manager);
                mvc.perform(get(stock).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(3))
                    .andExpect(jsonPath("$.version").value(2));
                mvc.perform(get(movements).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(2))
                    .andExpect(jsonPath("$.items[0].quantityBefore").value(10))
                    .andExpect(jsonPath("$.items[0].quantityAfter").value(3))
                    .andExpect(jsonPath("$.items[0].quantityChange").value(-7));

                mvc.perform(put(stock + "/reorder-level").with(manager).contentType("application/json")
                    .content("{\"reorderLevel\":3}")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lowStock").value(true));
                adjust(mvc, movements, manager, 2, 2, 409);
                adjust(mvc, movements, manager, 2, 3, 200);
                assertEquals(1, count(jdbc, "SELECT COUNT(*) FROM notifications WHERE store_id = ? AND notification_type = 'LOW_STOCK'", store));
                adjust(mvc, movements, manager, 8, 4, 200);
                mvc.perform(post(movements).with(manager).contentType("application/json")
                    .content(change("REDUCE", 5))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lowStock").value(true));
                assertEquals(2, count(jdbc, "SELECT COUNT(*) FROM notifications WHERE store_id = ? AND notification_type = 'LOW_STOCK'", store));

                jdbc.update("UPDATE inventory SET reserved_quantity = 2 WHERE store_id = ? AND product_id = ?", store, product);
                mvc.perform(post(movements).with(manager).contentType("application/json")
                    .content(change("REDUCE", 2))).andExpect(status().isConflict());
                assertEquals(new BigDecimal("3.000"), jdbc.queryForObject(
                    "SELECT quantity_on_hand FROM inventory WHERE store_id = ? AND product_id = ?", BigDecimal.class, store, product));
                assertEquals(5, count(jdbc, "SELECT COUNT(*) FROM stock_movements WHERE store_id = ?", store));
            } finally {
                removeFixtures(jdbc, store);
            }
        }
    }

    private static void assertConcurrentReductions(MockMvc mvc, String path, RequestPostProcessor manager) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> reduce = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post(path).with(manager).contentType("application/json")
                    .content(change("REDUCE", 7))).andReturn().getResponse().getStatus();
            };
            var first = executor.submit(reduce);
            var second = executor.submit(reduce);
            int firstStatus = first.get(15, TimeUnit.SECONDS);
            int secondStatus = second.get(15, TimeUnit.SECONDS);
            assertEquals(List.of(200, 409), List.of(firstStatus, secondStatus).stream().sorted().toList());
        }
    }

    private static void adjust(MockMvc mvc, String path, RequestPostProcessor actor, int quantity, int version,
                               int expectedStatus) throws Exception {
        mvc.perform(post(path).with(actor).contentType("application/json").content("""
            {"operation":"ADJUST","quantity":%d,"reason":"Physical count","version":%d}
            """.formatted(quantity, version))).andExpect(status().is(expectedStatus));
    }

    private static String change(String operation, int quantity) {
        return """
            {"operation":"%s","quantity":%d,"reason":"Inventory test"}
            """.formatted(operation, quantity);
    }

    private static int count(JdbcTemplate jdbc, String sql, long store) {
        return jdbc.queryForObject(sql, Integer.class, store);
    }

    private static long createProduct(JdbcTemplate jdbc, long store) {
        jdbc.update("INSERT INTO categories (store_id, category_code, category_name) VALUES (?, 'TEST', 'Test')", store);
        jdbc.update("""
            INSERT INTO products (store_id, category_id, sku, product_name, selling_price, mrp)
            SELECT store_id, id, 'TEST', 'Test product', 10, 10 FROM categories WHERE store_id = ?
            """, store);
        return jdbc.queryForObject("SELECT id FROM products WHERE store_id = ?", Long.class, store);
    }

    private static long createUser(JdbcTemplate jdbc, long store) {
        jdbc.update("""
            INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, 'TEST', 'test', 'test@example.invalid', 'fixture-not-a-password-hash', 'Test')
            """, store);
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ?", Long.class, store);
    }

    private static RequestPostProcessor actor(long store, long id, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(id)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static void removeFixtures(JdbcTemplate jdbc, long store) {
        for (String table : List.of("notifications", "stock_movements", "inventory", "products", "categories", "users")) {
            jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
        }
        jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
    }
}
