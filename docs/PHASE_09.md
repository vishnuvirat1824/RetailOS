# Phase 9 — Payments, refunds and GST invoice PDFs

Start the backend using the [Phase 3 guide](PHASE_03.md), then create an order with [Phase 8 mock checkout](PHASE_08.md). Flyway V11 adds invoice identity snapshots. New checkouts save their invoice in the same transaction as the order, stock movement and payment.

| Method | Path | Access and response |
|---|---|---|
| GET | `/api/v1/payments` | Admin or manager. Paginated payment records. Filter by `orderId`. |
| GET | `/api/v1/payments/{id}` | Admin or manager. Payment, refund history, refunded amount and refundable balance. |
| POST | `/api/v1/payments/{id}/refunds` | Admin or manager. `201` for a new mock refund and `200` for a matching retry. |
| GET | `/api/v1/orders/{id}/invoice` | Admin or manager for store orders. Staff for their own orders. Returns an `application/pdf` attachment. |
| POST | `/api/v1/orders/{id}/invoice` | Admin or manager. Creates an invoice snapshot for an eligible older order and returns `204`. |

## Try the flow

1. Perform a successful POS checkout and save its order ID.
2. GET `/api/v1/payments?orderId=123`, using your order ID, and save the payment ID. List parameters are zero-based `page` and `size` (1–100).
3. POST `/api/v1/payments/{id}/refunds` with an `Idempotency-Key` header such as `refund-123-01` and body `{"amount":24.20,"reason":"Billing adjustment"}`. Use an amount no greater than the remaining balance.
4. Repeat with the same key and body to retrieve the original refund. A changed request or an amount beyond the refundable balance returns `409`. When the full amount is refunded, the payment and order move to `REFUNDED`.
5. GET `/api/v1/orders/{id}/invoice`. In Postman, choose **Send and Download**. The PDF preserves the original invoice total and identifies subsequent refund status and amount.

Refunds are financial adjustments. Phase 8 cancellation handles full reversal of sale stock movements before a separate refund is processed. Payment processing remains simulated. The PDF includes the stored seller and customer details where available, item snapshots, HSN, discount, GST breakdown and currency. An older order issued through POST takes its identity snapshot at the time of that request.

The demo PDF uses standard Latin fonts. Production GST issuance requires local-language font support when needed, verified supplier and place-of-supply configuration, applicable invoice numbering and any required signing or e-invoice workflow. [CBIC invoice particulars](https://cbic-gst.gov.in/pdf/amended-01012022-CGST-Rules-2017-Part-A.pdf#page=56)

## Run the integration tests

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The test checks capped concurrent refunds, idempotent retries, role and store boundaries, retained original invoice values, GST text in the generated PDF and unchanged stock after a standalone refund. Its synthetic PDF is written to `backend/target/phase9-invoice-review.pdf` for layout review.
