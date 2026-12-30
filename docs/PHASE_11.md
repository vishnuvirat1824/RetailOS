# Phase 11 — Notifications and real-time SSE

Use a bearer access token from [Phase 3](PHASE_03.md). Flyway V13 adds per-employee read receipts and a per-store lock that preserves the order of committed notification IDs.

| Method | Endpoint | Behavior |
|---|---|---|
| GET | `/api/v1/notifications` | Inbox, newest first. Supports `type`, `unreadOnly`, `page` and `size`. |
| PUT | `/api/v1/notifications/{id}/read` | Marks a visible notification read for the current employee. Repeat calls return `204`. |
| GET | `/api/v1/notifications/stream` | Live `text/event-stream` with `ready` and `notification` events. |

`ADMIN` and `MANAGER` can see their store’s notifications. `STAFF` can see notifications for their own orders and payments. Low-stock alerts are visible to management. Marking a notice read affects only the employee who made the request. For an inbox filtered by `type`, the unread count also uses that type.

Low-stock alerts retain Phase 5 threshold behavior. Successful checkout generates an order notification and, when payment is recorded, a payment notification. Order cancellation and successful standalone mock refunds also generate notifications. Idempotent retries reuse the original results. Failed or rolled-back operations leave the inbox and stream untouched.

## Try in two terminals

With the app running, set `$token` in each terminal to your access token. Connect in one terminal:

```powershell
curl.exe -N -H "Authorization: Bearer $token" -H "Accept: text/event-stream" http://localhost:8080/api/v1/notifications/stream
```

Complete a checkout or trigger low stock in the other terminal. The stream first sends `ready`, then `notification` events with a numeric SSE `id` and JSON payload. Delivery checks the committed inbox about once a second. The connection sends a heartbeat comment every 15 seconds and stays open for up to five minutes, bounded by access-token expiry. [Spring MVC SSE lifecycle](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)

Reconnect by sending the highest processed event ID in the `Last-Event-ID` header. The stream also accepts `?after=<id>`, and `?after=0` requests the whole visible backlog. A connection without either cursor starts with the next new notice. Frontend clients should use a streaming Fetch request with the bearer header and deduplicate by event ID.

## Run the MySQL integration suite

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd -B package
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The notification test checks a real HTTP stream using a signed bearer token, committed events, reconnect replay, checkout rollback, per-user read status and same-store and cross-store visibility.
