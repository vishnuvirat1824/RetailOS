# RetailOS

RetailOS is a retail operations workspace built with Java 21, Spring Boot, MySQL 8,
and Bootstrap. It supports a store's workflow from receiving inventory to checkout,
refunds, and sales reporting. Spring Boot serves the browser workspace and REST API
from the same origin.

![RetailOS sales analytics dashboard showing synthetic test data](docs/assets/retailos-analytics.png)

## What you can demo

| Workflow | Features |
| --- | --- |
| Stock and purchasing | Product categories, supplier orders, partial receipts, stock movements, and low-stock alerts |
| POS and customers | Customer search and purchase history, checkout, discounts, GST, stock deduction, and cancellation |
| Billing and reporting | Simulated payments, refunds, invoice PDFs, sales and profit reports, top products, and Excel export |
| Store operations | Store-scoped permissions, live notifications via SSE, and optional Gemini summaries and inventory insights |

For a portfolio walkthrough, receive inventory against a purchase order, create a POS
sale, open the invoice, and compare the resulting stock movement and sales report.
Use a synthetic store and sample transactions for the demo.

## Architecture

```mermaid
flowchart LR
    Staff["Store staff"] --> UI["Bootstrap and JavaScript"]
    UI --> API["Spring Boot REST API and SSE"]
    API --> Core["Catalog, inventory, purchasing, POS and billing"]
    Core --> DB[("MySQL 8")]
    API --> Reports["Analytics, exports and assistant"]
    Reports --> DB
    Reports -. optional .-> Gemini["Gemini API"]
```

Flyway versions the database schema. Stock-changing workflows use transactions and
row locks. Spring Security enforces employee roles and store boundaries. The browser
uses short-lived JWT access tokens and refresh-token rotation.

[Architecture guide](docs/ARCHITECTURE.md) · [Database schema](docs/DATABASE_SCHEMA.md) · [API examples](postman/)

## Run locally

Install Java 21 and MySQL 8. Create an empty schema and local account using
[database setup](database/README.md). Copy [backend/.env.example](backend/.env.example)
to **backend/.env**, set the database credentials, and set
**RETAILOS_BOOTSTRAP_PASSWORD** to initialize the development admin. The initial
login uses store **MAIN** and username **admin**. See the
[authentication guide](docs/PHASE_03.md) for bootstrap details.

On Windows PowerShell:

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

On macOS or Linux:

```bash
cd backend
bash ./mvnw spring-boot:run
```

[Open RetailOS](http://localhost:8080/) · [Health](http://localhost:8080/actuator/health) · [Dev API docs](http://localhost:8080/swagger-ui.html)

## Tests and deployment

The [GitHub Actions workflow](.github/workflows/ci.yml) builds the executable JAR,
runs unit, MySQL integration, and Chromium browser tests, and smoke-tests the
packaged JAR with the production profile. It uploads the JAR and test evidence.

The [deployment runbook](docs/PHASE_15.md) covers production configuration, MySQL,
systemd, Nginx HTTPS, verification, and publishing the project to GitHub.
The [regression guide](docs/PHASE_14.md) describes the scenarios exercised by the suite.
