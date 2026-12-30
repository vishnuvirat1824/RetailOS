# Phase 7 — Customer management

Customer APIs use the existing `customers`, `orders` and `order_items` tables. Run the backend with the [Phase 3 authentication setup](PHASE_03.md). Use a bearer token in Swagger or Postman.

| Method | Path | Roles | Result |
|---|---|---|---|
| POST | `/api/v1/customers` | Admin, Manager, Staff | Register a customer and return `201` with a generated customer code |
| GET | `/api/v1/customers` | Admin, Manager, Staff | Search active customers by name, code, phone or email |
| GET | `/api/v1/customers/{id}` | Admin, Manager, Staff | View customer details. Inactive customers are visible to admins and managers. |
| GET | `/api/v1/customers/{id}/purchase-history` | Admin, Manager | List sales, payments and refunds for the customer |
| GET | `/api/v1/customers/{id}/purchase-history/{orderId}` | Admin, Manager | View the saved product names, SKUs, quantities and prices from that sale |

Each request uses the store from the access token. List endpoints accept zero-based `page` and `size` from 1 to 100. Customer registration requires a name. Phone, email, GSTIN and address fields are optional. The API strips phone formatting and lowercases email before saving. Duplicate phone numbers or emails within a store return `409`.

## Try it in Postman

1. POST `/api/v1/customers` with `{"name":"Demo Customer","phone":"+91 (98765) 43210","city":"Hyderabad"}`. Save the returned `id`.
2. GET `/api/v1/customers?search=98765-43210` and confirm the new customer appears. GET `/api/v1/customers/{id}` to view the details.
3. With an admin or manager token, GET `/api/v1/customers/{id}/purchase-history`. A newly registered customer returns an empty list and zero totals. The checkout workflow that creates sales is scheduled for Phase 8. The Phase 7 test inserts sample sales in an isolated transaction to verify the history endpoint.

History includes paid, completed and refunded sales with a positive paid amount. Refunds are shown separately, and net paid equals paid minus refunded. The totals cover the entire filtered result, across all pages. Use `from` (inclusive) and `to` (exclusive) with ISO-8601 timestamps such as `2026-01-01T00:00:00Z`.

## Run tests on Windows

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The MySQL integration test checks normalized contacts, duplicate handling, pagination, role permissions, store isolation, refund math, date boundaries and saved sale snapshots. Its customer and order fixtures are rolled back.
