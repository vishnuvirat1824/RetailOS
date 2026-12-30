CREATE TABLE store_settings (
    id BIGINT NOT NULL AUTO_INCREMENT,
    store_code VARCHAR(50) NOT NULL,
    store_name VARCHAR(150) NOT NULL,
    legal_name VARCHAR(200) NULL,
    gstin VARCHAR(15) NULL,
    phone VARCHAR(20) NULL,
    email VARCHAR(254) NULL,
    address_line_1 VARCHAR(255) NULL,
    address_line_2 VARCHAR(255) NULL,
    city VARCHAR(100) NULL,
    state_name VARCHAR(100) NULL,
    postal_code VARCHAR(12) NULL,
    country_code CHAR(2) NOT NULL DEFAULT 'IN',
    currency_code CHAR(3) NOT NULL DEFAULT 'INR',
    timezone VARCHAR(50) NOT NULL DEFAULT 'Asia/Kolkata',
    low_stock_threshold INT NOT NULL DEFAULT 10,
    tax_inclusive BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_store_settings PRIMARY KEY (id),
    CONSTRAINT uk_store_settings_store_code UNIQUE (store_code),
    CONSTRAINT uk_store_settings_gstin UNIQUE (gstin),
    CONSTRAINT chk_store_settings_low_stock_threshold
        CHECK (low_stock_threshold >= 0)
) ENGINE = InnoDB
  DEFAULT CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci;

INSERT INTO store_settings (
    store_code,
    store_name,
    country_code,
    currency_code,
    timezone,
    low_stock_threshold
) VALUES (
    'MAIN',
    'RetailOS Demo Store',
    'IN',
    'INR',
    'Asia/Kolkata',
    10
);

