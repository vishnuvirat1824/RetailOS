package com.retailos.assistant;

import com.retailos.analytics.AnalyticsModels.GroupBy;
import com.retailos.analytics.AnalyticsService;
import com.retailos.inventory.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.assistant.AssistantModels.*;

@Service
class AssistantFacts {
    private final AnalyticsService analytics;
    private final InventoryService inventory;
    private final JdbcClient jdbc;

    AssistantFacts(AnalyticsService analytics, InventoryService inventory, JdbcClient jdbc) {
        this.analytics = analytics;
        this.inventory = inventory;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Facts read(long store, long actor, Request request) {
        boolean active = jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM users u JOIN store_settings s ON s.id = u.store_id
                WHERE u.store_id = ? AND u.id = ? AND u.status = 'ACTIVE' AND s.active)
            """).params(store, actor).query(Boolean.class).single();
        if (!active) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active store employee required");
        }
        if (request.topic() == Topic.INVENTORY_INSIGHTS && (request.from() != null || request.to() != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Inventory insights describe current stock. Omit dates.");
        }
        var sales = request.topic() == Topic.INVENTORY_INSIGHTS ? null
            : analytics.report(store, request.from(), request.to(), GroupBy.MONTH, 5);
        Inventory stock = null;
        if (request.topic() != Topic.SALES_SUMMARY) {
            var low = inventory.stocks(store, true, 0, 5);
            stock = new Inventory(inventory.stocks(store, false, 0, 1).total(), low.total(),
                low.items().stream().map(item -> new StockItem(item.sku(), item.productName(),
                    item.availableQuantity(), item.reorderLevel())).toList());
        }
        return new Facts(sales, stock);
    }
}
