package com.retailos.billing;

import java.nio.file.Files;
import java.nio.file.Path;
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
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class BillingFlowTest {
    @Test
    void verifiesRefundLedgerCapsAndInvoiceSnapshots() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var json = context.getBean(ObjectMapper.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .apply(springSecurity()).build();
            String storeCode = "BILL-" + UUID.randomUUID();
            jdbc.update("""
                INSERT INTO store_settings(store_code, store_name, gstin, address_line_1, state_name)
                VALUES (?, 'River Market', '36ABCDE1234F1Z5', '12 Market Road, Hyderabad', 'Telangana')
                """, storeCode);
            long store = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, storeCode);
            try {
                long cashier = user(jdbc, store, "cashier");
                long managerId = user(jdbc, store, "manager");
                var staff = actor(store, cashier, "STAFF");
                var manager = actor(store, managerId, "MANAGER");
                long product = product(jdbc, store);
                var checkout = mvc.perform(post("/api/v1/pos/checkout").with(staff)
                    .header("Idempotency-Key", "billing-sale").contentType("application/json").content("""
                        {"taxMode":"INTRA_STATE","items":[{"productId":%d,"quantity":2,"discount":10}]}
                        """.formatted(product))).andExpect(status().isCreated()).andReturn().getResponse();
                long order = json.readTree(checkout.getContentAsString()).get("order").get("id").asLong();
                var issuedAt = context.getBean(InvoiceService.class).find(store, order, null).invoice().date();
                assertTrue(java.time.Duration.between(issuedAt, java.time.Instant.now()).abs().toMinutes() < 2);
                String orderPath = "/api/v1/orders/" + order;
                var payments = mvc.perform(get("/api/v1/payments").with(manager).param("orderId", "" + order))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].amount").value(224.2)).andReturn().getResponse();
                var paymentRecord = json.readTree(payments.getContentAsString()).get("items").get(0);
                long payment = paymentRecord.get("id").asLong();
                assertRecent(paymentRecord.get("paidAt").asText());
                String path = "/api/v1/payments/" + payment;
                mvc.perform(get(path).with(staff)).andExpect(status().isForbidden());
                mvc.perform(get(path).with(actor(Long.MAX_VALUE, managerId, "MANAGER"))).andExpect(status().isNotFound());
                mvc.perform(get(orderPath + "/invoice").with(actor(store, managerId, "STAFF")))
                    .andExpect(status().isNotFound());
                mvc.perform(get(orderPath + "/invoice").with(actor(Long.MAX_VALUE, managerId, "MANAGER")))
                    .andExpect(status().isNotFound());
                jdbc.update("UPDATE products SET product_name = 'Renamed after checkout' WHERE id = ?", product);
                jdbc.update("UPDATE store_settings SET store_name = 'Renamed seller' WHERE id = ?", store);

                var firstRefund = refund(mvc, manager, path, "first", "24.20").andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("SUCCESS")).andReturn().getResponse();
                assertRecent(json.readTree(firstRefund.getContentAsString()).get("processedAt").asText());
                refund(mvc, manager, path, "first", "24.2").andExpect(status().isOk());
                refund(mvc, manager, path, "first", "24.3").andExpect(status().isConflict());
                refund(mvc, manager, path, "too-much", "201").andExpect(status().isConflict());
                raceRefunds(mvc, manager, path);
                mvc.perform(get(path).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.payment.status").value("PARTIALLY_REFUNDED"))
                    .andExpect(jsonPath("$.refunded").value(174.2)).andExpect(jsonPath("$.remaining").value(50))
                    .andExpect(jsonPath("$.refunds.length()").value(2));
                refund(mvc, manager, path, "last", "50").andExpect(status().isCreated());
                refund(mvc, manager, path, "last", "50.00").andExpect(status().isOk());
                refund(mvc, manager, path, "extra", "1").andExpect(status().isConflict());
                mvc.perform(get(path).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.payment.status").value("REFUNDED")).andExpect(jsonPath("$.remaining").value(0))
                    .andExpect(jsonPath("$.refunds.length()").value(3));
                mvc.perform(get(orderPath).with(manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.order.status").value("REFUNDED"))
                    .andExpect(jsonPath("$.order.refunded").value(224.2));
                mvc.perform(get("/api/v1/inventory/" + product).with(staff)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.quantityOnHand").value(8));
                mvc.perform(post(orderPath + "/invoice").with(manager)).andExpect(status().isNoContent());
                byte[] pdf = mvc.perform(get(orderPath + "/invoice").with(staff)).andExpect(status().isOk())
                    .andExpect(content().contentType("application/pdf"))
                    .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(".pdf")))
                    .andReturn().getResponse().getContentAsByteArray();
                var reader = new PdfReader(pdf);
                try {
                    assertEquals(1, reader.getNumberOfPages());
                    String page = new PdfTextExtractor(reader).getTextFromPage(1);
                    for (String expected : List.of("GST invoice", "River Market", "36ABCDE1234F1Z5", "Ground Coffee",
                        "CGST", "SGST", "17.10", "224.20", "REFUNDED")) {
                        assertTrue(page.contains(expected), () -> "PDF text missing: " + expected);
                    }
                    assertFalse(page.contains("Renamed after checkout"));
                } finally {
                    reader.close();
                }
                Files.write(Path.of("target", "phase9-invoice-review.pdf"), pdf);
            } finally {
                for (String table : List.of("notifications", "stock_movements", "inventory", "refunds", "payments", "invoices",
                    "orders", "products", "categories", "users")) {
                    jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
                }
                jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
            }
        }
    }

    private static void raceRefunds(MockMvc mvc, RequestPostProcessor manager, String path) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<Integer> attempt = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return refund(mvc, manager, path, UUID.randomUUID().toString(), "150").andReturn().getResponse().getStatus();
            };
            var first = workers.submit(attempt);
            var second = workers.submit(attempt);
            assertEquals(List.of(201, 409), List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
                .stream().sorted().toList());
        }
    }

    private static void assertRecent(String value) {
        var duration = java.time.Duration.between(java.time.Instant.parse(value), java.time.Instant.now()).abs();
        assertTrue(duration.toSeconds() < 120, "Payment/refund timestamp differs from the server clock");
    }

    private static ResultActions refund(MockMvc mvc, RequestPostProcessor manager, String path, String key, String amount)
        throws Exception {
        return mvc.perform(post(path + "/refunds").with(manager).header("Idempotency-Key", key)
            .contentType("application/json").content("""
                {"amount":%s,"reason":"Billing adjustment"}
                """.formatted(amount)));
    }

    private static long user(JdbcTemplate jdbc, long store, String name) {
        jdbc.update("""
            INSERT INTO users(store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, ?, ?, ?, 'fixture-not-a-password-hash', 'Billing')
            """, store, name, name, name + "@example.invalid");
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ? AND username = ?", Long.class, store, name);
    }

    private static long product(JdbcTemplate jdbc, long store) {
        jdbc.update("INSERT INTO categories(store_id, category_code, category_name) VALUES (?, 'PANTRY', 'Pantry')", store);
        jdbc.update("""
            INSERT INTO products(store_id, category_id, sku, product_name, hsn_code, selling_price, mrp, gst_rate)
            SELECT store_id, id, 'COF-250', 'Ground Coffee', '0901', 100, 100, 18 FROM categories WHERE store_id = ?
            """, store);
        long id = jdbc.queryForObject("SELECT id FROM products WHERE store_id = ?", Long.class, store);
        jdbc.update("INSERT INTO inventory(store_id, product_id, quantity_on_hand) VALUES (?, ?, 10)", store, id);
        return id;
    }

    private static RequestPostProcessor actor(long store, long user, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(user)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
