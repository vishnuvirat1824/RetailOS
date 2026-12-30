# Phase 13 — RetailOS browser workspace

Run the Spring Boot app and open [RetailOS](http://localhost:8080/). The Maven build copies the 18 HTML pages and their JavaScript modules into the app. Bootstrap and Chart.js are served locally from WebJars. The browser and APIs share the same origin, so the refresh cookie works without a separate frontend server.

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
.\mvnw.cmd spring-boot:run
```

Sign in with the store credentials created in [Phase 3](PHASE_03.md). The default store code is `MAIN`.

| Area | What you can do |
|---|---|
| Overview and POS | Read store metrics, search products, build a basket, select a customer and simulate checkout |
| Catalogue and inventory | Search and edit products and categories, adjust stock, set reorder levels and review movements |
| Suppliers, purchases and customers | Register records, place draft purchase orders, record receipts and view customer sales |
| Orders, payments and invoices | Inspect orders, cancel eligible sales, record mock refunds and download GST PDFs |
| Analytics and assistant | Filter sales trends, download Excel and generate sales or inventory summaries |
| Notifications | Receive live updates over SSE and mark notices read |
| Users and settings | Review and register employees, and adjust store name, timezone, default stock threshold and tax-inclusive pricing |

The browser keeps bearer tokens in memory and uses the backend's HttpOnly refresh cookie and CSRF token to restore a session. In HTTPS and Chromium, the browser coordinates refresh calls across tabs using Web Locks. The backend enforces the permissions for API access. Use HTTPS when running the production profile.

The checkout basket shows an estimate, and the checkout API computes the final totals. Payments remain simulated. The assistant displays a local summary when Gemini is unconfigured. Settings edits use a version check. Store currency and code are displayed as stored.

## Verify the browser flow

The optional browser test starts the real app against the configured MySQL database, creates a temporary store and removes its fixtures afterward. It uses Playwright and Chromium or Edge. Supply a Playwright installation reachable from `frontend/tests/smoke.cjs`, or point `RETAILOS_BROWSER_PACKAGES` at the directory containing the Playwright package. Set `RETAILOS_BROWSER_EXECUTABLE` to a local Chromium executable if Playwright's bundled browser is unavailable.

```powershell
cd D:\RetailOS\backend
$env:RETAILOS_TEST_MYSQL = 'true'
$env:RETAILOS_TEST_BROWSER = 'true'
$env:RETAILOS_BROWSER_EXECUTABLE = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_BROWSER, Env:RETAILOS_TEST_MYSQL
```
