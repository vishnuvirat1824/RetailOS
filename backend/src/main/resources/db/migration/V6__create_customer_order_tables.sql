CREATE TABLE customers (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    customer_code VARCHAR(50) NOT NULL,
    customer_name VARCHAR(180) NOT NULL,
    phone VARCHAR(20) NULL,
    email VARCHAR(254) NULL,
    gstin VARCHAR(15) NULL,
    loyalty_points BIGINT NOT NULL DEFAULT 0,
    lifetime_spend DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    address_line_1 VARCHAR(255) NULL,
    address_line_2 VARCHAR(255) NULL,
    city VARCHAR(100) NULL,
    state_name VARCHAR(100) NULL,
    postal_code VARCHAR(12) NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_customers PRIMARY KEY (id),
    CONSTRAINT fk_customers_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_customers_store_code UNIQUE (store_id, customer_code),
    CONSTRAINT uk_customers_store_phone UNIQUE (store_id, phone),
    CONSTRAINT uk_customers_store_email UNIQUE (store_id, email),
    CONSTRAINT chk_customers_loyalty CHECK (loyalty_points >= 0),
    CONSTRAINT chk_customers_spend CHECK (lifetime_spend >= 0)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_customers_store_name
    ON customers (store_id, customer_name);
CREATE INDEX idx_customers_store_active
    ON customers (store_id, active);

CREATE TABLE orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    customer_id BIGINT NULL,
    order_number VARCHAR(50) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    order_type VARCHAR(20) NOT NULL DEFAULT 'POS',
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_PAYMENT',
    order_date TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    subtotal DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    discount_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    taxable_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    cgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    sgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    igst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    total_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    paid_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    refunded_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    notes VARCHAR(1000) NULL,
    created_by BIGINT NOT NULL,
    cancelled_by BIGINT NULL,
    cancelled_at TIMESTAMP(6) NULL,
    cancellation_reason VARCHAR(500) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT fk_orders_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_orders_customer
        FOREIGN KEY (customer_id) REFERENCES customers (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_orders_created_by
        FOREIGN KEY (created_by) REFERENCES users (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_orders_cancelled_by
        FOREIGN KEY (cancelled_by) REFERENCES users (id)
        ON DELETE SET NULL,
    CONSTRAINT uk_orders_store_number UNIQUE (store_id, order_number),
    CONSTRAINT uk_orders_store_idempotency UNIQUE (store_id, idempotency_key),
    CONSTRAINT chk_orders_type CHECK (order_type IN ('POS', 'ONLINE')),
    CONSTRAINT chk_orders_status
        CHECK (status IN (
            'PENDING_PAYMENT',
            'PAID',
            'COMPLETED',
            'CANCELLED',
            'PARTIALLY_REFUNDED',
            'REFUNDED'
        )),
    CONSTRAINT chk_orders_amounts
        CHECK (
            subtotal >= 0
            AND discount_amount >= 0
            AND discount_amount <= subtotal
            AND taxable_amount >= 0
            AND cgst_amount >= 0
            AND sgst_amount >= 0
            AND igst_amount >= 0
            AND total_amount >= 0
            AND paid_amount >= 0
            AND paid_amount <= total_amount
            AND refunded_amount >= 0
            AND refunded_amount <= paid_amount
        ),
    CONSTRAINT chk_orders_cancellation
        CHECK (
            status <> 'CANCELLED'
            OR (cancelled_at IS NOT NULL AND cancellation_reason IS NOT NULL)
        )
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_orders_store_status_date
    ON orders (store_id, status, order_date);
CREATE INDEX idx_orders_customer_date
    ON orders (customer_id, order_date);
CREATE INDEX idx_orders_created_by_date
    ON orders (created_by, order_date);

CREATE TABLE order_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    sku_snapshot VARCHAR(64) NOT NULL,
    product_name_snapshot VARCHAR(180) NOT NULL,
    hsn_code_snapshot VARCHAR(20) NULL,
    quantity DECIMAL(19, 3) NOT NULL,
    unit_price DECIMAL(19, 4) NOT NULL,
    mrp DECIMAL(19, 4) NOT NULL,
    discount_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    taxable_amount DECIMAL(19, 4) NOT NULL,
    gst_rate DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
    cgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    sgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    igst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    line_total DECIMAL(19, 4) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_order_items PRIMARY KEY (id),
    CONSTRAINT fk_order_items_order
        FOREIGN KEY (order_id) REFERENCES orders (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_order_items_product
        FOREIGN KEY (product_id) REFERENCES products (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_order_items_product UNIQUE (order_id, product_id),
    CONSTRAINT chk_order_items_quantity CHECK (quantity > 0),
    CONSTRAINT chk_order_items_amounts
        CHECK (
            unit_price >= 0
            AND mrp >= 0
            AND unit_price <= mrp
            AND discount_amount >= 0
            AND taxable_amount >= 0
            AND gst_rate >= 0
            AND gst_rate <= 100
            AND cgst_amount >= 0
            AND sgst_amount >= 0
            AND igst_amount >= 0
            AND line_total >= 0
        )
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_order_items_product
    ON order_items (product_id);

