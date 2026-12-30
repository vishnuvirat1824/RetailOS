package com.retailos.notification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NotificationService {
    private static final String VISIBLE = """
        FROM notifications n
        LEFT JOIN notification_reads r ON r.notification_id = n.id AND r.user_id = :user
        WHERE n.store_id = :store AND (:management OR n.user_id = :user)
          AND (n.expires_at IS NULL OR n.expires_at > CURRENT_TIMESTAMP(6))
        """;
    private static final String SELECT = """
        SELECT n.id, n.notification_type, n.title, n.message, n.reference_type, n.reference_id,
            UNIX_TIMESTAMP(n.created_at) AS created_epoch, UNIX_TIMESTAMP(r.read_at) AS read_epoch
        """;
    private static final RowMapper<Notice> NOTICE = (rs, row) -> new Notice(rs.getLong("id"),
        Type.valueOf(rs.getString("notification_type")), rs.getString("title"), rs.getString("message"),
        rs.getString("reference_type"), rs.getObject("reference_id", Long.class),
        timestamp(rs.getBigDecimal("created_epoch")), timestamp(rs.getBigDecimal("read_epoch")));
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher publisher;

    public enum Type { LOW_STOCK, ORDER, PAYMENT, PURCHASE, SYSTEM }
    public record Notice(long id, Type type, String title, String message, String referenceType,
                         Long referenceId, Instant createdAt, Instant readAt) {}
    public record Page(List<Notice> items, int page, int size, long total, long unread) {}
    record Viewer(long store, long user, boolean management) {}
    record Pending(long store, Long recipient, Type type, String title, String message, String referenceType,
                   long referenceId) {}

    NotificationService(JdbcClient jdbc, ApplicationEventPublisher publisher) {
        this.jdbc = jdbc;
        this.publisher = publisher;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(long store, Long recipient, Type type, String title, String message, String referenceType,
                        long referenceId) {
        publisher.publishEvent(new Pending(store, recipient, type, title, message, referenceType, referenceId));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void persist(Pending event) {
        // Lock after domain writes, so notification IDs for this store become visible in commit order.
        jdbc.sql("""
            INSERT INTO notification_delivery_locks (store_id) VALUES (?)
            ON DUPLICATE KEY UPDATE store_id = store_id
            """).param(event.store()).update();
        jdbc.sql("""
            INSERT INTO notifications (store_id, user_id, notification_type, title, message, reference_type, reference_id)
            VALUES (:store, :recipient, :type, :title, :message, :referenceType, :referenceId)
            """).param("store", event.store()).param("recipient", event.recipient()).param("type", event.type().name())
            .param("title", event.title()).param("message", event.message()).param("referenceType", event.referenceType())
            .param("referenceId", event.referenceId()).update();
    }

    @Transactional(readOnly = true)
    public Page list(Viewer viewer, Type type, boolean unreadOnly, int page, int size) {
        requireActive(viewer);
        String filter = VISIBLE + " AND (:type IS NULL OR n.notification_type = :type)";
        String requested = filter + (unreadOnly ? " AND r.read_at IS NULL" : "");
        long count = visible("SELECT COUNT(*) " + requested, viewer).param("type", typeName(type)).query(Long.class).single();
        long unread = visible("SELECT COUNT(*) " + filter + " AND r.read_at IS NULL", viewer)
            .param("type", typeName(type)).query(Long.class).single();
        List<Notice> items = visible(SELECT + requested + " ORDER BY n.id DESC LIMIT :size OFFSET :offset", viewer)
            .param("type", typeName(type)).param("size", size).param("offset", (long) page * size).query(NOTICE).list();
        return new Page(items, page, size, count, unread);
    }

    @Transactional
    public void markRead(Viewer viewer, long id) {
        requireActive(viewer);
        if (visible("SELECT n.id " + VISIBLE + " AND n.id = :id", viewer).param("id", id)
            .query(Long.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        }
        jdbc.sql("""
            INSERT INTO notification_reads (notification_id, user_id) VALUES (?, ?)
            ON DUPLICATE KEY UPDATE read_at = read_at
            """).params(id, viewer.user()).update();
    }

    long latest(Viewer viewer) {
        return visible("SELECT COALESCE(MAX(n.id), 0) " + VISIBLE, viewer).query(Long.class).single();
    }

    List<Notice> after(Viewer viewer, long id) {
        return visible(SELECT + VISIBLE + " AND n.id > :id ORDER BY n.id LIMIT 50", viewer)
            .param("id", id).query(NOTICE).list();
    }

    void requireActive(Viewer viewer) {
        boolean active = jdbc.sql("""
            SELECT EXISTS(SELECT 1 FROM users u JOIN store_settings s ON s.id = u.store_id
                WHERE u.store_id = ? AND u.id = ? AND u.status = 'ACTIVE' AND s.active)
            """).params(viewer.store(), viewer.user()).query(Boolean.class).single();
        if (!active) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active employee required");
        }
    }

    private JdbcClient.StatementSpec visible(String sql, Viewer viewer) {
        return jdbc.sql(sql).param("store", viewer.store()).param("user", viewer.user()).param("management", viewer.management());
    }

    private static String typeName(Type type) {
        return type == null ? null : type.name();
    }

    private static Instant timestamp(BigDecimal epoch) {
        if (epoch == null) {
            return null;
        }
        long seconds = epoch.longValue();
        return Instant.ofEpochSecond(seconds, epoch.subtract(BigDecimal.valueOf(seconds)).movePointRight(9).longValueExact());
    }
}
