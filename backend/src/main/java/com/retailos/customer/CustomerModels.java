package com.retailos.customer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class CustomerModels {
    private CustomerModels() {}

    public record Registration(@NotBlank @Size(max = 180) String name,
                               @Size(max = 32) @Pattern(regexp = "[+0-9 ().-]*") String phone,
                               @Email @Size(max = 254) String email,
                               @Pattern(regexp = "[A-Za-z0-9]{15}") String gstin,
                               @Size(max = 255) String addressLine1, @Size(max = 255) String addressLine2,
                               @Size(max = 100) String city, @Size(max = 100) String state,
                               @Size(max = 12) String postalCode) {}

    public record Summary(long id, String code, String name, String phone, String email) {}

    public record Details(long id, String code, String name, String phone, String email, String gstin,
                          String addressLine1, String addressLine2, String city, String state, String postalCode,
                          long loyaltyPoints, boolean active, Instant createdAt) {}

    public record Page<T>(List<T> items, int page, int size, long total) {}

    public record Purchase(long orderId, String orderNumber, String orderType, String status, Instant orderedAt,
                           BigDecimal total, BigDecimal paid, BigDecimal refunded, BigDecimal netPaid) {}

    public record PurchaseItem(long productId, String sku, String name, BigDecimal quantity, BigDecimal unitPrice,
                               BigDecimal discount, BigDecimal gstRate, BigDecimal lineTotal) {}

    public record PurchaseDetails(Purchase order, List<PurchaseItem> items) {}

    public record History(List<Purchase> items, int page, int size, long total,
                          BigDecimal totalPaid, BigDecimal totalRefunded, BigDecimal netPaid) {}
}
