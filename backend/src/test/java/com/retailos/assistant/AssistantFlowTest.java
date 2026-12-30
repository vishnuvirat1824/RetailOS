package com.retailos.assistant;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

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

import static com.retailos.assistant.AssistantModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class AssistantFlowTest {
    private static final String INSIGHTS = "/api/v1/ai/insights";

    @Test
    void readsStoreFactsAndKeepsLabelsOutOfProviderContext() {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=", "--retailos.gemini.api-key=")) {
            var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                status.setRollbackOnly();
                try {
                    var jdbc = context.getBean(JdbcTemplate.class);
                    var mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
                    long store = store(jdbc);
                    long foreign = store(jdbc);
                    long user = fixture(jdbc, store, "Local Label", 100);
                    fixture(jdbc, foreign, "Foreign Label", 700);
                    var manager = actor(store, user, "MANAGER");
                    String input = """
                        {"topic":"BUSINESS_OVERVIEW","from":"2026-01-02","to":"2026-01-02"}
                        """;
                    mvc.perform(post(INSIGHTS).contentType("application/json").content(input))
                        .andExpect(status().isUnauthorized());
                    mvc.perform(post(INSIGHTS).with(actor(store, user, "STAFF")).contentType("application/json").content(input))
                        .andExpect(status().isForbidden());
                    mvc.perform(post(INSIGHTS).with(actor(foreign, user, "MANAGER")).contentType("application/json").content(input))
                        .andExpect(status().isForbidden());
                    mvc.perform(post(INSIGHTS).with(manager).contentType("application/json").content(input))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.source").value("LOCAL"))
                        .andExpect(jsonPath("$.providerStatus").value("NOT_CONFIGURED"))
                        .andExpect(jsonPath("$.facts.sales.totals.orders").value(1))
                        .andExpect(jsonPath("$.facts.sales.totals.netRevenueExGst").value(100))
                        .andExpect(jsonPath("$.facts.sales.totals.estimatedGrossProfit").value(60))
                        .andExpect(jsonPath("$.facts.inventory.lowStockProducts").value(1))
                        .andExpect(jsonPath("$.facts.inventory.lowStockExamples[0].name").value("Local Label"));
                    mvc.perform(post(INSIGHTS).with(manager).contentType("application/json")
                        .content("{\"topic\":\"INVENTORY_INSIGHTS\",\"from\":\"2026-01-02\"}"))
                        .andExpect(status().isBadRequest());
                    mvc.perform(post(INSIGHTS).with(manager).contentType("application/json")
                        .content("{\"topic\":\"INVENTORY_INSIGHTS\"}")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.facts.sales").doesNotExist())
                        .andExpect(jsonPath("$.facts.inventory.trackedProducts").value(1));

                    LocalDate day = LocalDate.of(2026, 1, 2);
                    var facts = context.getBean(AssistantFacts.class).read(store, user,
                        new Request(Topic.BUSINESS_OVERVIEW, day, day));
                    String sent = context.getBean(AssistantService.class).providerInput(Topic.BUSINESS_OVERVIEW, facts);
                    for (String hidden : List.of("Local Label", "Foreign Label", "PRIVATE-SKU", "user@example.invalid",
                        "productId", "storeId", "orderId")) {
                        assertFalse(sent.contains(hidden), () -> "Provider payload contains " + hidden);
                    }
                    assertTrue(sent.contains("\"netRevenueExGst\":100"));
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }
    }

    private static long store(JdbcTemplate jdbc) {
        String code = "AI-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store_settings(store_code, store_name) VALUES (?, 'Assistant test')", code);
        return jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
    }

    private static long fixture(JdbcTemplate jdbc, long store, String name, int revenue) {
        jdbc.update("""
            INSERT INTO users(store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, 'TEST', 'reporter', 'user@example.invalid', 'fixture', 'Test')
            """, store);
        long user = jdbc.queryForObject("SELECT id FROM users WHERE store_id = ?", Long.class, store);
        jdbc.update("INSERT INTO categories(store_id, category_code, category_name) VALUES (?, 'AI', 'Test')", store);
        jdbc.update("""
            INSERT INTO products (store_id, category_id, sku, product_name, selling_price, mrp)
            SELECT store_id, id, 'PRIVATE-SKU', ?, ?, ? FROM categories WHERE store_id = ?
            """, name, revenue, revenue, store);
        long product = jdbc.queryForObject("SELECT id FROM products WHERE store_id = ?", Long.class, store);
        jdbc.update("""
            INSERT INTO orders(store_id, order_number, idempotency_key, status, order_date, taxable_amount,
                total_amount, paid_amount, created_by)
            VALUES (?, 'AI-TEST', 'test', 'COMPLETED', FROM_UNIXTIME(?), ?, ?, ?, ?)
            """, store, Instant.parse("2026-01-02T09:00:00Z").getEpochSecond(), revenue, revenue, revenue, user);
        long order = jdbc.queryForObject("SELECT id FROM orders WHERE store_id = ?", Long.class, store);
        jdbc.update("""
            INSERT INTO order_items(order_id, product_id, sku_snapshot, product_name_snapshot, quantity,
                unit_price, mrp, taxable_amount, line_total, unit_cost_snapshot)
            VALUES (?, ?, 'PRIVATE-SKU', ?, 1, ?, ?, ?, ?, 40)
            """, order, product, name, revenue, revenue, revenue, revenue);
        return user;
    }

    private static RequestPostProcessor actor(long store, long user, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(user)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
