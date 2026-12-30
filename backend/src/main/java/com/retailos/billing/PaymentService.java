package com.retailos.billing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.retailos.notification.NotificationService;
import com.retailos.notification.NotificationService.Type;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.retailos.billing.PaymentModels.*;

@Service
class PaymentService {
    private static final String PAYMENT_SELECT = "SELECT *, UNIX_TIMESTAMP(paid_at) AS paid_epoch";
    private static final String REFUND_SELECT = "SELECT *, UNIX_TIMESTAMP(processed_at) AS processed_epoch FROM refunds";
    private static final RowMapper<Payment> PAYMENT = (rs, row) -> new Payment(rs.getLong("id"),
        rs.getLong("order_id"), rs.getString("payment_number"), rs.getString("payment_method"), rs.getString("status"),
        rs.getBigDecimal("amount"), rs.getObject("processed_by", Long.class), time(rs.getBigDecimal("paid_epoch")));
    private static final RowMapper<Refund> REFUND = (rs, row) -> new Refund(rs.getLong("id"), rs.getLong("payment_id"),
        rs.getLong("order_id"), rs.getString("refund_number"), rs.getString("status"), rs.getBigDecimal("amount"),
        rs.getString("reason"), rs.getLong("processed_by"), time(rs.getBigDecimal("processed_epoch")));
    private final JdbcClient jdbc;
    private final NotificationService notifications;

    PaymentService(JdbcClient jdbc, NotificationService notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    @Transactional(readOnly = true)
    public Page list(long store, Long order, int page, int size) {
        String filter = " FROM payments WHERE store_id = :store AND (:orderId IS NULL OR order_id = :orderId)";
        long count = jdbc.sql("SELECT COUNT(*)" + filter).param("store", store).param("orderId", order)
            .query(Long.class).single();
        var items = jdbc.sql(PAYMENT_SELECT + filter + " ORDER BY id DESC LIMIT :size OFFSET :offset")
            .param("store", store).param("orderId", order).param("size", size).param("offset", (long) page * size)
            .query(PAYMENT).list();
        return new Page(items, page, size, count);
    }

    @Transactional(readOnly = true)
    public Details details(long store, long id) {
        Payment payment = payment(store, id, false);
        var refunds = jdbc.sql(REFUND_SELECT + " WHERE store_id = ? AND payment_id = ? ORDER BY id DESC")
            .params(store, id).query(REFUND).list();
        BigDecimal refunded = sum(refunds);
        BigDecimal remaining = eligible(payment) ? payment.amount().subtract(refunded) : BigDecimal.ZERO;
        return new Details(payment, refunds, refunded, remaining);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RefundResult refund(long store, long actor, long id, String key, RefundInput input) {
        var active = jdbc.sql("SELECT id FROM store_settings WHERE id = ? AND active FOR SHARE")
            .param(store).query(Long.class).optional();
        if (active.isEmpty() || jdbc.sql("""
            SELECT id FROM users WHERE store_id = ? AND id = ? AND status = 'ACTIVE' FOR SHARE
            """).params(store, actor).query(Long.class).optional().isEmpty()) {
            throw error(HttpStatus.FORBIDDEN, "Active employee required");
        }
        long orderId = payment(store, id, false).orderId();
        var order = jdbc.sql("""
            SELECT status, paid_amount, refunded_amount, created_by FROM orders WHERE store_id = ? AND id = ? FOR UPDATE
            """).params(store, orderId).query((rs, row) -> new OrderState(rs.getString(1), rs.getBigDecimal(2),
                rs.getBigDecimal(3), rs.getLong(4))).optional().orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Order not found"));
        Payment payment = payment(store, id, true);
        String reference = "MOCK-" + id + "-" + key;
        String reason = input.reason().strip();
        var previous = jdbc.sql(REFUND_SELECT + " WHERE store_id = ? AND payment_id = ? AND transaction_reference = ?")
            .params(store, id, reference).query(REFUND).optional();
        if (previous.isPresent()) {
            Refund refund = previous.get();
            if (refund.amount().compareTo(input.amount()) != 0 || !reason.equals(refund.reason())) {
                throw error(HttpStatus.CONFLICT, "Refund key was already used with different details");
            }
            return new RefundResult(refund, true);
        }
        if (!eligible(payment) || !List.of("PAID", "COMPLETED", "PARTIALLY_REFUNDED").contains(order.status())) {
            throw error(HttpStatus.CONFLICT, "Payment cannot be refunded");
        }
        BigDecimal previousTotal = jdbc.sql("""
            SELECT COALESCE(SUM(amount), 0) FROM refunds
            WHERE store_id = ? AND payment_id = ? AND status = 'SUCCESS'
            """).params(store, id).query(BigDecimal.class).single();
        BigDecimal paymentTotal = previousTotal.add(input.amount());
        BigDecimal orderTotal = order.refunded().add(input.amount());
        if (paymentTotal.compareTo(payment.amount()) > 0 || orderTotal.compareTo(order.paid()) > 0) {
            throw error(HttpStatus.CONFLICT, "Refund exceeds the remaining paid balance");
        }
        jdbc.sql("""
            INSERT INTO refunds (store_id, order_id, payment_id, refund_number, status, amount,
                reason, transaction_reference, processed_by, processed_at)
            VALUES (?, ?, ?, ?, 'SUCCESS', ?, ?, ?, ?, CURRENT_TIMESTAMP(6))
            """).params(store, orderId, id, "REF-" + UUID.randomUUID(), input.amount(), reason, reference, actor).update();
        jdbc.sql("UPDATE payments SET status = ? WHERE store_id = ? AND id = ?")
            .params(refundStatus(paymentTotal, payment.amount()), store, id).update();
        jdbc.sql("UPDATE orders SET status = ?, refunded_amount = ?, version = version + 1 WHERE store_id = ? AND id = ?")
            .params(refundStatus(orderTotal, order.paid()), orderTotal, store, orderId).update();
        notifications.publish(store, order.creator(), Type.PAYMENT, "Refund recorded", "Mock refund recorded.", "ORDER", orderId);
        return new RefundResult(jdbc.sql(REFUND_SELECT + " WHERE store_id = ? AND transaction_reference = ?")
            .params(store, reference).query(REFUND).single(), false);
    }

    private Payment payment(long store, long id, boolean lock) {
        String sql = PAYMENT_SELECT + " FROM payments WHERE store_id = ? AND id = ?";
        return jdbc.sql(lock ? sql + " FOR UPDATE" : sql).params(store, id).query(PAYMENT).optional()
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Payment not found"));
    }

    private static boolean eligible(Payment payment) {
        return "MOCK".equals(payment.method()) && List.of("SUCCESS", "PARTIALLY_REFUNDED").contains(payment.status());
    }

    private static BigDecimal sum(List<Refund> refunds) {
        return refunds.stream().filter(refund -> "SUCCESS".equals(refund.status())).map(Refund::amount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String refundStatus(BigDecimal refunded, BigDecimal paid) {
        return refunded.compareTo(paid) == 0 ? "REFUNDED" : "PARTIALLY_REFUNDED";
    }

    private static Instant time(BigDecimal epoch) {
        if (epoch == null) return null;
        long seconds = epoch.longValue();
        return Instant.ofEpochSecond(seconds, epoch.subtract(BigDecimal.valueOf(seconds)).movePointRight(9).longValueExact());
    }

    private static ResponseStatusException error(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }

    private record OrderState(String status, BigDecimal paid, BigDecimal refunded, long creator) {}
}
