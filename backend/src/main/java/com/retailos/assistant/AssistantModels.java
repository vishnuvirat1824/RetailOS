package com.retailos.assistant;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.retailos.analytics.AnalyticsModels;
import jakarta.validation.constraints.NotNull;

public final class AssistantModels {
    private AssistantModels() {}

    public enum Topic {
        SALES_SUMMARY, INVENTORY_INSIGHTS, BUSINESS_OVERVIEW
    }

    public enum Source { GEMINI, LOCAL }
    public enum ProviderStatus { AVAILABLE, NOT_CONFIGURED, BUSY, UNAVAILABLE }
    public record Request(@NotNull Topic topic, LocalDate from, LocalDate to) {}
    public record StockItem(String sku, String name, BigDecimal available, BigDecimal reorderLevel) {}
    public record Inventory(long trackedProducts, long lowStockProducts, List<StockItem> lowStockExamples) {}
    public record Facts(AnalyticsModels.Report sales, Inventory inventory) {}
    public record Response(Topic topic, Source source, ProviderStatus providerStatus, String narrative, Facts facts) {}
}
