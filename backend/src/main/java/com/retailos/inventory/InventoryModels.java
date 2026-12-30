package com.retailos.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import jakarta.validation.constraints.*;

public final class InventoryModels {
    private InventoryModels() {}

    public enum Operation { ADD, REDUCE, ADJUST }

    public record Change(@NotNull Operation operation,
                         @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 3) BigDecimal quantity,
                         @NotBlank @Size(max = 500) String reason, @PositiveOrZero Long version) {}

    public record ReorderLevel(
        @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 3) BigDecimal reorderLevel) {}

    public record Stock(long productId, String sku, String productName, BigDecimal quantityOnHand,
                        BigDecimal reservedQuantity, BigDecimal availableQuantity, BigDecimal reorderLevel,
                        boolean lowStock, long version) {}

    public record Movement(long id, long productId, String type, BigDecimal quantityChange,
                           BigDecimal quantityBefore, BigDecimal quantityAfter, String reason,
                           Long performedBy, Instant occurredAt, String referenceType, Long referenceId) {}

    public record Page<T>(List<T> items, int page, int size, long total) {}
}
