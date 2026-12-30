package com.retailos.assistant;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import static com.retailos.assistant.AssistantModels.*;

@Service
class AssistantService {
    private final AssistantFacts factReader;
    private final GeminiClient gemini;
    private final ObjectMapper json;

    AssistantService(AssistantFacts factReader, GeminiClient gemini, ObjectMapper json) {
        this.factReader = factReader;
        this.gemini = gemini;
        this.json = json;
    }

    Response insights(long store, long actor, Request request) {
        Facts facts = factReader.read(store, actor, request);
        // Provider access occurs after the read-only database transaction completes.
        var result = gemini.explain(providerInput(request.topic(), facts));
        if (result.status() == ProviderStatus.AVAILABLE) {
            return new Response(request.topic(), Source.GEMINI, result.status(), result.narrative(), facts);
        }
        return new Response(request.topic(), Source.LOCAL, result.status(), localSummary(facts), facts);
    }

    String providerInput(Topic topic, Facts facts) {
        // Explicit allow-list: merchandise labels, IDs and all customer/employee data stay local.
        var data = new LinkedHashMap<String, Object>();
        data.put("topic", topic);
        if (facts.sales() != null) {
            var sales = facts.sales();
            data.put("sales", Map.of("from", sales.from(), "to", sales.to(), "currency", sales.currency(),
                "totals", sales.totals(), "groupBy", sales.groupBy(), "trend", sales.trend(),
                "topProductsByUnits", sales.topProducts().stream().map(product -> Map.of(
                    "unitsSold", product.unitsSold(), "bookedSalesExGst", product.bookedSalesExGst())).toList()));
        }
        if (facts.inventory() != null) {
            var inventory = facts.inventory();
            data.put("currentInventory", Map.of("trackedProducts", inventory.trackedProducts(),
                "lowStockProducts", inventory.lowStockProducts(), "lowStockSample", inventory.lowStockExamples().stream()
                    .map(item -> Map.of("available", item.available(), "reorderLevel", item.reorderLevel())).toList()));
        }
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize assistant facts", exception);
        }
    }

    private static String localSummary(Facts facts) {
        var answer = new StringBuilder();
        if (facts.sales() != null) {
            var sales = facts.sales();
            var totals = sales.totals();
            answer.append("From %s through %s, %d orders generated %s %s in net revenue excluding GST."
                .formatted(sales.from(), sales.to(), totals.orders(), sales.currency(),
                    totals.netRevenueExGst().toPlainString()));
            if (totals.estimatedGrossProfit() == null) {
                answer.append(" Estimated gross profit is unavailable for this range because some orders lack saved cost.");
            } else {
                answer.append(" Estimated gross profit was %s %s."
                    .formatted(sales.currency(), totals.estimatedGrossProfit().toPlainString()));
            }
        }
        if (facts.inventory() != null) {
            if (!answer.isEmpty()) {
                answer.append(' ');
            }
            var stock = facts.inventory();
            answer.append("%d of %d tracked products are at or below their reorder levels."
                .formatted(stock.lowStockProducts(), stock.trackedProducts()));
        }
        return answer.toString();
    }
}
