# Phase 5 — Inventory and stock movements

The inventory API uses the existing MySQL inventory, movement, and notification tables. Start the app with the [Phase 3 authentication setup](PHASE_03.md) and use a product ID from the [Phase 4 catalogue](PHASE_04.md). Products must be active with `trackInventory` enabled.

| Method | Path under `/api/v1/inventory` | Roles | Result |
|---|---|---|---|
| GET | `/` and `/{productId}` | All authenticated roles | Stock list or product balance |
| GET | `/low-stock` | Admin, Manager | Active tracked products at or below their reorder level |
| GET | `/{productId}/movements` | Admin, Manager | Movement history, newest first |
| POST | `/{productId}/movements` | Admin, Manager | Change quantity and return the new balance |
| PUT | `/{productId}/reorder-level` | Admin, Manager | Set the threshold and return the balance |

List endpoints take zero-based `page` and `size` (1–100) and return `items`, `page`, `size`, and `total`. Stock and history are scoped to the token's store. A tracked product starts at zero with the store threshold. The first successful write creates its inventory row.

In Swagger or Postman, authorize as an admin or manager and send the following payload to POST `/{productId}/movements`.

```json
{"operation":"ADD","quantity":10,"reason":"Opening stock"}
```

`ADD` and `REDUCE` take positive quantities. `ADJUST` sets the absolute on-hand count, permits zero, and requires the current `version` from the stock response. All quantities support three decimal places. On-hand stock cannot fall below reserved stock. Requests that would do so, or that use a stale version, return `409`. A change that leaves the quantity unchanged produces no movement.

To set a threshold, PUT `{"reorderLevel":3}`. A product is low when available stock (on-hand minus reserved) is at or below its threshold. The low-stock list reflects current status, including tracked products at zero before their first write. The app persists a `LOW_STOCK` notification when a write first records a low balance or moves it from healthy to low. Another notification is recorded after recovery and a later drop. SSE delivery belongs to Phase 11.

Inventory writes lock the store in shared mode and serialize changes to the same product with MySQL row locks. The transaction commits the stock update, movement ledger entry, and low-stock notification together. Purchases and POS can use the same locking order when those workflows are implemented.

## Run the MySQL tests

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The inventory test uses an isolated store. Its concurrent requests use separate transactions so both see committed stock. The test removes its fixture rows afterward.
