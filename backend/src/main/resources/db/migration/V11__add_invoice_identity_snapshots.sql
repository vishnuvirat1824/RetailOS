ALTER TABLE invoices
    ADD COLUMN seller_name_snapshot VARCHAR(200) NULL,
    ADD COLUMN seller_address_snapshot VARCHAR(1000) NULL,
    ADD COLUMN currency_snapshot CHAR(3) NULL,
    ADD COLUMN timezone_snapshot VARCHAR(50) NULL,
    ADD COLUMN supply_state_snapshot VARCHAR(100) NULL;
