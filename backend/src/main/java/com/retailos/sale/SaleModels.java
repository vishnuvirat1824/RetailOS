package com.retailos.sale;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class SaleModels {
    private SaleModels() {}

    public enum TaxMode { INTRA_STATE, INTER_STATE }
    public enum MockPayment { APPROVE, DECLINE }

    public record Checkout(@Positive Long customerId, @NotNull TaxMode taxMode,
                           MockPayment mockPayment,
                           @NotEmpty @Size(max = 100) List<@NotNull @Valid LineInput> items) {}

    public record LineInput(@Positive long productId,
                            @NotNull @Positive @Digits(integer = 16, fraction = 3) BigDecimal quantity,
                            @PositiveOrZero @Digits(integer = 15, fraction = 4) BigDecimal discount) {}

    public record Cancellation(@NotBlank @Size(max = 500) String reason) {}

    public record Amounts(BigDecimal subtotal, BigDecimal discount, BigDecimal taxable,
                          BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal total) {}

    public record Line(long productId, String sku, String name, String hsn, BigDecimal quantity,
                       BigDecimal unitPrice, BigDecimal mrp, BigDecimal gstRate, Amounts amounts) {}

    public record Order(long id, String number, Long customerId, String status, Instant orderedAt,
                        long createdBy, Amounts amounts, BigDecimal paid, BigDecimal refunded,
                        Instant cancelledAt, String cancellationReason) {}

    public record Details(Order order, List<Line> items) {}
    public record CheckoutResult(Details details, boolean replay) {}
    public record Page(List<Order> items, int page, int size, long total) {}
}
