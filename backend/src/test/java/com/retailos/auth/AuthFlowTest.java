package com.retailos.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailos.RetailOsApplication;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class AuthFlowTest {
    @Test
    void verifiesAuthenticationAndRotationAgainstMysql() {
        try (var context = SpringApplication.run(RetailOsApplication.class,
            "--server.port=0", "--retailos.auth.bootstrap-password=")) {
            var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                status.setRollbackOnly();
                try {
                    var jdbc = context.getBean(JdbcTemplate.class);
                    var mapper = context.getBean(ObjectMapper.class);
                    var mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                        .apply(springSecurity()).build();
                    String store = "TEST-" + UUID.randomUUID();
                    String password = UUID.randomUUID().toString();
                    jdbc.update("INSERT INTO store_settings (store_code, store_name) VALUES (?, 'Auth test')", store);
                    long storeId = jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code=?", Long.class, store);
                    jdbc.update("""
                        INSERT INTO users (store_id, employee_code, username, email, password_hash, first_name)
                        VALUES (?, 'TEST', 'admin', 'admin@example.invalid', ?, 'Admin')
                        """, storeId, context.getBean(PasswordEncoder.class).encode(password));
                    jdbc.update("""
                        INSERT INTO user_roles (user_id, role_id)
                        SELECT u.id, r.id FROM users u CROSS JOIN roles r WHERE u.store_id = ? AND r.role_name='ADMIN'
                        """, storeId);
                    String base = "/api/v1/auth";
                    var csrf = mvc.perform(get(base + "/csrf")).andExpect(status().isOk()).andReturn().getResponse();
                    Cookie csrfCookie = csrf.getCookie("XSRF-TOKEN");
                    String csrfHeader = mapper.readTree(csrf.getContentAsString()).get("token").asText();
                    String login = mapper.writeValueAsString(new AuthController.Login(store, "admin", password));
                    mvc.perform(post(base + "/login").contentType("application/json").content(login))
                        .andExpect(status().isForbidden());
                    var loggedIn = mvc.perform(post(base + "/login").cookie(csrfCookie)
                        .header("X-XSRF-TOKEN", csrfHeader).contentType("application/json").content(login))
                        .andExpect(status().isOk()).andReturn().getResponse();
                    String jwt = mapper.readTree(loggedIn.getContentAsString()).get("accessToken").asText();
                    Cookie first = loggedIn.getCookie("retailos_refresh");
                    assertTrue(first.isHttpOnly());
                    mvc.perform(get(base + "/me").header("Authorization", "Bearer " + jwt))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("ADMIN"));
                    String staff = mapper.writeValueAsString(new AuthController.Registration(
                        "staff", "staff@example.invalid", "Staff", password, "STAFF"));
                    mvc.perform(post(base + "/register").header("Authorization", "Bearer " + jwt)
                        .contentType("application/json").content(staff)).andExpect(status().isCreated());
                    String staffLogin = mapper.writeValueAsString(new AuthController.Login(store, "staff", password));
                    var staffSession = mvc.perform(post(base + "/login").cookie(csrfCookie)
                        .header("X-XSRF-TOKEN", csrfHeader).contentType("application/json").content(staffLogin))
                        .andExpect(status().isOk()).andReturn().getResponse();
                    String staffJwt = mapper.readTree(staffSession.getContentAsString()).get("accessToken").asText();
                    mvc.perform(post(base + "/register").header("Authorization", "Bearer " + staffJwt)
                        .contentType("application/json").content(staff)).andExpect(status().isForbidden());
                    var rotated = mvc.perform(post(base + "/refresh").cookie(csrfCookie, first)
                        .header("X-XSRF-TOKEN", csrfHeader)).andExpect(status().isOk()).andReturn().getResponse();
                    Cookie second = rotated.getCookie("retailos_refresh");
                    assertNotEquals(first.getValue(), second.getValue());
                    for (Cookie revoked : new Cookie[]{first, second}) {
                        mvc.perform(post(base + "/refresh").cookie(csrfCookie, revoked)
                            .header("X-XSRF-TOKEN", csrfHeader)).andExpect(status().isUnauthorized());
                    }
                    Cookie staffRefresh = staffSession.getCookie("retailos_refresh");
                    mvc.perform(post(base + "/logout").cookie(csrfCookie, staffRefresh)
                        .header("X-XSRF-TOKEN", csrfHeader)).andExpect(status().isNoContent());
                    mvc.perform(post(base + "/refresh").cookie(csrfCookie, staffRefresh)
                        .header("X-XSRF-TOKEN", csrfHeader)).andExpect(status().isUnauthorized());
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }
    }
}
