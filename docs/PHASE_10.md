# Phase 10 — Sales analytics and Excel reports

Use an `ADMIN` or `MANAGER` bearer token from [Phase 3](PHASE_03.md). Results are scoped to the token’s store.

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/analytics/sales` | Sales and profit totals, daily or monthly trend, top products |
| `GET /api/v1/analytics/sales/export` | Same results as an Excel workbook with Summary, Sales trend and Top products tabs |
| `GET /api/v1/analytics/low-stock` | Current low-stock products, paginated |

Sales endpoints take inclusive `from` and `to` dates (`YYYY-MM-DD`) in the store’s time zone. Send both dates or omit both for the latest 30 days, including today. The maximum range is 366 days. `groupBy=DAY` is the default. Use `groupBy=MONTH` for calendar-month buckets, which only include days inside the requested range. `topLimit` accepts 1–100 and defaults to 10.

## How the numbers work

- Paid, completed, partially refunded and refunded orders qualify. Pending and cancelled orders are excluded.
- **Net collected** is paid minus refunded, including GST. **Net revenue ex. GST** starts from taxable sales and removes the estimated pre-tax share of each financial refund in proportion to that order's taxable share. Refunds are attributed to the original sale date.
- **Estimated gross profit** is net revenue ex. GST minus the saved unit purchase costs multiplied by units sold. Standalone refunds leave inventory and its cost unchanged. Flyway V12 enables cost snapshots for new checkouts. When any order lacks a cost snapshot, the affected total or period reports `ordersWithoutCost` and leaves COGS and gross profit unavailable. Excel displays unavailable values as blank cells.
- **Top products** are ranked by original units sold, then booked sales ex. GST and product ID. A payment refund contains no returned-item quantities, so these product figures use the original sold lines. The displayed product label comes from the latest matching sale snapshot.

## Try in Swagger or Postman

```text
GET /api/v1/analytics/sales?from=2026-01-01&to=2026-01-31&groupBy=DAY&topLimit=5
GET /api/v1/analytics/sales/export?from=2026-01-01&to=2026-01-31&groupBy=DAY&topLimit=5
```

Choose **Send and Download** for the second request. Refresh data by requesting a new export. The workbook is a point-in-time snapshot of the same server-side computations. The backend uses Apache POI to write numeric amounts and native Excel date cells.

## Run the MySQL tests

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The integration test runs real POS and mock-refund flows in an isolated store. It verifies store-local date boundaries, refunds, cancellation, ranking, historical costs, role restrictions and values reopened from the Excel response.
