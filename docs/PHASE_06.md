# Phase 6 — Suppliers, purchase orders and goods receipt

This phase uses the existing suppliers, purchases, purchase items and inventory tables. Start the backend with the [Phase 3 setup](PHASE_03.md). Use an `ADMIN` or `MANAGER` bearer token and active stock-tracked products from [Phase 4](PHASE_04.md).

## API

| Method | Path under `/api/v1` | Result |
|---|---|---|
| GET | `/suppliers` | Search by name, code or GSTIN. Pass `includeInactive=true` to include archived suppliers. |
| GET | `/suppliers/{id}` | Supplier details |
| POST | `/suppliers` | Create a supplier (`201`) |
| PUT | `/suppliers/{id}` | Replace supplier details with the current `version` |
| DELETE | `/suppliers/{id}` | Deactivate a supplier (`204`). Existing orders retain their supplier reference. |
| GET | `/purchases` | Purchase history, optionally filtered by `supplierId` and `status` |
| GET | `/purchases/{id}` | Order header, calculated totals and received quantities |
| POST | `/purchases` | Create a draft with a generated purchase number (`201`) |
| PUT | `/purchases/{id}` | Replace a draft and its lines with the current `version` |
| POST | `/purchases/{id}/place` | Place a draft with its current `version` |
| POST | `/purchases/{id}/receipts` | Receive goods against an ordered or partially received purchase |
| POST | `/purchases/{id}/cancel` | Cancel a draft or placed order before any stock is received |

Lists return `items`, `page`, `size`, and `total`. Pages start at zero, and `size` accepts 1–100. Every lookup and write uses the store in the access token.

## Try it in Swagger or Postman

1. Create a supplier via POST `/api/v1/suppliers` with `{"code":"SUP-01","name":"Demo Supplier","paymentTermsDays":30}`.
2. Create a purchase draft. Replace the example IDs with the supplier and tracked product IDs in your store.

   ```json
   {
     "supplierId": 12,
     "orderDate": "2026-01-20",
     "expectedDeliveryDate": "2026-01-25",
     "taxMode": "INTRA_STATE",
     "items": [
       {"productId": 34, "quantity": 10, "unitCost": 20, "discount": 10, "gstRate": 18}
     ]
   }
   ```

3. POST `/api/v1/purchases/{id}/place` with `{"version":0}` for a new draft. Creating and placing an order leave the stock balance unchanged.
4. POST `/api/v1/purchases/{id}/receipts` with `{"version":1,"items":[{"productId":34,"quantity":4}]}`. The response shows `PARTIALLY_RECEIVED` and the balance increases by four.
5. Receive the remaining six using the updated version. The order becomes `RECEIVED`, and `receivedAt` records when the final goods arrived.
6. GET `/api/v1/inventory/34/movements` to see `PURCHASE_RECEIPT` entries with the purchase ID in `referenceId`.

The backend calculates totals from unit cost, quantity, discount, and GST rate. If a rate is omitted, it uses the current product rate when saving the draft. The request chooses how the calculated tax is stored: `INTRA_STATE` splits it between CGST and SGST, and `INTER_STATE` puts it in IGST. Prices and GST rates are saved on each line, with amounts rounded to four decimal places.

Each receipt locks its purchase order and updates products in product-ID order. Inventory balances, movement rows, low-stock alerts, received quantities and purchase status share one transaction. Concurrent submissions with the same version can apply only once. Reload the purchase after a `409` before deciding whether any stock still needs to be received. Inactive suppliers are hidden from new orders. Previously placed orders can still be received. A receipt requires each submitted product to remain active and stock-tracked.

## Run tests on Windows

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The Phase 6 test uses an isolated store and removes its fixtures afterward. It checks concurrent duplicate receipts, partial-to-full receipt, and rollback after one line in a multi-product receipt fails.
