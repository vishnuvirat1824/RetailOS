package com.retailos.analytics;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailos.RetailOsApplication;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class AnalyticsFlowTest {
    private static final String SALES = "/api/v1/analytics/sales";

    @Test
    void reconcilesReportAndExcelAgainstCheckoutAndRefundData() throws Exception {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var json = context.getBean(ObjectMapper.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                .apply(springSecurity()).build();
            String code = "AN-" + UUID.randomUUID();
            jdbc.update("INSERT INTO store_settings(store_code, store_name) VALUES (?, 'Analytics test')", code);
            long store = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
            try {
                jdbc.update("""
                    INSERT INTO users(store_id, employee_code, username, email, password_hash, first_name)
                    VALUES (?, 'REPORTER', 'reporter', 'reporter@example.invalid', 'fixture-hash', 'Reporter')
                    """, store);
                long actorId = jdbc.queryForObject("SELECT id FROM users WHERE store_id = ?", Long.class, store);
                var manager = actor(store, actorId, "MANAGER");
                var staff = actor(store, actorId, "STAFF");
                jdbc.update("INSERT INTO categories (store_id, category_code, category_name) VALUES (?, 'TEST', 'Test')", store);
                long coffee = product(jdbc, store, "COFFEE", "Ground Coffee", 40, 100, 18);
                long tea = product(jdbc, store, "TEA", "Assam Tea", 20, 50, 0);
                long first = checkout(mvc, json, manager, coffee, 2, "first");
                long second = checkout(mvc, json, manager, tea, 3, "second");
                long legacy = checkout(mvc, json, manager, coffee, 1, "legacy");
                long cancelled = checkout(mvc, json, manager, tea, 4, "cancelled");
                date(jdbc, first, "2025-12-31T18:30:00Z");
                date(jdbc, second, "2026-01-02T18:29:59Z");
                date(jdbc, legacy, "2026-01-02T18:30:00Z");
                date(jdbc, cancelled, "2026-01-01T18:30:00Z");
                jdbc.update("UPDATE order_items SET unit_cost_snapshot = NULL WHERE order_id = ?", legacy);
                jdbc.update("UPDATE products SET purchase_price = 999 WHERE id = ?", coffee);
                long payment = jdbc.queryForObject("SELECT id FROM payments WHERE order_id = ?", Long.class, first);
                mvc.perform(post("/api/v1/payments/" + payment + "/refunds").with(manager)
                    .header("Idempotency-Key", "analytics-refund").contentType("application/json")
                    .content("{\"amount\":59,\"reason\":\"Price adjustment\"}")).andExpect(status().isCreated());
                mvc.perform(post("/api/v1/orders/" + cancelled + "/cancel").with(manager).contentType("application/json")
                    .content("{\"reason\":\"Cancelled order\"}")).andExpect(status().isOk());

                mvc.perform(get(SALES).with(staff)).andExpect(status().isForbidden());
                mvc.perform(get(SALES + "/export").with(staff)).andExpect(status().isForbidden());
                mvc.perform(get(SALES).with(manager).param("from", "2026-01-02")).andExpect(status().isBadRequest());
                mvc.perform(get(SALES).with(manager).param("from", "2026-01-03").param("to", "2026-01-02"))
                    .andExpect(status().isBadRequest());
                mvc.perform(get(SALES).with(manager).param("from", "2026-01-01").param("to", "2026-01-02"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totals.orders").value(2))
                    .andExpect(jsonPath("$.totals.paid").value(386)).andExpect(jsonPath("$.totals.refunded").value(59))
                    .andExpect(jsonPath("$.totals.netCollected").value(327))
                    .andExpect(jsonPath("$.totals.netRevenueExGst").value(300))
                    .andExpect(jsonPath("$.totals.costOfGoods").value(140))
                    .andExpect(jsonPath("$.totals.estimatedGrossProfit").value(160))
                    .andExpect(jsonPath("$.trend[0].periodStart").value("2026-01-01"))
                    .andExpect(jsonPath("$.trend[0].totals.estimatedGrossProfit").value(70))
                    .andExpect(jsonPath("$.trend[1].totals.estimatedGrossProfit").value(90))
                    .andExpect(jsonPath("$.topProducts[0].sku").value("TEA"))
                    .andExpect(jsonPath("$.topProducts[0].unitsSold").value(3));
                mvc.perform(get(SALES).with(manager).param("from", "2026-01-01").param("to", "2026-02-01")
                    .param("groupBy", "MONTH").param("topLimit", "1")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.totals.ordersWithoutCost").value(1))
                    .andExpect(jsonPath("$.totals.estimatedGrossProfit").doesNotExist())
                    .andExpect(jsonPath("$.trend[1].totals.orders").value(0))
                    .andExpect(jsonPath("$.topProducts.length()").value(1));

                byte[] bytes = mvc.perform(get(SALES + "/export").with(manager)
                    .param("from", "2026-01-01").param("to", "2026-01-02")).andExpect(status().isOk())
                    .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .andReturn().getResponse().getContentAsByteArray();
                try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                    assertEquals(3, workbook.getNumberOfSheets());
                    assertEquals(160, workbook.getSheet("Summary").getRow(5).getCell(6).getNumericCellValue());
                    assertEquals(CellType.NUMERIC, workbook.getSheet("Sales trend").getRow(4).getCell(0).getCellType());
                    assertEquals(70, workbook.getSheet("Sales trend").getRow(4).getCell(7).getNumericCellValue());
                    assertEquals("TEA", workbook.getSheet("Top products").getRow(4).getCell(1).getStringCellValue());
                }
                Files.write(Path.of("target", "phase10-sales-review.xlsx"), bytes);
            } finally {
                for (String table : List.of("notifications", "stock_movements", "inventory", "refunds", "payments",
                    "invoices", "orders", "products", "categories", "users")) {
                    jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", store);
                }
                jdbc.update("DELETE FROM store_settings WHERE id = ?", store);
            }
        }
    }

    private static void date(JdbcTemplate jdbc, long order, String timestamp) {
        jdbc.update("UPDATE orders SET order_date = FROM_UNIXTIME(?) WHERE id = ?", Instant.parse(timestamp).getEpochSecond(), order);
    }

    private static long product(JdbcTemplate jdbc, long store, String sku, String name, int cost, int price, int gst) {
        jdbc.update("""
            INSERT INTO products(store_id, category_id, sku, product_name, purchase_price, selling_price, mrp, gst_rate, track_inventory)
            SELECT store_id, id, ?, ?, ?, ?, ?, ?, FALSE FROM categories WHERE store_id = ?
            """, sku, name, cost, price, price, gst, store);
        return jdbc.queryForObject("SELECT id FROM products WHERE store_id = ? AND sku = ?", Long.class, store, sku);
    }

    private static long checkout(MockMvc mvc, ObjectMapper json, RequestPostProcessor actor, long product, int qty, String key)
        throws Exception {
        var result = mvc.perform(post("/api/v1/pos/checkout").with(actor).header("Idempotency-Key", key)
            .contentType("application/json").content("""
                {"taxMode":"INTRA_STATE","items":[{"productId":%d,"quantity":%d}]}
                """.formatted(product, qty))).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(result.getContentAsString()).get("order").get("id").asLong();
    }

    private static RequestPostProcessor actor(long store, long id, String role) {
        return jwt().jwt(token -> token.subject(Long.toString(id)).claim("store_id", store).claim("roles", List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
