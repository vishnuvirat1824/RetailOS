# RetailOS architecture

## Architecture decision

RetailOS uses a modular monolith: one deployable Spring Boot application with
strong feature boundaries. This is the right initial trade-off for one retail
store because transactions remain simple and operational overhead stays low,
while feature packages can later be extracted if scale proves that necessary.

Telugu note: *Modular monolith అంటే ఒకే application deploy అవుతుంది, కానీ code ని
business modules గా స్పష్టంగా విడగొడతాం. అందువల్ల microservices complexity లేకుండా
clean architecture నేర్చుకోవచ్చు.*

## Runtime view

```mermaid
flowchart LR
    Browser[Bootstrap + JavaScript UI]
    API[Spring Boot REST API]
    Security[Spring Security + JWT]
    Modules[Retail business modules]
    DB[(MySQL 8)]
    Flyway[Flyway migrations]
    Files[PDF invoices + Excel reports]
    Gemini[Gemini API]
    SSE[Server-Sent Events]

    Browser -->|HTTPS / JSON| Security
    Browser <-->|notification stream| SSE
    Security --> API
    API --> Modules
    Modules --> DB
    Flyway --> DB
    Modules --> Files
    Modules -->|controlled read-only context| Gemini
    SSE --> Browser
```

The Gemini adapter never receives database credentials and cannot execute SQL.
The application supplies only allow-listed summaries from query services.

## Module boundaries

```text
com.retailos
|-- config               cross-cutting Spring configuration
|-- common               errors, pagination, money, auditing, health
|-- security             JWT filters, principals, access rules
|-- auth                 login, registration, refresh rotation, logout
|-- user                 users, employees, roles and permissions
|-- category             product classification
|-- product              catalogue and SKU rules
|-- inventory            stock balances, locks and stock movements
|-- supplier             supplier records
|-- purchase             purchase orders and goods receipt
|-- customer             customer records and purchase history
|-- order                POS orders, totals, cancellation
|-- payment              mock payment and refunds
|-- invoice              GST invoice model and PDF rendering
|-- analytics            sales/profit queries and Excel exports
|-- notification         persisted alerts and SSE delivery
+-- ai                   controlled Gemini business assistant
```

Each business module will use this internal shape:

```text
<module>/
|-- api/                 REST controllers and API DTOs
|-- application/         use cases, transactions and orchestration
|-- domain/              entities, value objects and business rules
+-- infrastructure/      JPA repositories and external adapters
```

Controllers never call repositories directly. Domain modules expose application
services rather than their repositories. DTOs cross the HTTP boundary; JPA
entities do not.

## Dependency direction

```mermaid
flowchart TD
    API[API / Controllers] --> APP[Application services]
    APP --> DOMAIN[Domain model and policies]
    APP --> PORTS[Repository / gateway interfaces]
    INFRA[Infrastructure adapters] --> PORTS
    INFRA --> DOMAIN
    COMMON[Small common kernel] --> DOMAIN
```

The common kernel stays deliberately small. A generic “utility” module must not
become a place where feature rules leak across boundaries.

## Order transaction design

The critical order workflow will be one application use case with a transaction
boundary around persisted state changes.

```mermaid
sequenceDiagram
    actor Staff
    participant OrderAPI
    participant OrderService
    participant Inventory
    participant Payment
    participant Database
    participant Invoice
    participant Notifications

    Staff->>OrderAPI: Submit idempotency key + basket
    OrderAPI->>OrderService: createOrder(command)
    OrderService->>Database: validate customer and products
    OrderService->>Inventory: lock stock rows in stable product order
    Inventory->>Database: SELECT ... FOR UPDATE
    OrderService->>OrderService: calculate subtotal, discount and GST
    OrderService->>Payment: process mock payment
    Payment-->>OrderService: approved
    OrderService->>Database: save order, item price snapshots and payment
    OrderService->>Inventory: decrement stock; reject negative result
    Inventory->>Database: save stock movements
    OrderService->>Invoice: persist invoice record
    OrderService->>Database: commit
    OrderService-->>Notifications: publish after-commit events
    OrderService-->>OrderAPI: order response
```

Important safeguards:

- a client idempotency key prevents duplicate order submission;
- inventory rows are locked in a consistent order to reduce deadlocks;
- item unit price, tax rate and discount are immutable snapshots;
- `BigDecimal` plus explicit rounding is used for money;
- inventory changes only after payment approval;
- after-commit events prevent notifications for rolled-back orders;
- cancellation and refund are separate, audited state transitions.

## Data and multi-store evolution

Phase 1 creates `store_settings` with a stable `store_code`. Operational tables
introduced in Phase 2 will be scoped to a `store_id` even though the first UI uses
one configured store. Unique business keys will normally be composite, for example
`UNIQUE (store_id, sku)`. This avoids a disruptive schema rewrite when a second
store is added.

All timestamps are stored in UTC. The store time zone controls display and
reporting date boundaries. Money uses `DECIMAL` in MySQL and `BigDecimal` in Java.

## Security model

- `ADMIN`: full configuration, users, operations, and reporting.
- `MANAGER`: catalogue, stock, suppliers, purchases, customers, orders, reports.
- `STAFF`: POS, customer registration, permitted stock data, assigned sales.

Endpoint rules and method-level authorization enforce access on the backend. The
frontend may hide unauthorized actions for usability, but that is never the
security boundary.

In Phase 1, only health and OpenAPI routes are public and every other route is
denied. CSRF is disabled because Phase 1 exposes no state-changing business route.
Phase 3 will introduce short-lived bearer access tokens, a rotated refresh token
in a Secure/HttpOnly/SameSite cookie, and CSRF protection for cookie-authenticated
refresh/logout operations.

## Delivery sequence

1. Foundation and architecture
2. Relational schema and complete Flyway model
3. Authentication, refresh rotation, and RBAC
4. Products and categories
5. Inventory and concurrency
6. Suppliers and purchases
7. Customers
8. Orders and POS
9. Payments, refunds, GST invoices
10. Analytics and Excel
11. Notifications and SSE
12. Controlled Gemini assistant
13. Complete frontend integration
14. Testing and defect hardening
15. Deployment and portfolio documentation

