# Phase 3 — Authentication and roles

RetailOS signs short-lived JWTs using Spring Security and stores passwords with BCrypt. The existing MySQL users, roles and refresh-token tables support this phase without a new migration.

## First local run

In PowerShell, with MySQL running and `backend/.env` configured:

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_BOOTSTRAP_PASSWORD = Read-Host 'Choose first admin password (12+ characters)' -MaskInput
.\mvnw.cmd spring-boot:run
```

The bootstrap creates `admin` in `MAIN` if that store has no users. Its password must fit in 72 UTF-8 bytes. After the first successful startup, remove the bootstrap environment variable before future launches. Keep the password in your password manager.

```powershell
Remove-Item Env:RETAILOS_BOOTSTRAP_PASSWORD
```

The development profile uses a temporary signing key if `JWT_SECRET` is absent, so restarting invalidates prior access tokens. For deployment, configure `JWT_SECRET` as a Base64-encoded secret containing at least 32 cryptographically random bytes. The production profile requires HTTPS for the session cookies.

## API and Postman walkthrough

Use a single hostname throughout, such as `http://localhost:8080`, and keep Postman's cookie jar enabled.
Import the [Phase 3 collection](../postman/RetailOS-Phase3.postman_collection.json) and set `adminPassword` and `staffPassword` in your local Postman environment. The collection captures CSRF and access tokens as requests succeed.

| Method and path under `/api/v1/auth` | Request | Expected result |
|---|---|---|
| `GET /csrf` | No body | `200`, cookie and JSON `headerName` and `token` |
| `POST /login` | `storeCode`, `username`, `password` as JSON plus CSRF header | `200`, bearer access token and HttpOnly refresh cookie |
| `GET /me` | `Authorization: Bearer <access token>` | `200`, account ID, store ID, username and roles |
| `POST /register` | Admin bearer token plus `username`, `email`, `firstName`, `password`, `role` as JSON | `201`, ID of the new `STAFF` or `MANAGER` account in the admin's store |
| `POST /refresh` | Refresh cookie and CSRF header | `200`, new access token and replacement cookie |
| `POST /logout` | Refresh cookie and CSRF header | `204`, cookie cleared and refresh family revoked |

First call `/csrf` and copy the returned token into the header whose name the response supplies. Use that header for login, refresh and logout. Log in with store code `MAIN` and username `admin`. Use the returned `accessToken` in Postman's Bearer Token authorization tab. The access token lasts 10 minutes and remains usable through its expiry after logout. The refresh family expires seven days after login, and reuse of a rotated token revokes that family. Clients should send only one refresh request at a time.

Invalid credentials and invalid refresh tokens return `401`. A missing CSRF token or insufficient role returns `403`. Invalid registration data returns `400`, and duplicate usernames or emails return `409`.

## Verification

```powershell
$env:RETAILOS_TEST_MYSQL = 'true'
.\mvnw.cmd test
Remove-Item Env:RETAILOS_TEST_MYSQL
```

The opt-in integration test uses the configured local MySQL instance and rolls back its test rows.

Interview practice: Why keep the access token short-lived? Why hash refresh tokens at rest? Why does refresh rotation need a transaction? Why do cookie-backed endpoints need CSRF protection?
