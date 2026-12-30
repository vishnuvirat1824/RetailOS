package com.retailos.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.retailos.RetailOsApplication;
import java.util.UUID;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "RETAILOS_TEST_MYSQL", matches = "true")
class CatalogFlowTest {
    private static final String CATEGORIES = "/api/v1/categories";
    private static final String PRODUCTS = "/api/v1/products";
    private static final String CATEGORY = """
        {"code":"FOOD","name":"Food"}
        """;

    @Test
    void managesStoreCatalogueWithValidationAndRoleChecks() {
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
                    long store = createStore(jdbc);
                    var manager = actor(store, "MANAGER");
                    var staff = actor(store, "STAFF");
                    var foreignManager = actor(createStore(jdbc), "MANAGER");

                    mvc.perform(get(PRODUCTS)).andExpect(status().isUnauthorized());
                    mvc.perform(post(CATEGORIES).with(staff).contentType("application/json").content(CATEGORY))
                        .andExpect(status().isForbidden());
                    var category = mvc.perform(post(CATEGORIES).with(manager).contentType("application/json")
                        .content(CATEGORY)).andExpect(status().isCreated()).andReturn().getResponse();
                    long categoryId = mapper.readTree(category.getContentAsString()).get("id").asLong();
                    var child = mvc.perform(post(CATEGORIES).with(manager).contentType("application/json")
                        .content("""
                            {"code":"SNACKS","name":"Snacks","parentId":%d}
                            """.formatted(categoryId))).andExpect(status().isCreated()).andReturn().getResponse();
                    long childId = mapper.readTree(child.getContentAsString()).get("id").asLong();
                    String categoryUpdate = """
                        {"code":"FOOD","name":"Groceries","version":0,"parentId":%d}
                        """;
                    mvc.perform(put(CATEGORIES + "/{id}", categoryId).with(manager).contentType("application/json")
                        .content(categoryUpdate.formatted(childId))).andExpect(status().isBadRequest());
                    mvc.perform(put(CATEGORIES + "/{id}", categoryId).with(manager).contentType("application/json")
                        .content("""
                            {"code":"FOOD","name":"Groceries","version":0}
                            """)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
                    mvc.perform(delete(CATEGORIES + "/{id}", childId).with(manager)).andExpect(status().isNoContent());

                    String product = """
                        {"categoryId":%d,"sku":"rice-01","name":"Rice 100%%","purchasePrice":45,
                         "sellingPrice":55,"mrp":60,"gstRate":5,"barcode":"00123"}
                        """.formatted(categoryId);
                    mvc.perform(post(PRODUCTS).with(foreignManager).contentType("application/json").content(product))
                        .andExpect(status().isBadRequest());
                    mvc.perform(post(PRODUCTS).with(manager).contentType("application/json")
                        .content(product.replace("\"mrp\":60", "\"mrp\":50"))).andExpect(status().isBadRequest());
                    var created = mvc.perform(post(PRODUCTS).with(manager).contentType("application/json")
                        .content(product)).andExpect(status().isCreated()).andExpect(jsonPath("$.sku").value("RICE-01"))
                        .andReturn().getResponse();
                    long id = mapper.readTree(created.getContentAsString()).get("id").asLong();
                    mvc.perform(post(PRODUCTS).with(manager).contentType("application/json").content(product))
                        .andExpect(status().isConflict());
                    mvc.perform(post(PRODUCTS).with(manager).contentType("application/json")
                        .content(product.replace("\"sku\":\"rice-01\",", "").replace("00123", "00456")))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.sku").value(org.hamcrest.Matchers.startsWith("SKU-")));
                    mvc.perform(get(PRODUCTS + "/{id}", id).with(foreignManager)).andExpect(status().isNotFound());
                    mvc.perform(get(PRODUCTS + "/{id}", id).with(staff)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.purchasePrice").doesNotExist());
                    mvc.perform(get(PRODUCTS).with(staff).param("search", "%").param("categoryId", "" + categoryId)
                        .param("sort", "-price").param("size", "1").param("page", "1"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                        .andExpect(jsonPath("$.items.length()").value(1));
                    mvc.perform(get(PRODUCTS).with(staff).param("sort", "unknown")).andExpect(status().isBadRequest());

                    String update = product.replace("\"name\":", "\"version\":0,\"name\":");
                    mvc.perform(put(PRODUCTS + "/{id}", id).with(manager).contentType("application/json").content(update))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
                    mvc.perform(put(PRODUCTS + "/{id}", id).with(manager).contentType("application/json").content(update))
                        .andExpect(status().isConflict());
                    mvc.perform(delete(CATEGORIES + "/{id}", categoryId).with(manager)).andExpect(status().isConflict());
                    mvc.perform(delete(PRODUCTS + "/{id}", id).with(manager)).andExpect(status().isNoContent());
                    mvc.perform(get(PRODUCTS + "/{id}", id).with(staff)).andExpect(status().isNotFound());
                    mvc.perform(get(PRODUCTS + "/{id}", id).with(manager)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.active").value(false));
                    mvc.perform(get(PRODUCTS).with(staff).param("includeInactive", "true"))
                        .andExpect(status().isForbidden());
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }
    }

    private long createStore(JdbcTemplate jdbc) {
        String code = "CAT-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store_settings (store_code, store_name) VALUES (?, 'Catalogue test')", code);
        return jdbc.queryForObject("SELECT id FROM store_settings WHERE store_code = ?", Long.class, code);
    }

    private RequestPostProcessor actor(long store, String role) {
        return jwt().jwt(token -> token.claim("store_id", store).claim("roles", java.util.List.of(role)))
            .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
