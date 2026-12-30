# Phase 8 — POS checkout and order cancellation

Use the [Phase 3 authentication setup](PHASE_03.md), available products from [Phase 4](PHASE_04.md), and stock from [Phase 5](PHASE_05.md). Flyway V10 adds a checkout fingerprint to recognize retries and reject changes to a previously used request key.

| Method | Path | Access |
|---|---|---|
| POST | `/api/v1/pos/checkout` | Any retail role. Returns `201` for a new checkout and `200` for a matching retry. |
| GET | `/api/v1/orders` | Managers and admins see store orders. Staff see their own orders. |
| GET | `/api/v1/orders/{id}` | Same access as the order list. |
| POST | `/api/v1/orders/{id}/cancel` | Managers and admins can cancel a completed POS order. |

## Try the flow in Swagger or Postman

1. Set a bearer token and select an active product. Add stock first if the product tracks inventory.
2. POST `/api/v1/pos/checkout` with a new `Idempotency-Key` header, for example `counter-1-001`. Use the real product ID in place of `34`.

   ```json
   {
     "taxMode": "INTRA_STATE",
     "items": [
       {"productId": 34, "quantity": 2, "discount": 10}
     ]
   }
   ```

3. Optionally include `customerId` to link the purchase to a customer in the same store. Send one line per product. `discount` is a fixed amount for the entire line and defaults to zero. Checkout uses the catalogue's stored unit price and GST rate.
4. Repeat the same request with the same key to retrieve the existing order. A changed basket with the same key receives `409`. To simulate a rejected payment, use a new key and `"mockPayment":"DECLINE"`. A decline returns `402`.
5. Check `/api/v1/inventory/34/movements` for a `SALE` entry referencing the order. To cancel as a manager or admin, POST `{"reason":"Checkout mistake"}` to `/api/v1/orders/{id}/cancel`. The cancellation reverses the recorded stock deduction and records a full mock refund if the order was paid. Repeating it preserves the original result.

Order totals use four-decimal precision. Discounts reduce the line amount before tax is calculated. The store's `tax_inclusive` setting controls whether GST is extracted from the discounted price or added to it. The requested `taxMode` selects CGST/SGST or IGST. The inclusive calculation follows the valuation formula in [CBIC CGST Rules, rule 35](https://cbic-gst.gov.in/pdf/24092021-CGST-Rules-2017-Part-A-Rules.pdf#page=34).

Checkout and cancellation serialize writes per store with a MySQL row lock. Each checkout commits snapshots, the mock payment, stock deductions, and stock movements together. Failed stock deduction rolls the transaction back. Non-stock-tracked products appear on the order and leave inventory alone. Phase 9 covers the invoice PDF and standalone payment/refund APIs.

## Run tests on Windows

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The MySQL test covers rejected mock payment, multi-line rollback, duplicate checkout, concurrent sale of the last unit, receipt of customer history, trade-role access, inclusive and exclusive GST totals, and one-time restoration on cancellation.
