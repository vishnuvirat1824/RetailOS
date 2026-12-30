# Phase 2 — relational schema and Flyway migrations

## A. Objective

Build and prove the complete MySQL relational foundation for authentication,
catalogue, inventory, purchases, customers, sales, payments, invoices,
notifications, and audit history.

## B. Required dependencies

No new Java dependency is needed. Phase 2 uses the Phase 1 MySQL Connector,
Flyway Core, `flyway-mysql`, JPA, and Maven Wrapper.

## C. Folder structure

```text
backend/src/main/resources/db/migration/
|-- V1__create_store_settings.sql
|-- V2__create_security_tables.sql
|-- V3__create_catalog_tables.sql
|-- V4__create_inventory_tables.sql
|-- V5__create_supplier_purchase_tables.sql
|-- V6__create_customer_order_tables.sql
|-- V7__create_payment_invoice_tables.sql
|-- V8__create_notification_audit_tables.sql
+-- V9__seed_roles_and_reference_data.sql

docs/
|-- DATABASE_SCHEMA.md
+-- PHASE_02.md
```

## D. Complete source

The executable source is the set of V2–V9 migrations above. The column-level
data dictionary, relationships, index purposes, and Mermaid ER diagram are in
[DATABASE_SCHEMA.md](DATABASE_SCHEMA.md).

## E. Migration sequence

| Version | Result |
|---|---|
| V2 | users, roles, assignments, refresh rotation |
| V3 | categories and products |
| V4 | stock balances and immutable movements |
| V5 | suppliers, purchase headers, purchase lines |
| V6 | customers, order headers, price/tax snapshots |
| V7 | payments, refunds, GST invoice snapshots |
| V8 | persisted notifications and audit log |
| V9 | `ADMIN`, `MANAGER`, `STAFF`, and General category |

V1 was already applied and remains unchanged. Applied Flyway files are immutable.

## F. Windows commands

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
.\mvnw.cmd clean package
.\mvnw.cmd spring-boot:run
```

Flyway detects versions 2–9 and applies them before the web server becomes ready.

## G. Configuration

No credential or profile change is required. The ignored `backend/.env` created
in Phase 1 continues to provide the database URL, user, and password.

## H. Run and inspect

Open MySQL:

```powershell
mysql -u retailos_app -p retailos
```

Then:

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history
ORDER BY installed_rank;

SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'retailos'
ORDER BY table_name;

SELECT role_name FROM roles ORDER BY id;
```

## I. API/Postman verification

Phase 2 intentionally adds no business API before authentication and service
rules exist. Use the Phase 1 Postman collection to confirm that migration did not
break runtime health:

- `GET /api/v1/health` → 200
- `GET /actuator/health` → 200 and `UP`
- `GET /v3/api-docs` → OpenAPI document

## J. Expected output

- Flyway history contains successful versions 1 through 9.
- The schema contains 20 business/technical tables plus Flyway history.
- Roles contain exactly `ADMIN`, `MANAGER`, and `STAFF`.
- The `MAIN` store has a `GENERAL` category.
- Duplicate store/SKU insertion fails with MySQL error 1062.
- Negative on-hand inventory fails with check-constraint error 3819.

## K. Common errors

| Error | Meaning | Resolution |
|---|---|---|
| checksum mismatch | an applied migration changed | restore it; create a new version |
| FK creation failure | parent/table type mismatch | apply migrations in version order |
| duplicate key 1062 | business uniqueness worked | return HTTP 409 in later services |
| check failure 3819 | invalid quantity/amount/state | validate DTO and return HTTP 400 |
| migration is failed | non-transactional MySQL DDL stopped | inspect, repair only after cleanup |
| access denied | migration user lacks DDL rights | restore local development grant |

## L. Interview questions

1. Why are `DECIMAL` and `BigDecimal` required for money?
2. Why snapshot product name, HSN, price, and GST in order items?
3. What is the difference between optimistic and pessimistic locking?
4. Why is SKU uniqueness `(store_id,sku)` rather than only `sku`?
5. When is `ON DELETE CASCADE` dangerous?
6. Why is a stock-movement ledger needed in addition to inventory balance?
7. How does an idempotency key prevent duplicate POS orders?
8. Why are refresh tokens stored as hashes and grouped in families?
9. Why should audit logs be append-only?
10. Which rules belong in both service validation and database constraints?

## M. Completion checklist

- [x] 20 required domain tables designed
- [x] primary/foreign keys and relationships defined
- [x] unique business constraints defined
- [x] search/reporting indexes defined
- [x] monetary and inventory checks defined
- [x] multi-store scoping included
- [x] historical price/GST snapshots included
- [x] V2–V9 Flyway migrations created
- [x] roles/reference data seeded without passwords
- [x] Mermaid ER diagram and data dictionary documented
- [x] migrations validated on an isolated MySQL 8 schema
- [x] duplicate SKU protection verified
- [x] negative inventory protection verified
- [x] migrations applied by Flyway to the main `retailos` schema
- [x] packaged application and live health verified

Next is Phase 3: BCrypt registration/login, JWT access tokens, secure refresh
rotation, logout, current-user profile, and backend RBAC.

