package com.retailos.customer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailos.RetailOsApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class CustomerFlowTest {
    private static final String BASE = "/api/v1/customers";

    @Test
    void registersAndSearchesCustomersAndReadsStoreScopedSalesHistory() {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                status.setRollbackOnly();
                try {
                    var jdbc = context.getBean(JdbcTemplate.class);
                    var json = context.getBean(ObjectMapper.class);
                    var mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                        .apply(springSecurity()).build();
                    long store = createStore(jdbc);
                    long otherStore = createStore(jdbc);
                    long user = createUser(jdbc, store);
                    long otherUser = createUser(jdbc, otherStore);
                    var staff = actor(store, user, "STAFF");
                    var manager = actor(store, user, "MANAGER");
                    var foreign = actor(otherStore, otherUser, "MANAGER");
                    String input = """
                        {"name":"  Customer One  ","phone":"+91 (98765) 43210","email":"Buyer@Example.invalid",
                         "addressLine1":"Market Street","city":"Hyderabad"}
                        """;

                    mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
                    var created = mvc.perform(post(BASE).with(staff).contentType("application/json").content(input))
                        .andExpect(status().isCreated()).andExpect(jsonPath("$.code").value(startsWith("CUS-")))
                        .andExpect(jsonPath("$.name").value("Customer One"))
                        .andExpect(jsonPath("$.phone").value("+919876543210"))
                        .andExpect(jsonPath("$.email").value("buyer@example.invalid")).andReturn().getResponse();
                    long id = json.readTree(created.getContentAsString()).get("id").asLong();
                    mvc.perform(post(BASE).with(staff).contentType("application/json").content("""
                        {"name":"Duplicate phone","phone":"+919876543210"}
                        """)).andExpect(status().isConflict());
                    mvc.perform(post(BASE).with(staff).contentType("application/json").content("""
                        {"name":"Duplicate email","email":"BUYER@example.invalid"}
                        """)).andExpect(status().isConflict());
                    mvc.perform(post(BASE).with(staff).contentType("application/json").content("""
                        {"name":"Invalid phone","phone":"123"}
                        """)).andExpect(status().isBadRequest());
                    mvc.perform(post(BASE).with(foreign).contentType("application/json").content(input))
                        .andExpect(status().isCreated());
                    var another = mvc.perform(post(BASE).with(staff).contentType("application/json")
                        .content("{\"name\":\"Customer Two\"}")).andExpect(status().isCreated()).andReturn().getResponse();
                    long anotherId = json.readTree(another.getContentAsString()).get("id").asLong();

                    mvc.perform(get(BASE).with(staff).param("search", "98765-43210")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(id))
                        .andExpect(jsonPath("$.items[0].addressLine1").doesNotExist());
                    mvc.perform(get(BASE).with(staff).param("search", "Customer").param("size", "1").param("page", "1"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                        .andExpect(jsonPath("$.items[0].id").value(anotherId));
                    mvc.perform(get(BASE + "/{id}", id).with(staff)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.addressLine1").value("Market Street"));
                    mvc.perform(get(BASE + "/{id}", id).with(foreign)).andExpect(status().isNotFound());

                    String history = BASE + "/" + id + "/purchase-history";
                    mvc.perform(get(history).with(staff)).andExpect(status().isForbidden());
                    mvc.perform(get(history).with(foreign)).andExpect(status().isNotFound());
                    mvc.perform(get(history).with(manager)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.netPaid").value(0));

                    long paid = sale(jdbc, store, id, user, "S-001", "COMPLETED", "2026-01-01T00:00:00Z", 100, 0);
                    sale(jdbc, store, id, user, "S-002", "PARTIALLY_REFUNDED", "2026-01-02T00:00:00Z", 150, 30);
                    sale(jdbc, store, id, user, "S-003", "REFUNDED", "2026-01-03T00:00:00Z", 50, 50);
                    long pending = sale(jdbc, store, id, user, "S-004", "PENDING_PAYMENT", "2026-01-04T00:00:00Z", 0, 0);
                    sale(jdbc, store, id, user, "S-005", "CANCELLED", "2026-01-05T00:00:00Z", 0, 0);
                    long otherCustomerOrder = sale(jdbc, store, anotherId, user, "S-006", "PAID", "2026-01-06T00:00:00Z", 500, 0);
                    // The existing schema permits this mismatched FK; history must still filter on store.
                    sale(jdbc, otherStore, id, otherUser, "S-007", "PAID", "2026-01-06T00:00:00Z", 700, 0);
                    createSnapshot(jdbc, store, paid);

                    mvc.perform(get(history).with(manager).param("size", "1"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                        .andExpect(jsonPath("$.items[0].orderNumber").value("S-003"))
                        .andExpect(jsonPath("$.items[0].netPaid").value(0))
                        .andExpect(jsonPath("$.totalPaid").value(300))
                        .andExpect(jsonPath("$.totalRefunded").value(80))
                        .andExpect(jsonPath("$.netPaid").value(220));
                    mvc.perform(get(history).with(manager).param("from", "2026-01-02T00:00:00Z")
                        .param("to", "2026-01-03T00:00:00Z")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.netPaid").value(120));
                    mvc.perform(get(history).with(manager).param("from", "2026-01-03T00:00:00Z")
                        .param("to", "2026-01-03T00:00:00Z")).andExpect(status().isBadRequest());
                    mvc.perform(get(history + "/{orderId}", paid).with(manager)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.items[0].sku").value("HISTORIC-SKU"))
                        .andExpect(jsonPath("$.items[0].name").value("Original sale name"));
                    mvc.perform(get(history + "/{orderId}", paid).with(staff)).andExpect(status().isForbidden());
                    for (long hidden : List.of(pending, otherCustomerOrder)) {
                        mvc.perform(get(history + "/{orderId}", hidden).with(manager)).andExpect(status().isNotFound());
                    }
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }
    }

    private static long createStore(JdbcTemplate jdbc) {
        String code = "CUSTOMER-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store_settings (store_code, store_name) VALUES (?, 'Customer test')", code);
        return jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
    }

    private static long createUser(JdbcTemplate jdbc, long store) {
        jdbc.update("""
            INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, 'TEST', 'employee', 'employee@example.invalid', 'fixture-not-a-password-hash', 'Test')
            """, store);
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ?", Long.class, store);
    }

    private static long sale(JdbcTemplate jdbc, long store, long customer, long user, String number,
                             String status, String date, int paid, int refunded) {
        jdbc.update("""
            INSERT INTO orders (store_id, customer_id, order_number, idempotency_key, status, order_date,
                total_amount, paid_amount, refunded_amount, created_by, cancelled_at, cancellation_reason)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                CASE WHEN ? = 'CANCELLED' THEN CURRENT_TIMESTAMP ELSE NULL END,
                CASE WHEN ? = 'CANCELLED' THEN 'Test cancellation' ELSE NULL END)
            """, store, customer, number, number, status, Timestamp.from(Instant.parse(date)),
            paid, paid, refunded, user, status, status);
        return jdbc.queryForObject("SELECT id FROM orders WHERE store_id = ? AND order_number = ?", Long.class, store, number);
    }

    private static void createSnapshot(JdbcTemplate jdbc, long store, long order) {
        jdbc.update("INSERT INTO categories (store_id, category_code, category_name) VALUES (?, 'TEST', 'Test')", store);
        jdbc.update("""
            INSERT INTO products (store_id, category_id, sku, product_name, selling_price, mrp)
            SELECT store_id, id, 'CURRENT-SKU', 'Current product name', 120, 120 FROM categories WHERE store_id = ?
            """, store);
        jdbc.update("""
            INSERT INTO order_items (order_id, product_id, sku_snapshot, product_name_snapshot,
                quantity, unit_price, mrp, taxable_amount, line_total)
            SELECT ?, id, 'HISTORIC-SKU', 'Original sale name', 1, 100, 100, 100, 100 FROM products WHERE store_id = ?
            """, order, store);
    }

    private static RequestPostProcessor actor(long store, long user, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(user)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
