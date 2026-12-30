CREATE TABLE suppliers (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    supplier_code VARCHAR(50) NOT NULL,
    supplier_name VARCHAR(180) NOT NULL,
    gstin VARCHAR(15) NULL,
    contact_person VARCHAR(150) NULL,
    email VARCHAR(254) NULL,
    phone VARCHAR(20) NULL,
    address_line_1 VARCHAR(255) NULL,
    address_line_2 VARCHAR(255) NULL,
    city VARCHAR(100) NULL,
    state_name VARCHAR(100) NULL,
    postal_code VARCHAR(12) NULL,
    payment_terms_days INT NOT NULL DEFAULT 0,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_suppliers PRIMARY KEY (id),
    CONSTRAINT fk_suppliers_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_suppliers_store_code UNIQUE (store_id, supplier_code),
    CONSTRAINT uk_suppliers_store_gstin UNIQUE (store_id, gstin),
    CONSTRAINT chk_suppliers_payment_terms CHECK (payment_terms_days >= 0)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_suppliers_store_name
    ON suppliers (store_id, supplier_name);
CREATE INDEX idx_suppliers_store_active
    ON suppliers (store_id, active);

CREATE TABLE purchases (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    supplier_id BIGINT NOT NULL,
    purchase_number VARCHAR(50) NOT NULL,
    supplier_invoice_number VARCHAR(100) NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    order_date DATE NOT NULL,
    expected_delivery_date DATE NULL,
    received_at TIMESTAMP(6) NULL,
    subtotal DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    discount_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    taxable_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    cgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    sgst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    igst_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    total_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    notes VARCHAR(1000) NULL,
    created_by BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_purchases PRIMARY KEY (id),
    CONSTRAINT fk_purchases_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_purchases_supplier
        FOREIGN KEY (supplier_id) REFERENCES suppliers (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_purchases_created_by
        FOREIGN KEY (created_by) REFERENCES users (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_purchases_store_number UNIQUE (store_id, purchase_number),
    CONSTRAINT uk_purchases_supplier_invoice
        UNIQUE (store_id, supplier_id, supplier_invoice_number),
    CONSTRAINT chk_purchases_status
        CHECK (status IN (
            'DRAFT',
            'ORDERED',
            'PARTIALLY_RECEIVED',
            'RECEIVED',
            'CANCELLED'
        )),
    CONSTRAINT chk_purchases_dates
        CHECK (
            expected_delivery_date IS NULL
            OR expected_delivery_date >= order_date
        ),
    CONSTRAINT chk_purchases_amounts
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

CREATE INDEX idx_purchases_store_status_date
    ON purchases (store_id, status, order_date);
CREATE INDEX idx_purchases_supplier_date
    ON purchases (supplier_id, order_date);

CREATE TABLE purchase_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    purchase_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    quantity_ordered DECIMAL(19, 3) NOT NULL,
    quantity_received DECIMAL(19, 3) NOT NULL DEFAULT 0.000,
    unit_cost DECIMAL(19, 4) NOT NULL,
    discount_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    gst_rate DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
    tax_amount DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    line_total DECIMAL(19, 4) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_purchase_items PRIMARY KEY (id),
    CONSTRAINT fk_purchase_items_purchase
        FOREIGN KEY (purchase_id) REFERENCES purchases (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_purchase_items_product
        FOREIGN KEY (product_id) REFERENCES products (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_purchase_items_product UNIQUE (purchase_id, product_id),
    CONSTRAINT chk_purchase_items_quantities
        CHECK (
            quantity_ordered > 0
            AND quantity_received >= 0
            AND quantity_received <= quantity_ordered
        ),
    CONSTRAINT chk_purchase_items_amounts
        CHECK (
            unit_cost >= 0
            AND discount_amount >= 0
            AND gst_rate >= 0
            AND gst_rate <= 100
            AND tax_amount >= 0
            AND line_total >= 0
        )
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_purchase_items_product
    ON purchase_items (product_id);

