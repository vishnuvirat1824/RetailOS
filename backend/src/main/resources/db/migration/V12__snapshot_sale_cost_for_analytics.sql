ALTER TABLE order_items ADD COLUMN unit_cost_snapshot DECIMAL(19, 4) NULL;
CREATE INDEX idx_orders_store_reporting_date ON orders (store_id, order_date);
