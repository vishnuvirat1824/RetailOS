package com.retailos.purchase;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class PurchaseModels {
    private PurchaseModels() {}

    public enum Status { DRAFT, ORDERED, PARTIALLY_RECEIVED, RECEIVED, CANCELLED }
    public enum TaxMode { INTRA_STATE, INTER_STATE }

    public record SupplierInput(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,50}") String code,
                                @NotBlank @Size(max = 180) String name,
                                @Pattern(regexp = "[A-Za-z0-9]{15}") String gstin,
                                @Size(max = 150) String contactPerson, @Email @Size(max = 254) String email,
                                @Size(max = 20) String phone, @Size(max = 255) String addressLine1,
                                @Size(max = 255) String addressLine2, @Size(max = 100) String city,
                                @Size(max = 100) String state, @Size(max = 12) String postalCode,
                                @PositiveOrZero Integer paymentTermsDays, @PositiveOrZero Long version) {}

    public record Supplier(long id, String code, String name, String gstin, String contactPerson, String email,
                           String phone, String addressLine1, String addressLine2, String city, String state,
                           String postalCode, int paymentTermsDays, boolean active, long version) {}

    public record LineInput(@Positive long productId,
                            @NotNull @Positive @Digits(integer = 16, fraction = 3) BigDecimal quantity,
                            @NotNull @PositiveOrZero @Digits(integer = 15, fraction = 4) BigDecimal unitCost,
                            @PositiveOrZero @Digits(integer = 15, fraction = 4) BigDecimal discount,
                            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal gstRate) {}

    public record OrderInput(@Positive long supplierId, @NotNull LocalDate orderDate,
                             LocalDate expectedDeliveryDate, @Size(max = 100) String supplierInvoiceNumber,
                             @Size(max = 1000) String notes, @NotNull TaxMode taxMode,
                             @NotEmpty @Size(max = 100) List<@NotNull @Valid LineInput> items,
                             @PositiveOrZero Long version) {}

    public record Version(@NotNull @PositiveOrZero Long version) {}

    public record ReceiptLine(@Positive long productId,
                              @NotNull @Positive @Digits(integer = 16, fraction = 3) BigDecimal quantity) {}

    public record Receipt(@NotNull @PositiveOrZero Long version,
                          @NotEmpty @Size(max = 100) List<@NotNull @Valid ReceiptLine> items) {}

    public record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal taxable, BigDecimal cgst,
                         BigDecimal sgst, BigDecimal igst, BigDecimal total) {}

    public record Order(long id, long supplierId, String supplierName, String purchaseNumber,
                        String supplierInvoiceNumber, Status status, LocalDate orderDate,
                        LocalDate expectedDeliveryDate, Instant receivedAt, Totals totals, String notes,
                        long createdBy, long version) {}

    public record Item(long productId, BigDecimal quantityOrdered, BigDecimal quantityReceived,
                       BigDecimal unitCost, BigDecimal discount, BigDecimal gstRate, BigDecimal tax,
                       BigDecimal lineTotal) {}

    public record Details(Order order, List<Item> items) {}
    public record Page<T>(List<T> items, int page, int size, long total) {}
}
