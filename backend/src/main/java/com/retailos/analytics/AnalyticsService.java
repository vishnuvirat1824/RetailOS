package com.retailos.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.analytics.AnalyticsModels.*;

@Service
public class AnalyticsService {
    private static final String FILTER = """
        FROM orders o WHERE o.store_id = :store
            AND o.order_date >= FROM_UNIXTIME(:start) AND o.order_date < FROM_UNIXTIME(:end)
            AND o.status IN ('PAID','COMPLETED','PARTIALLY_REFUNDED','REFUNDED')
        """;
    private static final BigDecimal ZERO = new BigDecimal("0.0000");
    private final JdbcClient jdbc;
    private final Clock clock;

    AnalyticsService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(long store, LocalDate from, LocalDate to, GroupBy grouping, int limit) {
        Store settings = jdbc.sql("SELECT timezone, currency_code FROM store_settings WHERE id = ? AND active")
            .param(store).query((rs, row) -> new Store(rs.getString(1), rs.getString(2))).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Store unavailable"));
        ZoneId zone;
        try {
            zone = ZoneId.of(settings.zone());
        } catch (DateTimeException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Store timezone is invalid");
        }
        if (from == null && to == null) {
            to = LocalDate.now(clock.withZone(zone));
            from = to.minusDays(29);
        }
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) > 365
            || from.isBefore(LocalDate.of(1971, 1, 1)) || to.isAfter(LocalDate.of(2038, 1, 17))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid inclusive date range of at most 366 days");
        }
        long start = from.atStartOfDay(zone).toEpochSecond();
        long end = to.plusDays(1).atStartOfDay(zone).toEpochSecond();
        var trend = new LinkedHashMap<LocalDate, Accumulator>();
        for (LocalDate day = period(from, grouping); !day.isAfter(to); day = next(day, grouping)) {
            trend.put(day, new Accumulator());
        }
        var total = new Accumulator();
        try (var sales = bounds("""
            SELECT UNIX_TIMESTAMP(o.order_date), o.paid_amount, o.refunded_amount, o.taxable_amount, o.total_amount,
                (SELECT CASE WHEN COUNT(*) > 0 AND COUNT(*) = COUNT(i.unit_cost_snapshot)
                    THEN SUM(ROUND(i.unit_cost_snapshot * i.quantity, 4)) END
                    FROM order_items i WHERE i.order_id = o.id) AS cost
            """ + FILTER, store, start, end).query((rs, row) -> new Sale(rs.getLong(1), rs.getBigDecimal(2),
                rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6))).stream()) {
            sales.forEach(sale -> {
                LocalDate day = Instant.ofEpochSecond(sale.epoch()).atZone(zone).toLocalDate();
                BigDecimal refundExGst = sale.total().signum() == 0 ? ZERO
                    : sale.refunded().multiply(sale.taxable()).divide(sale.total(), 4, RoundingMode.HALF_UP);
                BigDecimal net = sale.taxable().subtract(refundExGst);
                total.add(sale, net);
                trend.get(period(day, grouping)).add(sale, net);
            });
        }
        var products = bounds("""
            WITH scoped AS (SELECT o.id, o.order_date
            """ + FILTER + """
            ), ranked AS (
                SELECT i.product_id, i.sku_snapshot, i.product_name_snapshot,
                    SUM(i.quantity) OVER (PARTITION BY i.product_id) AS units,
                    SUM(i.taxable_amount) OVER (PARTITION BY i.product_id) AS booked,
                    ROW_NUMBER() OVER (PARTITION BY i.product_id ORDER BY s.order_date DESC, s.id DESC) AS recency
                FROM scoped s JOIN order_items i ON i.order_id = s.id
            )
            SELECT product_id, sku_snapshot, product_name_snapshot, units, booked
            FROM ranked WHERE recency = 1 ORDER BY units DESC, booked DESC, product_id LIMIT :limit
            """, store, start, end).param("limit", limit).query((rs, row) -> new Product(rs.getLong(1),
                rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5))).list();
        return new Report(from, to, settings.zone(), settings.currency(), grouping, total.result(),
            trend.entrySet().stream().map(entry -> new Period(entry.getKey(), entry.getValue().result())).toList(), products);
    }

    private JdbcClient.StatementSpec bounds(String query, long store, long start, long end) {
        return jdbc.sql(query).param("store", store).param("start", start).param("end", end);
    }

    private static LocalDate period(LocalDate day, GroupBy group) {
        return group == GroupBy.DAY ? day : day.withDayOfMonth(1);
    }

    private static LocalDate next(LocalDate day, GroupBy group) {
        return group == GroupBy.DAY ? day.plusDays(1) : day.plusMonths(1);
    }

    private record Store(String zone, String currency) {}
    private record Sale(long epoch, BigDecimal paid, BigDecimal refunded, BigDecimal taxable, BigDecimal total, BigDecimal cost) {}

    private static final class Accumulator {
        private long orders;
        private long withoutCost;
        private BigDecimal paid = ZERO;
        private BigDecimal refunded = ZERO;
        private BigDecimal revenue = ZERO;
        private BigDecimal cost = ZERO;

        void add(Sale sale, BigDecimal net) {
            orders++;
            paid = paid.add(sale.paid());
            refunded = refunded.add(sale.refunded());
            revenue = revenue.add(net);
            if (sale.cost() == null) {
                withoutCost++;
            } else {
                cost = cost.add(sale.cost());
            }
        }

        Totals result() {
            return new Totals(orders, paid, refunded, paid.subtract(refunded), revenue,
                withoutCost == 0 ? cost : null, withoutCost == 0 ? revenue.subtract(cost) : null, withoutCost);
        }
    }
}
