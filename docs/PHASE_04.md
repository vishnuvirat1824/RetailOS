# Phase 4 — Products and categories

The catalogue uses the MySQL `products` and `categories` tables from Flyway V3. `CatalogController` handles HTTP requests, `CatalogService` enforces business rules and manages transactions, and `CatalogRepository` runs parameterized SQL.

## API

Use a Phase 3 access token as a bearer token. All records are scoped to the store in that token. `ADMIN` and `MANAGER` can manage records. `STAFF` can read active records, with purchase prices omitted.

| Method | Path | Result |
|---|---|---|
| GET | `/api/v1/categories` | Search by name or code |
| GET | `/api/v1/products` | Search by name, SKU or barcode |
| GET | `/api/v1/categories/{id}` or `/api/v1/products/{id}` | Read one record |
| POST | `/api/v1/categories` or `/api/v1/products` | Create a record and return `201` |
| PUT | `/api/v1/categories/{id}` or `/api/v1/products/{id}` | Replace editable fields and return the updated record |
| DELETE | `/api/v1/categories/{id}` or `/api/v1/products/{id}` | Deactivate the record and return `204` |

Lists return `items`, zero-based `page`, `size`, and `total`. Both lists accept `search`, `page`, and `size` with defaults of 0 and 20 for pagination and a maximum size of 100. Managers and admins can pass `includeInactive=true`. Products also accept `categoryId` and `sort`. Sort choices are `name`, `price`, and `sku`, with a leading `-` for descending order.

A category accepts `code`, `name`, and optional `description`, `parentId`, and `displayOrder`. A product accepts `categoryId`, `name`, `sellingPrice`, and `mrp`, plus optional `sku`, `barcode`, `description`, `brand`, `unit`, `hsnCode`, `purchasePrice`, `gstRate`, and `trackInventory`. Omitted product values default to `PCS`, zero purchase price, zero GST, and inventory tracking enabled. If SKU is omitted on create, the service generates one. The saved SKU stays stable during updates.

For PUT, send all editable fields you want to retain and the current `version` from the response. A stale version or a duplicate code, name, SKU, or barcode returns `409`. Selling price above MRP, invalid categories and hierarchy cycles return `400`. Category deactivation returns `409` while it has active products or child categories. Catalogue writes take a store-level row lock to keep category validation and related writes consistent.

## Try it in Swagger or Postman

1. Follow [Phase 3](PHASE_03.md) to log in as an admin or manager and load the bearer token.
2. POST `/api/v1/categories` with `{"code":"BEVERAGES","name":"Beverages"}`. Copy the returned `id`.
3. POST `/api/v1/products` with the returned category ID in place of `123`, for example `{"categoryId":123,"name":"Tea","sellingPrice":90,"mrp":100,"gstRate":5}`.
4. GET `/api/v1/products?search=Tea&sort=price&page=0&size=10`. Confirm the generated SKU and the returned `version`.
5. PUT `/api/v1/products/{id}` with the same fields, a new selling price and the current version. Repeating the request with the old version returns `409`.
6. DELETE the product and confirm it disappears from the default list. Admins and managers can retrieve it with `includeInactive=true`.

## Run tests against local MySQL

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd clean package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The catalogue integration test rolls back its fixtures. For interview practice, explain why SKU uniqueness belongs in MySQL, how `version` prevents overwriting a newer edit, and why deactivation preserves the product ID for order history.
