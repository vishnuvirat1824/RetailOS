CREATE TABLE notification_delivery_locks (
    store_id BIGINT NOT NULL PRIMARY KEY,
    CONSTRAINT fk_notification_delivery_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id) ON DELETE CASCADE
) ENGINE = InnoDB;

CREATE TABLE notification_reads (
    notification_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    read_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (notification_id, user_id),
    CONSTRAINT fk_notification_read_notice
        FOREIGN KEY (notification_id) REFERENCES notifications (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_read_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB;

CREATE INDEX idx_notifications_store_stream ON notifications (store_id, id);
