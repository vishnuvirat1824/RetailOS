package com.retailos.notification;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailos.RetailOsApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class NotificationFlowTest {
    private static final String INBOX = "/api/v1/notifications";
    private static final String POS = "/api/v1/pos/checkout";

    @Test
    void streamsCommittedAlertsAndResumesFromLastEvent() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var json = context.getBean(ObjectMapper.class);
            var encoder = context.getBean(JwtEncoder.class);
            var mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            long store = createStore(jdbc);
            long otherStore = createStore(jdbc);
            try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
                 var readerWorker = Executors.newVirtualThreadPerTaskExecutor()) {
                String manager = token(encoder, store, createUser(jdbc, store, "manager"), "MANAGER");
                String cashier = token(encoder, store, createUser(jdbc, store, "cashier"), "STAFF");
                String colleague = token(encoder, store, createUser(jdbc, store, "colleague"), "STAFF");
                String outsider = token(encoder, otherStore, createUser(jdbc, otherStore, "manager"), "MANAGER");
                List<Long> products = createProducts(jdbc, store);
                long product = products.getFirst();
                long empty = products.getLast();
                String checkout = """
                    {"taxMode":"INTRA_STATE","items":[{"productId":%d,"quantity":2}]}
                    """.formatted(product);
                String failed = """
                    {"taxMode":"INTRA_STATE","items":[{"productId":%d,"quantity":2},{"productId":%d,"quantity":1}]}
                    """.formatted(product, empty);
                mvc.perform(get(INBOX)).andExpect(status().isUnauthorized());
                mvc.perform(post(POS).header("Authorization", cashier).header("Idempotency-Key", "rolled-back")
                    .contentType("application/json").content(failed)).andExpect(status().isConflict());
                mvc.perform(get(INBOX).header("Authorization", manager)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));

                long order;
                long lowStockId;
                long lastId;
                try (InputStream body = connect(client, port, manager, null);
                     var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                    assertEquals("ready", readEvent(readerWorker, reader, json).type());
                    var checkoutResponse = mvc.perform(post(POS).header("Authorization", cashier)
                        .header("Idempotency-Key", "sale").contentType("application/json").content(checkout))
                        .andExpect(status().isCreated()).andReturn().getResponse();
                    order = json.readTree(checkoutResponse.getContentAsString()).at("/order/id").asLong();
                    Event low = readEvent(readerWorker, reader, json);
                    assertEquals("notification", low.type());
                    assertEquals("LOW_STOCK", low.data().get("type").asText());
                    assertEquals(product, low.data().get("referenceId").asLong());
                    lowStockId = low.id();
                    Event sale = readEvent(readerWorker, reader, json);
                    assertEquals("ORDER", sale.data().get("type").asText());
                    assertEquals(order, sale.data().get("referenceId").asLong());
                    Event payment = readEvent(readerWorker, reader, json);
                    assertEquals("PAYMENT", payment.data().get("type").asText());
                    assertTrue(low.id() < sale.id() && sale.id() < payment.id());
                    lastId = payment.id();
                }
                mvc.perform(post(POS).header("Authorization", cashier).header("Idempotency-Key", "sale")
                    .contentType("application/json").content(checkout)).andExpect(status().isOk());
                mvc.perform(get(INBOX).header("Authorization", cashier)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(2));
                mvc.perform(get(INBOX).header("Authorization", colleague)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));
                mvc.perform(get(INBOX).header("Authorization", outsider)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(0));
                mvc.perform(put(INBOX + "/" + lowStockId + "/read").header("Authorization", cashier))
                    .andExpect(status().isNotFound());
                mvc.perform(put(INBOX + "/" + lastId + "/read").header("Authorization", manager))
                    .andExpect(status().isNoContent());
                mvc.perform(get(INBOX).header("Authorization", manager).param("unreadOnly", "true"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(2));
                mvc.perform(get(INBOX).header("Authorization", cashier).param("type", "PAYMENT").param("unreadOnly", "true"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(1));

                long paymentId = jdbc.queryForObject("SELECT id FROM payments WHERE order_id = ?", Long.class, order);
                mvc.perform(post("/api/v1/payments/" + paymentId + "/refunds").header("Authorization", manager)
                    .header("Idempotency-Key", "refund").contentType("application/json")
                    .content("{\"amount\":1,\"reason\":\"Test refund\"}")).andExpect(status().isCreated());
                try (InputStream body = connect(client, port, cashier, lastId);
                     var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                    assertEquals(lastId, readEvent(readerWorker, reader, json).data().get("cursor").asLong());
                    Event refund = readEvent(readerWorker, reader, json);
                    assertTrue(refund.id() > lastId);
                    assertEquals("Refund recorded", refund.data().get("title").asText());
                }
            } finally {
                removeFixtures(jdbc, store);
                removeFixtures(jdbc, otherStore);
            }
        }
    }

    private static InputStream connect(HttpClient client, int port, String auth, Long lastId) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + INBOX + "/stream"))
            .timeout(Duration.ofSeconds(8)).header("Authorization", auth).header("Accept", "text/event-stream");
        if (lastId != null) {
            request.header("Last-Event-ID", lastId.toString());
        }
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            response.body().close();
            fail("SSE returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    private static Event readEvent(ExecutorService worker, BufferedReader reader, ObjectMapper json) throws Exception {
        return worker.submit(() -> {
            long id = 0;
            String type = null;
            String data = null;
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("id:")) {
                    id = Long.parseLong(line.substring(3).strip());
                } else if (line.startsWith("event:")) {
                    type = line.substring(6).strip();
                } else if (line.startsWith("data:")) {
                    data = line.substring(5).strip();
                } else if (line.isEmpty() && type != null && data != null) {
                    return new Event(id, type, json.readTree(data));
                }
            }
            throw new IllegalStateException("SSE stream ended before event arrived");
        }).get(9, TimeUnit.SECONDS);
    }

    private static long createStore(JdbcTemplate jdbc) {
        String code = "SSE-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store_settings(store_code, store_name, low_stock_threshold) VALUES (?, 'SSE test', 2)", code);
        return jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
    }

    private static long createUser(JdbcTemplate jdbc, long store, String name) {
        jdbc.update("""
            INSERT INTO users(store_id, employee_code, username, email, password_hash, first_name)
            VALUES (?, ?, ?, ?, 'fixture', 'Test')
            """, store, name, name, name + "@example.invalid");
        return jdbc.queryForObject("SELECT id FROM users WHERE store_id = ? AND username = ?", Long.class, store, name);
    }

    private static List<Long> createProducts(JdbcTemplate jdbc, long store) {
        jdbc.update("INSERT INTO categories(store_id, category_code, category_name) VALUES (?, 'SSE', 'Test')", store);
        for (String sku : List.of("FIRST", "EMPTY")) {
            jdbc.update("""
                INSERT INTO products(store_id, category_id, sku, product_name, selling_price, mrp)
                SELECT store_id, id, ?, ?, 10, 10 FROM categories WHERE store_id = ?
                """, sku, sku, store);
        }
        List<Long> products = jdbc.queryForList("SELECT id FROM products WHERE store_id = ? ORDER BY id", Long.class, store);
        jdbc.update("INSERT INTO inventory(store_id, product_id, quantity_on_hand, reorder_level) VALUES (?, ?, 3, 2)",
            store, products.getFirst());
        return products;
    }

    private static String token(JwtEncoder encoder, long store, long id, String role) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("retailos").subject(Long.toString(id)).issuedAt(now)
            .expiresAt(now.plusSeconds(120)).claim("store_id", store).claim("roles", List.of(role)).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }

    private static void removeFixtures(JdbcTemplate jdbc, long store) {
        for (String table : List.of("notifications", "stock_movements", "inventory", "refunds", "payments",
            "invoices", "orders", "products", "categories", "users")) {
            jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
        }
        jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
    }

    private record Event(long id, String type, JsonNode data) {}
}
