# Phase 1 — architecture and project setup

## A. Objective

Create a secure, repeatable foundation that compiles on Java 21, starts against
MySQL 8, migrates its schema with Flyway, documents its API, and exposes a tested
health endpoint.

## B. Required dependencies

| Dependency | Phase 1 purpose |
|---|---|
| Spring Web | REST endpoints and embedded Tomcat |
| Spring Data JPA | persistence foundation for later modules |
| Bean Validation | request/domain validation foundation |
| Spring Security | fail-closed route policy |
| Actuator | operational health and info endpoints |
| Flyway Core + MySQL | versioned MySQL migrations |
| MySQL Connector/J | JDBC driver |
| springdoc OpenAPI | generated API spec and Swagger UI |
| Lombok | available for later boilerplate reduction; not required by core code |
| JUnit 5 / Spring Test | executable API contract test |

Libraries for JWT, PDF, Excel, SSE, and Gemini are added in the phase that uses
them. This keeps the dependency graph auditable and avoids unused libraries.

## C. Spring Initializr configuration

Use these values if recreating the base project manually:

| Field | Value |
|---|---|
| Project | Maven |
| Language | Java |
| Spring Boot | 3.5.16 |
| Group | `com.retailos` |
| Artifact | `retailos-backend` |
| Name | RetailOS Backend |
| Package | `com.retailos` |
| Packaging | Jar |
| Java | 21 |

Spring Initializr dependencies: Spring Web, Spring Data JPA, Validation, Spring
Security, Actuator, Flyway Migration, MySQL Driver, Lombok, and DevTools.
Springdoc and `flyway-mysql` are declared directly in `pom.xml`.

## D. Folder structure

Current Phase 1 files:

```text
RetailOS/
|-- backend/
|   |-- .mvn/wrapper/maven-wrapper.properties
|   |-- mvnw
|   |-- mvnw.cmd
|   |-- .env.example
|   |-- pom.xml
|   +-- src/
|       |-- main/
|       |   |-- java/com/retailos/
|       |   |   |-- RetailOsApplication.java
|       |   |   |-- common/health/
|       |   |   +-- config/
|       |   +-- resources/
|       |       |-- application.yml
|       |       |-- application-dev.yml
|       |       |-- application-prod.yml
|       |       +-- db/migration/V1__create_store_settings.sql
|       +-- test/java/com/retailos/common/health/HealthControllerTest.java
|-- database/
|   +-- setup/01-create-database.sql
|-- docs/
|   |-- ARCHITECTURE.md
|   +-- PHASE_01.md
|-- frontend/README.md
+-- postman/RetailOS-Phase1.postman_collection.json
```

The complete planned feature/package tree is in [ARCHITECTURE.md](ARCHITECTURE.md).

## E. Source code and migration

Important entry points:

- `backend/pom.xml`: Java 21 build and dependency management.
- `RetailOsApplication.java`: application bootstrap.
- `SecurityConfiguration.java`: public allow-list and deny-by-default rule.
- `HealthController.java`: `GET /api/v1/health`.
- `application*.yml`: common, development, and production configuration.
- `V1__create_store_settings.sql`: first immutable Flyway migration.
- `01-create-database.sql`: one-time database creation.

Never edit an applied Flyway migration. Add `V2__...sql`, `V3__...sql`, and so on.
Telugu: *ఒకసారి migration database కి apply అయిన తర్వాత ఆ file మార్చకండి; కొత్త
version migration create చేయాలి.*

## F. Exact Windows 11 commands

### 1. Fix Java 21 for the current PowerShell window

This machine currently has `JAVA_HOME` pointing to JDK 17 even though `java` on
`PATH` is JDK 21. Run:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
& "$env:JAVA_HOME\bin\java.exe" -version
```

To persist it for future terminals:

```powershell
[Environment]::SetEnvironmentVariable(
  'JAVA_HOME',
  'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot',
  'User'
)
```

Close and reopen STS/PowerShell after the persistent change.

### 2. Create the database and development user

```powershell
mysql -u root -p
```

Enter the MySQL root password, then run:

```sql
SOURCE D:/RetailOS/database/setup/01-create-database.sql;
CREATE USER IF NOT EXISTS 'retailos_app'@'localhost'
  IDENTIFIED BY 'choose-a-strong-local-password';
GRANT ALL PRIVILEGES ON retailos.* TO 'retailos_app'@'localhost';
FLUSH PRIVILEGES;
EXIT;
```

`GRANT ALL` is acceptable for a local learning database because the application
runs Flyway migrations. Production should use a separate migration identity and a
least-privilege runtime identity.

### 3. Create local configuration

```powershell
cd D:\RetailOS\backend
Copy-Item .env.example .env
notepad .env
```

Replace only `DB_PASSWORD` with the password chosen above. The `.env` file is
ignored by Git.

### 4. Build and test

```powershell
cd D:\RetailOS\backend
.\mvnw.cmd clean test
```

The wrapper downloads Maven 3.9.15 automatically on first use; a global Maven
installation is not required.

## G. Configuration

- `dev` is the default profile and reads local MySQL settings.
- `prod` requires explicit `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` variables.
- Hibernate uses `ddl-auto: validate`; it never creates the schema.
- Flyway owns schema changes and has `clean` disabled.
- JDBC and Hibernate use UTC; the store setting keeps `Asia/Kolkata` for display.
- only `health` and `info` Actuator endpoints are exposed.
- CORS accepts the two local frontend origins from `.env.example`.

## H. Run the application

```powershell
cd D:\RetailOS\backend
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.9.10-hotspot'
.\mvnw.cmd spring-boot:run
```

Startup is successful when Flyway reports migration version 1 and Tomcat reports
port 8080. Stop with `Ctrl+C`.

To build and run the packaged jar:

```powershell
.\mvnw.cmd clean package
& "$env:JAVA_HOME\bin\java.exe" -jar .\target\retailos-backend-0.1.0-SNAPSHOT.jar
```

## I. Postman and terminal verification

Import `postman/RetailOS-Phase1.postman_collection.json`. The collection includes
the application health, Actuator health, and OpenAPI requests.

Equivalent PowerShell commands:

```powershell
Invoke-RestMethod http://localhost:8080/api/v1/health |
  ConvertTo-Json -Depth 5

Invoke-RestMethod http://localhost:8080/actuator/health |
  ConvertTo-Json -Depth 5

Invoke-WebRequest http://localhost:8080/v3/api-docs |
  Select-Object -ExpandProperty Content
```

Open `http://localhost:8080/swagger-ui.html` in a browser.

## J. Expected output

`GET /api/v1/health` returns HTTP 200:

```json
{
  "status": "UP",
  "application": "retailos-backend",
  "phase": "PHASE_1",
  "timestamp": "2026-12-17T11:30:00Z"
}
```

The timestamp changes on each request. `GET /actuator/health` returns `UP` only
when the application, MySQL connection, and Flyway startup are healthy.

Verify the migration in MySQL:

```sql
USE retailos;
SELECT installed_rank, version, description, success
FROM flyway_schema_history;
SELECT store_code, store_name, timezone
FROM store_settings;
```

## K. Common errors and solutions

| Error | Cause | Fix |
|---|---|---|
| `release version 21 not supported` | Maven is using JDK 17 | set `JAVA_HOME` to the JDK 21 path above |
| `Access denied for user` | wrong MySQL user/password | update `backend/.env` and recheck the grant |
| `Communications link failure` | MySQL is stopped or port differs | start MySQL80 and verify port 3306 |
| `Unknown database 'retailos'` | bootstrap SQL was not run | run `01-create-database.sql` |
| `Flyway checksum mismatch` | an applied migration was edited | restore it; add a new versioned migration |
| port 8080 already in use | another process owns the port | set `SERVER_PORT=8081` in `.env` |
| Swagger returns 403 | URL is outside the public allow-list | use exactly `/swagger-ui.html` or `/v3/api-docs` |

## L. Interview questions

1. Why use a modular monolith before microservices?
2. Why must Flyway own DDL when Hibernate uses `validate`?
3. What is the difference between liveness and database-aware health?
4. Why is `open-in-view` disabled?
5. Why use separate development and production profiles?
6. Why is a CORS rule not an authorization rule?
7. What does deny-by-default security prevent?
8. Why inject a `Clock` instead of calling `Instant.now()` directly?
9. Why should an applied Flyway migration remain immutable?
10. How will `store_id` make multi-store evolution safer?

## M. Phase completion checklist

- [x] Java 21 / Spring Boot 3.5 Maven project created
- [x] Maven Wrapper added
- [x] MySQL bootstrap script added
- [x] externalized secrets documented
- [x] Flyway V1 migration added
- [x] application/dev/prod configuration added
- [x] fail-closed Spring Security foundation added
- [x] application and Actuator health endpoints added
- [x] OpenAPI and Swagger UI added
- [x] Postman Phase 1 collection added
- [x] health contract unit test passes
- [x] local MySQL startup, Flyway migration, and live endpoint verification

Next is Phase 2: the complete relational model, constraints, indexes, Mermaid ER
diagram, and versioned migrations for the remaining tables.

