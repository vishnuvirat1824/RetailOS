# RetailOS database schema

## Design principles

- MySQL 8, InnoDB, `utf8mb4`, and `utf8mb4_0900_ai_ci`.
- `BIGINT` surrogate primary keys leave room for growth.
- Money uses `DECIMAL(19,4)`; quantities use `DECIMAL(19,3)`.
- UTC `TIMESTAMP(6)` values preserve event precision.
- Operational tables carry `store_id` for future multi-store support.
- Historical order/invoice values are snapshots and do not change with products.
- Business rows are normally deactivated or state-transitioned, not hard-deleted.
- `version` columns support optimistic locking in later JPA modules.
- Flyway is the only schema owner; Hibernate remains `ddl-auto: validate`.

## Entity relationship diagram

```mermaid
erDiagram
    STORE_SETTINGS ||--o{ USERS : employs
    STORE_SETTINGS ||--o{ CATEGORIES : owns
    STORE_SETTINGS ||--o{ PRODUCTS : owns
    STORE_SETTINGS ||--o{ INVENTORY : stocks
    STORE_SETTINGS ||--o{ SUPPLIERS : contracts
    STORE_SETTINGS ||--o{ PURCHASES : places
    STORE_SETTINGS ||--o{ CUSTOMERS : serves
    STORE_SETTINGS ||--o{ ORDERS : sells
    STORE_SETTINGS ||--o{ PAYMENTS : receives
    STORE_SETTINGS ||--o{ REFUNDS : issues
    STORE_SETTINGS ||--o{ INVOICES : generates
    STORE_SETTINGS ||--o{ NOTIFICATIONS : publishes
    STORE_SETTINGS ||--o{ AUDIT_LOGS : records

    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : grants
    USERS ||--o{ REFRESH_TOKENS : owns
    CATEGORIES ||--o{ CATEGORIES : contains
    CATEGORIES ||--o{ PRODUCTS : classifies
    PRODUCTS ||--|| INVENTORY : has
    INVENTORY ||--o{ STOCK_MOVEMENTS : records
    PRODUCTS ||--o{ STOCK_MOVEMENTS : affects
    SUPPLIERS ||--o{ PURCHASES : supplies
    PURCHASES ||--|{ PURCHASE_ITEMS : contains
    PRODUCTS ||--o{ PURCHASE_ITEMS : purchased
    CUSTOMERS ||--o{ ORDERS : places
    ORDERS ||--|{ ORDER_ITEMS : contains
    PRODUCTS ||--o{ ORDER_ITEMS : sold
    ORDERS ||--o{ PAYMENTS : paid_by
    PAYMENTS ||--o{ REFUNDS : refunded_by
    ORDERS ||--o{ REFUNDS : has
    ORDERS ||--o| INVOICES : invoiced_as
    USERS ||--o{ PURCHASES : creates
    USERS ||--o{ ORDERS : creates
    USERS ||--o{ PAYMENTS : processes
    USERS ||--o{ REFUNDS : processes
    USERS ||--o{ NOTIFICATIONS : receives
    USERS ||--o{ AUDIT_LOGS : performs
```

## Foundation

### `store_settings`

Business purpose: store identity, GST details, locale, currency, and operational
defaults. It is already multi-row capable even though the first release uses
`MAIN`.

| Columns | Type / rule |
|---|---|
| `id` | `BIGINT`, PK, auto increment |
| `store_code`, `store_name` | `VARCHAR`, required; code is unique |
| `legal_name`, `gstin` | legal identity; GSTIN is unique when present |
| contact/address fields | nullable store contact details |
| `country_code`, `currency_code`, `timezone` | required locale settings |
| `low_stock_threshold` | non-negative integer |
| `tax_inclusive`, `active` | boolean flags |
| `version`, timestamps | optimistic locking and audit time |

Indexes/relationships: unique `store_code` and `gstin`; parent of every
store-scoped operational table.

## Security and users

### `roles`

Purpose: allow-listed backend authorities.

| Columns | Type / rule |
|---|---|
| `id` | PK |
| `role_name` | unique; only `ADMIN`, `MANAGER`, `STAFF` |
| `description`, `system_role`, `active` | metadata and lifecycle |
| timestamps | creation/update time |

### `users`

Purpose: employees who authenticate and perform operations.

| Columns | Type / rule |
|---|---|
| `id`, `store_id` | PK and FK to store |
| `employee_code`, `username`, `email` | unique within a store |
| `phone`, names | profile/contact data |
| `password_hash` | BCrypt hash in Phase 3; never plaintext |
| `status` | `ACTIVE`, `INACTIVE`, or `LOCKED` |
| login/lock fields | failed attempts, lock time, last login/password change |
| `version`, timestamps | concurrency/audit |

Indexes: `(store_id,status)` and phone search.

### `user_roles`

Purpose: many-to-many RBAC assignment.

Composite PK `(user_id,role_id)`; FKs to user, role, and optional assigning user.
Role lookup index supports permission queries.

### `refresh_tokens`

Purpose: hashed refresh-token rotation and family replay detection.

PK `id`; FKs to user and optional replacement token. `token_hash` is unique.
Indexes `(user_id,expires_at)` and `token_family`. Revocation time/reason and
origin IP support logout and security auditing.

## Catalogue

### `categories`

Purpose: hierarchical product classification.

PK `id`; FKs to store and optional parent category. Category code and name are
unique within a store. `display_order` is non-negative. Indexes cover active
listing and parent traversal. Self/cyclic hierarchy is validated in the service
because MySQL does not allow the auto-increment id in this table check.

### `products`

Purpose: store catalogue and pricing/tax source.

| Columns | Type / rule |
|---|---|
| `id`, `store_id`, `category_id` | PK and required FKs |
| `sku` | unique per store |
| `barcode` | optional, unique per store |
| name/description/brand/unit | descriptive data |
| `hsn_code` | GST classification |
| prices | non-negative `DECIMAL(19,4)`; selling price cannot exceed MRP |
| `gst_rate` | `0..100` |
| `track_inventory`, `active` | behavior/lifecycle flags |
| `version`, timestamps | concurrency/audit |

Indexes cover store/category/active listing, name search, and HSN lookup.

## Inventory

### `inventory`

Purpose: one stock balance per store/product.

PK `id`; unique `(store_id,product_id)`. On-hand, reserved, and reorder quantities
are non-negative; reserved cannot exceed on-hand. `available_quantity` is a stored
generated column. The low-stock index uses store, available, and reorder values.
`version` is the optimistic-lock field; Phase 5 also adds deliberate row locking.

### `stock_movements`

Purpose: immutable stock ledger for purchase, sale, cancellation, adjustment,
return, and damage.

PK `id`; FKs to store, inventory, product, and optional user. Quantity change
cannot be zero, balances cannot be negative, and
`quantity_after = quantity_before + quantity_change`. Indexes support product
history and reference lookup.

## Suppliers and purchases

### `suppliers`

Purpose: vendor identity, GST/contact data, and payment terms.

PK and store FK. Supplier code and optional GSTIN are unique within a store.
Payment terms cannot be negative. Name and active-state indexes support screens.

### `purchases`

Purpose: purchase-order header and goods-receipt state.

PK; FKs to store, supplier, and creating user. Purchase number is unique per
store; supplier invoice is unique per store/supplier when present. Status is one
of `DRAFT`, `ORDERED`, `PARTIALLY_RECEIVED`, `RECEIVED`, `CANCELLED`. Dates and
all GST/totals are constrained non-negative. Indexes support status/date and
supplier history.

### `purchase_items`

Purpose: product lines and partial-receipt quantities.

PK; FKs to purchase and product; one product per purchase. Ordered quantity must
be positive and received quantity must remain between zero and ordered. Unit cost,
discount, tax, and totals are non-negative.

## Customers and sales

### `customers`

Purpose: customer contact, GST, loyalty, address, and lifetime value.

PK and store FK. Customer code, optional phone, and optional email are unique
within a store. Loyalty and lifetime-spend values cannot be negative. Name and
active indexes support search.

### `orders`

Purpose: POS/online sale header and financial state machine.

PK; FKs to store, optional customer, creator, and optional cancelling user.
Order number and idempotency key are unique per store. Status is restricted to
payment/completion/cancellation/refund states. Totals cannot be negative, paid
cannot exceed total, and refunded cannot exceed paid. A cancelled order requires
time and reason. Indexes support operational queues and histories.

### `order_items`

Purpose: immutable sold-product, price, discount, HSN, and GST snapshots.

PK; FKs to order/product; one product per order. Quantity is positive and all
money/tax fields are validated. Product snapshots preserve invoices when the live
catalogue later changes.

## Payments and invoices

### `payments`

Purpose: mock-payment attempts and successful payment records.

PK; FKs to store/order/processor. Payment number is unique per store and external
transaction reference is globally unique when present. Method and status use
allow-lists. Amount must be positive; successful payments require `paid_at`.
Gateway response is controlled JSON, not a place for card secrets.

### `refunds`

Purpose: auditable refund attempts against an order and original payment.

PK; FKs to store/order/payment/processor. Refund number and transaction reference
are unique. Amount is positive; status is allow-listed; successful refunds need a
processing timestamp. Service logic additionally enforces cumulative refund
limits inside a transaction.

### `invoices`

Purpose: one GST invoice snapshot per order and optional generated PDF location.

PK; FKs to store/order; order is unique and invoice number is unique per store.
Store/customer GST and billing data are snapshots. All subtotal, discount, GST,
and total fields are non-negative.

## Notifications and audit

### `notifications`

Purpose: persisted low-stock, order, payment, purchase, and system alerts for SSE
delivery.

PK; FKs to store and optional user. Type is allow-listed; expiry must be after
creation. Indexes cover unread-user feeds, store/type streams, and references.

### `audit_logs`

Purpose: append-only record of sensitive business and security changes.

PK; nullable FKs to store/user preserve logs if an identity is removed. Entity,
action, old/new JSON, IP, user agent, correlation id, and timestamp provide
traceability. Indexes support store/user timelines, entity history, and request
correlation.

## Delete and lifecycle policy

- Store, product, supplier, customer, financial, and ledger history use
  `RESTRICT` or lifecycle flags.
- Join rows, refresh tokens, notifications, and unsaved child line items use
  narrowly scoped cascades.
- Audit logs retain their data and set deleted principals to null.
- Phase services must not expose generic hard-delete endpoints for historical
  business records.

