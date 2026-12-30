package com.retailos.sale;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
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
class SaleFlowTest {
    private static final String POS = "/api/v1/pos/checkout";
    private static final String ORDERS = "/api/v1/orders";

    @Test
    void verifiesFinancialAndStockEffectsOfCheckoutAndCancellation() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var json = context.getBean(ObjectMapper.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .apply(springSecurity()).build();
            String code = "POS-" + UUID.randomUUID();
            jdbc.update("INSERT INTO store_settings (store_code, store_name, low_stock_threshold) VALUES (?, 'POS test', 2)", code);
            long store = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
            try {
                long user = createUser(jdbc, store, "cashier");
                long supervisor = createUser(jdbc, store, "manager");
                var staff = actor(store, user, "STAFF");
                var manager = actor(store, supervisor, "MANAGER");
                var otherStaff = actor(store, supervisor, "STAFF");
                var foreign = actor(Long.MAX_VALUE, supervisor, "MANAGER");
                long customer = createCustomer(jdbc, store);
                long product = createProduct(jdbc, store, "TRACKED", true, 10);
                long scarce = createProduct(jdbc, store, "SCARCE", true, 1);
                long service = createProduct(jdbc, store, "UNTRACKED", false, 0);
                jdbc.update("UPDATE inventory SET reserved_quantity = 2 WHERE product_id = ?", product);
                String checkout = """
                    {"customerId":%d,"taxMode":"INTRA_STATE",
                     "items":[{"productId":%d,"quantity":3,"discount":30},{"productId":%d,"quantity":1}]}
                    """.formatted(customer, product, service);
                mvc.perform(post(POS).with(staff).contentType("application/json").content(checkout))
                    .andExpect(status().isBadRequest());
                submit(mvc, staff, "decline", checkout.replace("\"items\":", "\"mockPayment\":\"DECLINE\",\"items\":"))
                    .andExpect(status().isPaymentRequired());
                submit(mvc, staff, "bad-discount", checkout.replace("\"discount\":30", "\"discount\":1000"))
                    .andExpect(status().isBadRequest());
                submit(mvc, staff, "rollback", """
                    {"taxMode":"INTRA_STATE","items":[{"productId":%d,"quantity":1},{"productId":%d,"quantity":2}]}
                    """.formatted(product, scarce)).andExpect(status().isConflict());
                assertEquals(0, count(jdbc, "orders", store));
                assertEquals(0, count(jdbc, "payments", store));
                assertEquals(0, count(jdbc, "stock_movements", store));
                assertStock(mvc, staff, product, 10);

                var response = submit(mvc, staff, "sale-1", checkout).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.order.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.order.amounts.subtotal").value(400))
                    .andExpect(jsonPath("$.order.amounts.discount").value(30))
                    .andExpect(jsonPath("$.order.amounts.cgst").value(33.3))
                    .andExpect(jsonPath("$.order.amounts.sgst").value(33.3))
                    .andExpect(jsonPath("$.order.paid").value(436.6))
                    .andReturn().getResponse();
                long order = json.readTree(response.getContentAsString()).get("order").get("id").asLong();
                String orderPath = ORDERS + "/" + order;
                submit(mvc, staff, "sale-1", checkout).andExpect(status().isOk())
                    .andExpect(jsonPath("$.order.id").value(order));
                submit(mvc, staff, "sale-1", checkout.replace("\"quantity\":3", "\"quantity\":2"))
                    .andExpect(status().isConflict());
                assertStock(mvc, staff, product, 7);
                assertEquals(1, count(jdbc, "payments", store));
                assertEquals(1, count(jdbc, "stock_movements", store));
                mvc.perform(get(orderPath).with(otherStaff)).andExpect(status().isNotFound());
                mvc.perform(get(orderPath).with(foreign)).andExpect(status().isNotFound());
                mvc.perform(get(ORDERS).with(otherStaff)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));
                mvc.perform(get("/api/v1/customers/" + customer + "/purchase-history").with(manager))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.netPaid").value(436.6));

                // A changed catalogue policy cannot erase the stock effects of an existing sale.
                jdbc.update("UPDATE products SET active = FALSE WHERE id = ?", product);
                String cancel = "{\"reason\":\"Checkout mistake\"}";
                mvc.perform(post(orderPath + "/cancel").with(staff).contentType("application/json").content(cancel))
                    .andExpect(status().isForbidden());
                for (int attempt = 0; attempt < 2; attempt++) {
                    mvc.perform(post(orderPath + "/cancel").with(manager).contentType("application/json").content(cancel))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.order.status").value("CANCELLED"))
                        .andExpect(jsonPath("$.order.refunded").value(436.6));
                }
                assertEquals(1, count(jdbc, "refunds", store));
                assertEquals(2, count(jdbc, "stock_movements", store));
                assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM stock_movements WHERE store_id = ? AND reference_id = ?
                    AND reference_type = 'ORDER' AND movement_type = 'SALE_CANCELLATION'
                    """, Integer.class, store, order));
                jdbc.update("UPDATE products SET active = TRUE WHERE id = ?", product);
                assertStock(mvc, staff, product, 10);

                jdbc.update("UPDATE store_settings SET tax_inclusive = TRUE WHERE id = ?", store);
                String finalUnit = """
                    {"taxMode":"INTER_STATE","items":[{"productId":%d,"quantity":1}]}
                    """.formatted(scarce);
                assertConcurrentCheckout(mvc, staff, finalUnit);
                assertStock(mvc, staff, scarce, 0);
                assertEquals(2, count(jdbc, "orders", store));
                assertEquals(2, count(jdbc, "payments", store));
                mvc.perform(get(ORDERS).with(staff)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].amounts.igst").value(15.2542))
                    .andExpect(jsonPath("$.items[0].amounts.total").value(100));
            } finally {
                for (String table : List.of("notifications", "stock_movements", "inventory", "refunds", "payments", "invoices",
                    "orders", "customers", "products", "categories", "users")) {
                    jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
                }
                jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
            }
        }
    }

    private static org.springframework.test.web.servlet.ResultActions submit(MockMvc mvc, RequestPostProcessor actor,
        String key, String body) throws Exception {
        return mvc.perform(post(POS).with(actor).header("Idempotency-Key", key)
            .contentType("application/json").content(body));
    }

    private static void assertConcurrentCheckout(MockMvc mvc, RequestPostProcessor actor, String body) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<Integer> checkout = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return submit(mvc, actor, UUID.randomUUID().toString(), body).andReturn().getResponse().getStatus();
            };
            var first = workers.submit(checkout);
            var second = workers.submit(checkout);
            assertEquals(List.of(201, 409), List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
                .stream().sorted().toList());
        }
    }

    private static void assertStock(MockMvc mvc, RequestPostProcessor staff, long product, int expected) throws Exception {
        mvc.perform(get("/api/v1/inventory/" + product).with(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.quantityOnHand").value(expected));
    }

    private static long createProduct(JdbcTemplate jdbc, long store, String sku, boolean tracked, int stock) {
        jdbc.update("""
            INSERT INTO categories (store_id, category_code, category_name)
            VALUES (?, 'POS-TEST', 'Test category') ON DUPLICATE KEY UPDATE category_name = 'Test category'
            """, store);
        jdbc.update("""
            INSERT INTO products (store_id, category_id, sku, product_name, selling_price, mrp, gst_rate, track_inventory)
            SELECT store_id, id, ?, ?, 100, 100, 18, ? FROM categories WHERE store_id = ?
            """, sku, sku, tracked, store);
        long id = jdbc.queryForObject("SELECT id FROM products WHERE store_id = ? AND sku = ?", Long.class, store, sku);
        if (tracked) {
            jdbc.update("INSERT INTO inventory (store_id, product_id, quantity_on_hand, reorder_level) VALUES (?, ?, ?, 2)",
                store, id, stock);
        }
        return id;
    }

    private static long createUser(JdbcTemplate jdbc, long store, String username) {
        jdbc.update("""
            INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, ?, ?, ?, 'fixture-not-a-password-hash', 'Test')
            """, store, username, username, username + "@example.invalid");
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ? AND username = ?", Long.class, store, username);
    }

    private static long createCustomer(JdbcTemplate jdbc, long store) {
        jdbc.update("INSERT INTO customers (store_id, customer_code, customer_name) VALUES (?, 'TEST', 'POS customer')", store);
        return jdbc.queryForObject("SELECT id FROM customers WHERE store_id = ?", Long.class, store);
    }

    private static int count(JdbcTemplate jdbc, String table, long store) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE store_id = ?", Integer.class, store);
    }

    private static RequestPostProcessor actor(long store, long user, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(user)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
