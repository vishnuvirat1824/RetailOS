package com.retailos.catalog;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.catalog.CatalogModels.*;
import static com.retailos.catalog.CatalogRepository.keys;

@Service
class CatalogService {
    private final CatalogRepository repository;

    CatalogService(CatalogRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Page<Category> categories(long store, String search, boolean inactive, int page, int size) {
        return repository.categories(store, search, inactive, page, size);
    }

    @Transactional(readOnly = true)
    public Page<Product> products(long store, String search, Long category, boolean inactive, int page, int size,
                                  String sort) {
        String order = switch (sort) {
            case "name" -> "product_name ASC";
            case "-name" -> "product_name DESC";
            case "price" -> "selling_price ASC";
            case "-price" -> "selling_price DESC";
            case "sku" -> "sku ASC";
            case "-sku" -> "sku DESC";
            default -> throw error(HttpStatus.BAD_REQUEST, "Unknown product sort");
        };
        return repository.products(store, search, category, inactive, page, size, order);
    }

    Category category(long store, long id, boolean includeInactive) {
        return repository.category(store, id).filter(row -> row.active() || includeInactive)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Category not found"));
    }

    Product product(long store, long id, boolean includeInactive) {
        return repository.product(store, id).filter(row -> row.active() || includeInactive)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Product not found"));
    }

    @Transactional
    public Category createCategory(long store, CategoryInput input) {
        lockStore(store);
        validateParent(store, null, input.parentId());
        long id = repository.insert("""
            INSERT INTO categories (store_id, parent_id, category_code, category_name, description, display_order)
            VALUES (:store, :parent, :code, :name, :description, :display)
            """, categoryParams(store, 0, input));
        return category(store, id, true);
    }

    @Transactional
    public Category updateCategory(long store, long id, CategoryInput input) {
        lockStore(store);
        category(store, id, false);
        requireVersion(input.version());
        validateParent(store, id, input.parentId());
        requireUpdated(repository.update("""
            UPDATE categories SET parent_id = :parent, category_code = :code, category_name = :name,
                description = :description, display_order = :display, version = version + 1
            WHERE store_id = :store AND id = :id AND version = :version
            """, categoryParams(store, id, input)));
        return category(store, id, true);
    }

    @Transactional
    public void deactivateCategory(long store, long id) {
        lockStore(store);
        if (!category(store, id, true).active()) {
            return;
        }
        if (repository.categoryInUse(store, id)) {
            throw error(HttpStatus.CONFLICT, "Category has active products or subcategories");
        }
        repository.update("""
            UPDATE categories SET active = FALSE, version = version + 1 WHERE store_id = :store AND id = :id
            """, keys(store, id));
    }

    @Transactional
    public Product createProduct(long store, ProductInput input) {
        lockStore(store);
        validateProduct(store, input);
        String sku = input.sku() == null ? "SKU-" + UUID.randomUUID() : input.sku();
        long id = repository.insert("""
            INSERT INTO products (store_id, category_id, sku, barcode, product_name, description, brand,
                unit_of_measure, hsn_code, purchase_price, selling_price, mrp, gst_rate, track_inventory)
            VALUES (:store, :category, :sku, :barcode, :name, :description, :brand,
                :unit, :hsn, :cost, :price, :mrp, :gst, :track)
            """, productParams(store, 0, input).addValue("sku", sku.toUpperCase(Locale.ROOT)));
        return product(store, id, true);
    }

    @Transactional
    public Product updateProduct(long store, long id, ProductInput input) {
        lockStore(store);
        Product existing = product(store, id, false);
        requireVersion(input.version());
        if (input.sku() != null && !input.sku().equalsIgnoreCase(existing.sku())) {
            throw error(HttpStatus.BAD_REQUEST, "SKU is immutable");
        }
        validateProduct(store, input);
        requireUpdated(repository.update("""
            UPDATE products SET category_id = :category, barcode = :barcode, product_name = :name,
                description = :description, brand = :brand, unit_of_measure = :unit, hsn_code = :hsn,
                purchase_price = :cost, selling_price = :price, mrp = :mrp, gst_rate = :gst,
                track_inventory = :track, version = version + 1
            WHERE store_id = :store AND id = :id AND version = :version
            """, productParams(store, id, input)));
        return product(store, id, true);
    }

    @Transactional
    public void deactivateProduct(long store, long id) {
        lockStore(store);
        product(store, id, true);
        repository.update("""
            UPDATE products SET active = FALSE, version = version + 1
            WHERE store_id = :store AND id = :id AND active = TRUE
            """, keys(store, id));
    }

    private void validateProduct(long store, ProductInput input) {
        if (input.sellingPrice().compareTo(input.mrp()) > 0) {
            throw error(HttpStatus.BAD_REQUEST, "Selling price cannot exceed MRP");
        }
        if (repository.category(store, input.categoryId()).filter(Category::active).isEmpty()) {
            throw error(HttpStatus.BAD_REQUEST, "Category must be active in your store");
        }
    }

    private void validateParent(long store, Long id, Long parent) {
        Set<Long> visited = new HashSet<>();
        if (id != null) {
            visited.add(id);
        }
        while (parent != null) {
            if (!visited.add(parent)) {
                throw error(HttpStatus.BAD_REQUEST, "Category hierarchy cannot contain a cycle");
            }
            parent = repository.category(store, parent).filter(Category::active)
                .orElseThrow(() -> error(HttpStatus.BAD_REQUEST, "Parent category must be active in your store"))
                .parentId();
        }
    }

    private void lockStore(long store) {
        if (!repository.lockStore(store)) {
            throw error(HttpStatus.FORBIDDEN, "Store is unavailable");
        }
    }

    private static void requireVersion(Long version) {
        if (version == null) {
            throw error(HttpStatus.BAD_REQUEST, "Version is required for updates");
        }
    }

    private static void requireUpdated(int rows) {
        if (rows != 1) {
            throw error(HttpStatus.CONFLICT, "Record changed. Reload before updating.");
        }
    }

    private static MapSqlParameterSource categoryParams(long store, long id, CategoryInput input) {
        return keys(store, id).addValue("parent", input.parentId())
            .addValue("code", input.code().toUpperCase(Locale.ROOT)).addValue("name", input.name().strip())
            .addValue("description", clean(input.description())).addValue("display",
                input.displayOrder() == null ? 0 : input.displayOrder()).addValue("version", input.version());
    }

    private static MapSqlParameterSource productParams(long store, long id, ProductInput input) {
        return keys(store, id).addValue("category", input.categoryId()).addValue("barcode", clean(input.barcode()))
            .addValue("name", input.name().strip()).addValue("description", clean(input.description()))
            .addValue("brand", clean(input.brand())).addValue("unit", input.unit() == null ? "PCS" : input.unit().toUpperCase(Locale.ROOT))
            .addValue("hsn", clean(input.hsnCode())).addValue("cost", zeroIfMissing(input.purchasePrice()))
            .addValue("price", input.sellingPrice()).addValue("mrp", input.mrp())
            .addValue("gst", zeroIfMissing(input.gstRate())).addValue("track", !Boolean.FALSE.equals(input.trackInventory()))
            .addValue("version", input.version());
    }

    private static BigDecimal zeroIfMissing(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException error(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }
}
