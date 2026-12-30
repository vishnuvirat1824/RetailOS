CREATE TABLE notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    user_id BIGINT NULL,
    notification_type VARCHAR(30) NOT NULL,
    title VARCHAR(180) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    reference_type VARCHAR(30) NULL,
    reference_id BIGINT NULL,
    read_at TIMESTAMP(6) NULL,
    expires_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT fk_notifications_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_notifications_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE,
    CONSTRAINT chk_notifications_type
        CHECK (notification_type IN (
            'LOW_STOCK',
            'ORDER',
            'PAYMENT',
            'PURCHASE',
            'SYSTEM'
        )),
    CONSTRAINT chk_notifications_expiry
        CHECK (expires_at IS NULL OR expires_at > created_at)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_notifications_user_unread
    ON notifications (user_id, read_at, created_at);
CREATE INDEX idx_notifications_store_type
    ON notifications (store_id, notification_type, created_at);
CREATE INDEX idx_notifications_reference
    ON notifications (reference_type, reference_id);

CREATE TABLE audit_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NULL,
    user_id BIGINT NULL,
    action VARCHAR(50) NOT NULL,
    entity_type VARCHAR(80) NOT NULL,
    entity_id VARCHAR(100) NULL,
    old_values JSON NULL,
    new_values JSON NULL,
    ip_address VARCHAR(45) NULL,
    user_agent VARCHAR(500) NULL,
    correlation_id VARCHAR(64) NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_audit_logs PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE SET NULL,
    CONSTRAINT fk_audit_logs_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE SET NULL
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_audit_logs_store_time
    ON audit_logs (store_id, occurred_at);
CREATE INDEX idx_audit_logs_user_time
    ON audit_logs (user_id, occurred_at);
CREATE INDEX idx_audit_logs_entity
    ON audit_logs (entity_type, entity_id, occurred_at);
CREATE INDEX idx_audit_logs_correlation
    ON audit_logs (correlation_id);

