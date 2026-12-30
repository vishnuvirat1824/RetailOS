package com.retailos.purchase;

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
class PurchaseFlowTest {
    private static final String SUPPLIERS = "/api/v1/suppliers";
    private static final String ORDERS = "/api/v1/purchases";
    private static final String INVENTORY = "/api/v1/inventory";
    private static final String SUPPLIER = """
        {"code":"S-100","name":"Test Supplier","gstin":"29ABCDE1234F1Z5","paymentTermsDays":30}
        """;

    @Test
    void managesPurchasesAndReceivesStockAtomically() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            ObjectMapper json = context.getBean(ObjectMapper.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .apply(springSecurity()).build();
            String code = "PO-" + UUID.randomUUID();
            jdbc.update("INSERT INTO store_settings (store_code, store_name, low_stock_threshold) VALUES (?, 'Purchase test', 2)", code);
            long store = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
            try {
                long user = createUser(jdbc, store);
                var manager = actor(store, user, "MANAGER");
                var staff = actor(store, user, "STAFF");
                mvc.perform(get(SUPPLIERS).with(staff)).andExpect(status().isForbidden());
                mvc.perform(get(ORDERS).with(staff)).andExpect(status().isForbidden());
                var supplier = mvc.perform(post(SUPPLIERS).with(manager).contentType("application/json").content(SUPPLIER))
                    .andExpect(status().isCreated()).andReturn().getResponse();
                long supplierId = json.readTree(supplier.getContentAsString()).get("id").asLong();
                mvc.perform(post(SUPPLIERS).with(manager).contentType("application/json").content(SUPPLIER))
                    .andExpect(status().isConflict());
                mvc.perform(put(SUPPLIERS + "/{id}", supplierId).with(manager).contentType("application/json")
                    .content(SUPPLIER.replace("\"paymentTermsDays\":30", "\"paymentTermsDays\":45,\"version\":0")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.paymentTermsDays").value(45));
                mvc.perform(get(SUPPLIERS).with(manager).param("search", "S-100"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
                mvc.perform(get(SUPPLIERS + "/{id}", supplierId).with(actor(Long.MAX_VALUE, user, "MANAGER")))
                    .andExpect(status().isNotFound());

                List<Long> products = createProducts(jdbc, store);
                long first = products.get(0);
                long second = products.get(1);
                String draft = """
                    {"supplierId":%d,"orderDate":"2026-01-01","expectedDeliveryDate":"2026-01-02","taxMode":"INTRA_STATE",
                     "items":[{"productId":%d,"quantity":10,"unitCost":20,"discount":10},
                              {"productId":%d,"quantity":4,"unitCost":5,"gstRate":5}]}
                    """.formatted(supplierId, first, second);
                var created = mvc.perform(post(ORDERS).with(manager).contentType("application/json").content(draft))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.order.status").value("DRAFT"))
                    .andExpect(jsonPath("$.order.totals.subtotal").value(220))
                    .andExpect(jsonPath("$.order.totals.cgst").value(17.6))
                    .andExpect(jsonPath("$.order.totals.sgst").value(17.6))
                    .andExpect(jsonPath("$.order.totals.total").value(245.2)).andReturn().getResponse();
                long id = json.readTree(created.getContentAsString()).get("order").get("id").asLong();
                String order = ORDERS + "/" + id;
                String receipts = order + "/receipts";
                mvc.perform(get(order).with(actor(Long.MAX_VALUE, user, "MANAGER"))).andExpect(status().isNotFound());
                mvc.perform(post(receipts).with(manager).contentType("application/json").content(receipt(0, first, 2)))
                    .andExpect(status().isConflict());

                mvc.perform(put(order).with(manager).contentType("application/json")
                    .content(draft.replace("\"taxMode\":\"INTRA_STATE\"", "\"taxMode\":\"INTER_STATE\",\"version\":0")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.order.totals.igst").value(35.2));
                mvc.perform(post(order + "/place").with(manager).contentType("application/json").content("{\"version\":1}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.order.status").value("ORDERED"));
                mvc.perform(get(INVENTORY + "/" + first).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(0));
                mvc.perform(post(receipts).with(manager).contentType("application/json").content(receipt(2, first, 11)))
                    .andExpect(status().isConflict());

                // Force the second line to fail after the first line has changed stock and queued a low-stock alert.
                jdbc.update("UPDATE products SET track_inventory = FALSE WHERE store_id = ? AND id = ?", store, second);
                mvc.perform(post(receipts).with(manager).contentType("application/json").content("""
                    {"version":2,"items":[{"productId":%d,"quantity":1},{"productId":%d,"quantity":1}]}
                    """.formatted(first, second))).andExpect(status().isConflict());
                assertEquals(0, count(jdbc, "inventory", store));
                assertEquals(0, count(jdbc, "stock_movements", store));
                assertEquals(0, count(jdbc, "notifications", store));
                mvc.perform(get(order).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].quantityReceived").value(0))
                    .andExpect(jsonPath("$.order.version").value(2));
                jdbc.update("UPDATE products SET track_inventory = TRUE WHERE store_id = ? AND id = ?", store, second);

                assertConcurrentReceipt(mvc, receipts, manager, receipt(2, first, 2));
                mvc.perform(get(order).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.order.status").value("PARTIALLY_RECEIVED"))
                    .andExpect(jsonPath("$.items[0].quantityReceived").value(2));
                mvc.perform(post(order + "/cancel").with(manager).contentType("application/json").content("{\"version\":3}"))
                    .andExpect(status().isConflict());
                mvc.perform(post(receipts).with(manager).contentType("application/json").content("""
                    {"version":3,"items":[{"productId":%d,"quantity":4},{"productId":%d,"quantity":8}]}
                    """.formatted(second, first))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.order.status").value("RECEIVED"))
                    .andExpect(jsonPath("$.order.receivedAt").isNotEmpty());
                mvc.perform(get(INVENTORY + "/" + first).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(10));
                mvc.perform(get(INVENTORY + "/" + second).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(4));
                mvc.perform(get(INVENTORY + "/" + first + "/movements").with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(2))
                    .andExpect(jsonPath("$.items[0].type").value("PURCHASE_RECEIPT"))
                    .andExpect(jsonPath("$.items[0].referenceId").value(id));
                assertEquals(3, count(jdbc, "stock_movements", store));
                assertEquals(1, count(jdbc, "notifications", store));
                mvc.perform(get(ORDERS).with(manager).param("status", "RECEIVED").param("supplierId", "" + supplierId))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
                mvc.perform(delete(SUPPLIERS + "/{id}", supplierId).with(manager)).andExpect(status().isNoContent());
                mvc.perform(get(SUPPLIERS).with(manager)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
                mvc.perform(post(ORDERS).with(manager).contentType("application/json").content(draft))
                    .andExpect(status().isBadRequest());
                mvc.perform(get(order).with(manager)).andExpect(status().isOk());
            } finally {
                for (String table : List.of("notifications", "stock_movements", "inventory", "purchases",
                    "suppliers", "products", "categories", "users")) {
                    jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
                }
                jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
            }
        }
    }

    private static void assertConcurrentReceipt(MockMvc mvc, String path, RequestPostProcessor actor, String body)
        throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<Integer> receive = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post(path).with(actor).contentType("application/json").content(body))
                    .andReturn().getResponse().getStatus();
            };
            var first = workers.submit(receive);
            var second = workers.submit(receive);
            assertEquals(List.of(200, 409), List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
                .stream().sorted().toList());
        }
    }

    private static String receipt(long version, long product, long quantity) {
        return """
            {"version":%d,"items":[{"productId":%d,"quantity":%d}]}
            """.formatted(version, product, quantity);
    }

    private static List<Long> createProducts(JdbcTemplate jdbc, long store) {
        jdbc.update("INSERT INTO categories (store_id, category_code, category_name) VALUES (?, 'TEST', 'Test')", store);
        for (String sku : List.of("TEST-A", "TEST-B")) {
            jdbc.update("""
                INSERT INTO products (store_id, category_id, sku, product_name, selling_price, mrp, gst_rate)
                SELECT store_id, id, ?, 'Test product', 10, 10, 18 FROM categories WHERE store_id = ?
                """, sku, store);
        }
        return jdbc.queryForList("SELECT id FROM products WHERE store_id = ? ORDER BY id", Long.class, store);
    }

    private static long createUser(JdbcTemplate jdbc, long store) {
        jdbc.update("""
            INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, 'TEST', 'test', 'test@example.invalid', 'fixture-not-a-password-hash', 'Test')
            """, store);
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ?", Long.class, store);
    }

    private static int count(JdbcTemplate jdbc, String table, long store) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE store_id = ?", Integer.class, store);
    }

    private static RequestPostProcessor actor(long store, long user, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(user)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
