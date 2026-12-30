package com.retailos.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import jakarta.validation.constraints.*;

public final class PaymentModels {
    private PaymentModels() {}

    public record Payment(long id, long orderId, String number, String method, String status,
                          BigDecimal amount, Long processedBy, Instant paidAt) {}
    public record Refund(long id, long paymentId, long orderId, String number, String status,
                         BigDecimal amount, String reason, long processedBy, Instant processedAt) {}
    public record RefundInput(@NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal amount,
                              @NotBlank @Size(max = 500) String reason) {}
    public record RefundResult(Refund refund, boolean replay) {}
    public record Details(Payment payment, List<Refund> refunds, BigDecimal refunded, BigDecimal remaining) {}
    public record Page(List<Payment> items, int page, int size, long total) {}
}
