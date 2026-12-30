package com.retailos.frontend;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.retailos.RetailOsApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_BROWSER", matches = "true")
class FrontendBrowserTest {
    @Test
    void runsBrowserSmokeAgainstRealApplication() throws Exception {
        try (var application = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=", "--retailos.gemini.api-key=")) {
            var jdbc = application.getBean(JdbcTemplate.class);
            var bcrypt = application.getBean(PasswordEncoder.class);
            String code = "UI-" + UUID.randomUUID();
            String password = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO store_settings (store_code, store_name) VALUES (?, 'Browser test')", code);
            long id = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
            try {
                jdbc.update("""
                    INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
                    VALUES (?, 'ADMIN', 'admin', 'admin@example.invalid', ?, 'Test Admin')
                    """, id, bcrypt.encode(password));
                jdbc.update("""
                    INSERT INTO user_roles (user_id, role_id)
                    SELECT u.id, r.id FROM users u CROSS JOIN roles r WHERE u.store_id = ? AND r.role_name = 'ADMIN'
                    """, id);
                jdbc.update("INSERT INTO categories (store_id, category_code, category_name) VALUES (?, 'TEST', 'Test')", id);
                jdbc.update("""
                    INSERT INTO products (store_id, category_id, sku, product_name, purchase_price, selling_price, mrp, gst_rate)
                    SELECT store_id, id, 'COFFEE', 'Test Coffee', 50, 100, 100, 18 FROM categories WHERE store_id = ?
                    """, id);
                jdbc.update("""
                    INSERT INTO inventory (store_id, product_id, quantity_on_hand, reorder_level)
                    SELECT store_id, id, 4, 2 FROM products WHERE store_id = ?
                    """, id);
                String node = System.getenv().getOrDefault("RETAILOS_NODE", "node");
                var command = new ProcessBuilder(node, Path.of("..", "frontend", "tests", "smoke.cjs").toString())
                    .inheritIO();
                int port = ((ServletWebServerApplicationContext) application).getWebServer().getPort();
                command.environment().put("RETAILOS_TEST_URL", "http://127.0.0.1:" + port);
                command.environment().put("RETAILOS_TEST_STORE", code);
                command.environment().put("RETAILOS_TEST_PASSWORD", password);
                Process process = command.start();
                try {
                    assertTrue(process.waitFor(90, TimeUnit.SECONDS), "Browser smoke timed out");
                    assertEquals(0, process.exitValue(), "Browser smoke failed");
                } finally {
                    if (process.isAlive()) {
                        process.descendants().forEach(ProcessHandle::destroy);
                        process.destroy();
                    }
                }
            } finally {
                for (String table : List.of("notifications", "stock_movements", "inventory", "refunds", "payments",
                    "invoices", "orders", "customers", "purchases", "suppliers", "products", "categories", "users")) {
                    jdbc.update("DELETE FROM " + table + " WHERE store_id = ?", id);
                }
                jdbc.update("DELETE FROM store_settings WHERE id = ?", id);
            }
        }
    }
}
