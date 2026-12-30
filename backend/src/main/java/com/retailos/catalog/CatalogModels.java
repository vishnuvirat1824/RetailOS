package com.retailos.catalog;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.*;

public final class CatalogModels {
    private CatalogModels() {}

    public record CategoryInput(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,50}") String code,
        @NotBlank @Size(max = 120) String name,
        @Size(max = 500) String description,
        @Positive Long parentId,
        @PositiveOrZero Integer displayOrder,
        @PositiveOrZero Long version
    ) {}

    public record ProductInput(
        @Positive long categoryId,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String sku,
        @Size(max = 64) String barcode,
        @NotBlank @Size(max = 180) String name,
        @Size(max = 1000) String description,
        @Size(max = 120) String brand,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,20}") String unit,
        @Size(max = 20) String hsnCode,
        @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal purchasePrice,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal sellingPrice,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal mrp,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal gstRate,
        Boolean trackInventory,
        @PositiveOrZero Long version
    ) {}

    public record Category(long id, Long parentId, String code, String name, String description,
                           int displayOrder, boolean active, long version) {}

    public record Product(long id, long categoryId, String sku, String barcode, String name,
                          String description, String brand, String unit, String hsnCode,
                          @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal purchasePrice,
                          BigDecimal sellingPrice, BigDecimal mrp, BigDecimal gstRate,
                          boolean trackInventory, boolean active, long version) {
        Product withoutCost() {
            return new Product(id, categoryId, sku, barcode, name, description, brand, unit, hsnCode,
                null, sellingPrice, mrp, gstRate, trackInventory, active, version);
        }
    }

    public record Page<T>(List<T> items, int page, int size, long total) {}
}
