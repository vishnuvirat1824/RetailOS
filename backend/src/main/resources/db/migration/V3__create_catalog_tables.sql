CREATE TABLE categories (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    parent_id BIGINT NULL,
    category_code VARCHAR(50) NOT NULL,
    category_name VARCHAR(120) NOT NULL,
    description VARCHAR(500) NULL,
    display_order INT NOT NULL DEFAULT 0,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_categories PRIMARY KEY (id),
    CONSTRAINT fk_categories_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_categories_parent
        FOREIGN KEY (parent_id) REFERENCES categories (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_categories_store_code UNIQUE (store_id, category_code),
    CONSTRAINT uk_categories_store_name UNIQUE (store_id, category_name),
    CONSTRAINT chk_categories_display_order CHECK (display_order >= 0)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_categories_store_active
    ON categories (store_id, active, display_order);
CREATE INDEX idx_categories_parent
    ON categories (parent_id);

CREATE TABLE products (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    sku VARCHAR(64) NOT NULL,
    barcode VARCHAR(64) NULL,
    product_name VARCHAR(180) NOT NULL,
    description VARCHAR(1000) NULL,
    brand VARCHAR(120) NULL,
    unit_of_measure VARCHAR(20) NOT NULL DEFAULT 'PCS',
    hsn_code VARCHAR(20) NULL,
    purchase_price DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    selling_price DECIMAL(19, 4) NOT NULL,
    mrp DECIMAL(19, 4) NOT NULL,
    gst_rate DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
    track_inventory BOOLEAN NOT NULL DEFAULT TRUE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT fk_products_store
        FOREIGN KEY (store_id) REFERENCES store_settings (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_products_category
        FOREIGN KEY (category_id) REFERENCES categories (id)
        ON DELETE RESTRICT,
    CONSTRAINT uk_products_store_sku UNIQUE (store_id, sku),
    CONSTRAINT uk_products_store_barcode UNIQUE (store_id, barcode),
    CONSTRAINT chk_products_purchase_price CHECK (purchase_price >= 0),
    CONSTRAINT chk_products_selling_price CHECK (selling_price >= 0),
    CONSTRAINT chk_products_mrp CHECK (mrp >= 0 AND selling_price <= mrp),
    CONSTRAINT chk_products_gst_rate
        CHECK (gst_rate >= 0 AND gst_rate <= 100)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_products_store_category_active
    ON products (store_id, category_id, active);
CREATE INDEX idx_products_store_name
    ON products (store_id, product_name);
CREATE INDEX idx_products_hsn
    ON products (hsn_code);

