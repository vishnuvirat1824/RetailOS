CREATE TABLE payments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    payment_number VARCHAR(50) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    amount DECIMAL(19, 4) NOT NULL,
    transaction_reference VARCHAR(150) NULL,
    gateway_response JSON NULL,
    failure_reason VARCHAR(500) NULL,
    processed_by BIGINT NOT NULL,
    paid_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT fk_payments_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_payments_order
        FOREIGN KEY (order_id) REFERENCES orders (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_payments_processed_by
        FOREIGN KEY (processed_by) REFERENCES users (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_payments_store_number UNIQUE (store_id, payment_number),
    CONSTRAINT uk_payments_transaction_ref UNIQUE (transaction_reference),
    CONSTRAINT chk_payments_method
        CHECK (payment_method IN ('CASH', 'CARD', 'UPI', 'MOCK')),
    CONSTRAINT chk_payments_status
        CHECK (status IN (
            'PENDING',
            'SUCCESS',
            'FAILED',
            'PARTIALLY_REFUNDED',
            'REFUNDED'
        )),
    CONSTRAINT chk_payments_amount CHECK (amount > 0),
    CONSTRAINT chk_payments_success_time
        CHECK (status <> 'SUCCESS' OR paid_at IS NOT NULL)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_payments_order_status
    ON payments (order_id, status);
CREATE INDEX idx_payments_store_paid_at
    ON payments (store_id, paid_at);

CREATE TABLE refunds (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    payment_id BIGINT NOT NULL,
    refund_number VARCHAR(50) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    amount DECIMAL(19, 4) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    transaction_reference VARCHAR(150) NULL,
    processed_by BIGINT NOT NULL,
    processed_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_refunds PRIMARY KEY (id),
    CONSTRAINT fk_refunds_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_refunds_order
        FOREIGN KEY (order_id) REFERENCES orders (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_refunds_payment
        FOREIGN KEY (payment_id) REFERENCES payments (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_refunds_processed_by
        FOREIGN KEY (processed_by) REFERENCES users (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_refunds_store_number UNIQUE (store_id, refund_number),
    CONSTRAINT uk_refunds_transaction_ref UNIQUE (transaction_reference),
    CONSTRAINT chk_refunds_status
        CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED')),
    CONSTRAINT chk_refunds_amount CHECK (amount > 0),
    CONSTRAINT chk_refunds_success_time
        CHECK (status <> 'SUCCESS' OR processed_at IS NOT NULL)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_refunds_order_status
    ON refunds (order_id, status);
CREATE INDEX idx_refunds_payment
    ON refunds (payment_id);

CREATE TABLE invoices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    invoice_number VARCHAR(50) NOT NULL,
    invoice_date TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    store_gstin_snapshot VARCHAR(15) NULL,
    customer_name_snapshot VARCHAR(180) NULL,
    customer_gstin_snapshot VARCHAR(15) NULL,
    billing_address_snapshot VARCHAR(1000) NULL,
    subtotal DECIMAL(19, 4) NOT NULL,
    discount_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    taxable_amount DECIMAL(19, 4) NOT NULL,
    cgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    sgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    igst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    total_amount DECIMAL(19, 4) NOT NULL,
    pdf_path VARCHAR(500) NULL,
    generated_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_invoices PRIMARY KEY (id),
    CONSTRAINT fk_invoices_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_invoices_order
        FOREIGN KEY (order_id) REFERENCES orders (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_invoices_order UNIQUE (order_id),
    CONSTRAINT uk_invoices_store_number UNIQUE (store_id, invoice_number),
    CONSTRAINT chk_invoices_amounts
        CHECK (
            subtotal >= 0
            AND discount_amount >= 0
            AND discount_amount <= subtotal
            AND taxable_amount >= 0
            AND cgst_amount >= 0
            AND sgst_amount >= 0
            AND igst_amount >= 0
            AND total_amount >= 0
        )
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_invoices_store_date
    ON invoices (store_id, invoice_date);

