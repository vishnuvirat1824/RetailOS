# Phase 14 — Regression tests and hardening

The regression suite covers the Java API, MySQL workflows and an Edge browser smoke test. Browser and database tests use isolated fixtures. The Gemini transport uses a stub, and payments run through the simulated gateway.

## Changes

- Cookie-authenticated login, refresh and logout share the same Spring Security path matchers for access and CSRF checks.
- The asynchronous dispatch exception applies to the notification stream route.
- The JWT decoder rejects access tokens at their expiry and requires an expiry claim.
- Payment and refund timestamps are read as database epoch values, preserving the instant when the database and application use different timezones.
- The health API and Actuator read the current project phase from the same property.

## Run on Windows

Start MySQL and use the database settings in `backend/.env`. For headless browser verification, install Playwright in the frontend test environment or configure `RETAILOS_BROWSER_PACKAGES` as described in [Phase 13](PHASE_13.md).

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
$env:RETAILOS_TEST_MYSQL = 'true'
$env:RETAILOS_TEST_BROWSER = 'true'
$env:RETAILOS_BROWSER_EXECUTABLE = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
.\mvnw.cmd -B clean package
Remove-Item Env:RETAILOS_TEST_MYSQL, Env:RETAILOS_TEST_BROWSER
```

JUnit and browser results are under `backend/target/surefire-reports`. Phase 15 covers deployment and portfolio documentation.
