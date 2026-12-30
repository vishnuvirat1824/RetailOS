# Phase 12 — Gemini business insights

`POST /api/v1/ai/insights` accepts an admin or manager bearer token. It reads the same sales and inventory data used by the existing reports.

| Topic | Data |
|---|---|
| `SALES_SUMMARY` | Date-filtered sales, net revenue excluding GST, estimated gross profit, monthly trend and top products |
| `INVENTORY_INSIGHTS` | Current tracked and low-stock counts plus up to five low-stock items |
| `BUSINESS_OVERVIEW` | Both reports |

Send `from` and `to` together for sales or overview, or omit both for the latest 30 days in the store’s timezone. Inventory represents current stock. The inventory-only topic rejects date filters.

```json
{
  "topic": "BUSINESS_OVERVIEW",
  "from": "2026-01-01",
  "to": "2026-01-31"
}
```

The response contains `facts`, `narrative`, `source`, and `providerStatus`. Use the structured facts for display and calculations. The narrative is an explanation, and frontends should render it as text. The facts include catalogue labels for the authenticated user. The JSON sent to Gemini contains only allow-listed aggregates, dates, currency and bounded anonymous samples. Each topic uses a fixed server-side instruction and predefined queries.

## Enable Gemini locally

Set `GEMINI_API_KEY` in the ignored `backend/.env` or process environment, then restart the app. The optional `GEMINI_MODEL` selects a model available to your Google project. The default is `gemini-3.8-flash`. The backend sends the key in the request header to Google's Gemini REST endpoint. [Gemini model catalog](https://ai.google.dev/gemini-api/docs/models) · [Gemini generateContent reference](https://ai.google.dev/api/generate-content)

Use the Phase 3 bearer token in Swagger or Postman, send the example request and check for `source: GEMINI`. When the key is absent, the provider is busy, or it cannot return a usable answer, the API returns the same facts with a local summary and a `providerStatus` that explains the fallback. By default the unconfigured app uses local reports.

## Run tests

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The provider tests verify the REST contract using a stub with a fake key. The integration test verifies real MySQL facts, role and store isolation, allow-listed provider inputs and fallback behavior. It rolls back its fixtures.
