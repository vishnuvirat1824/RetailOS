CREATE TABLE inventory (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    quantity_on_hand DECIMAL(19, 3) NOT NULL DEFAULT 0.000,
    reserved_quantity DECIMAL(19, 3) NOT NULL DEFAULT 0.000,
    available_quantity DECIMAL(19, 3)
        GENERATED ALWAYS AS (quantity_on_hand - reserved_quantity) STORED,
    reorder_level DECIMAL(19, 3) NOT NULL DEFAULT 0.000,
    last_stock_update_at TIMESTAMP(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_inventory PRIMARY KEY (id),
    CONSTRAINT fk_inventory_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_inventory_product
        FOREIGN KEY (product_id) REFERENCES products (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_inventory_store_product UNIQUE (store_id, product_id),
    CONSTRAINT chk_inventory_on_hand CHECK (quantity_on_hand >= 0),
    CONSTRAINT chk_inventory_reserved
        CHECK (reserved_quantity >= 0 AND reserved_quantity <= quantity_on_hand),
    CONSTRAINT chk_inventory_reorder_level CHECK (reorder_level >= 0)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_inventory_low_stock
    ON inventory (store_id, available_quantity, reorder_level);

CREATE TABLE stock_movements (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    inventory_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    movement_type VARCHAR(30) NOT NULL,
    reference_type VARCHAR(30) NULL,
    reference_id BIGINT NULL,
    quantity_change DECIMAL(19, 3) NOT NULL,
    quantity_before DECIMAL(19, 3) NOT NULL,
    quantity_after DECIMAL(19, 3) NOT NULL,
    reason VARCHAR(500) NULL,
    performed_by BIGINT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_stock_movements PRIMARY KEY (id),
    CONSTRAINT fk_stock_movements_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_stock_movements_inventory
        FOREIGN KEY (inventory_id) REFERENCES inventory (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_stock_movements_product
        FOREIGN KEY (product_id) REFERENCES products (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_stock_movements_user
        FOREIGN KEY (performed_by) REFERENCES users (id)
        ON DELETE SET NULL,
    CONSTRAINT chk_stock_movements_type
        CHECK (movement_type IN (
            'PURCHASE_RECEIPT',
            'SALE',
            'SALE_CANCELLATION',
            'ADJUSTMENT_IN',
            'ADJUSTMENT_OUT',
            'RETURN_IN',
            'DAMAGE_OUT'
        )),
    CONSTRAINT chk_stock_movements_nonzero CHECK (quantity_change <> 0),
    CONSTRAINT chk_stock_movements_balances
        CHECK (
            quantity_before >= 0
            AND quantity_after >= 0
            AND quantity_after = quantity_before + quantity_change
        )
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_stock_movements_product_time
    ON stock_movements (store_id, product_id, occurred_at);
CREATE INDEX idx_stock_movements_reference
    ON stock_movements (reference_type, reference_id);

