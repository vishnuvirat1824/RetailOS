package com.retailos.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class AnalyticsModels {
    private AnalyticsModels() {}

    public enum GroupBy { DAY, MONTH }
    public record Totals(long orders, BigDecimal paid, BigDecimal refunded, BigDecimal netCollected,
                         BigDecimal netRevenueExGst, BigDecimal costOfGoods, BigDecimal estimatedGrossProfit,
                         long ordersWithoutCost) {}
    public record Period(LocalDate periodStart, Totals totals) {}
    public record Product(long productId, String sku, String name, BigDecimal unitsSold, BigDecimal bookedSalesExGst) {}
    public record Report(LocalDate from, LocalDate to, String timezone, String currency, GroupBy groupBy,
                         Totals totals, List<Period> trend, List<Product> topProducts) {}
}
