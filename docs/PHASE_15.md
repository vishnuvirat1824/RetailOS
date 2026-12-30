# Phase 15 deployment runbook

## Build the release

From the repository root, build using Java 21. Run from **backend** so the wrapper
finds its project and, for local runs, Spring Boot finds **backend/.env**.

```powershell
cd backend
.\mvnw.cmd -B clean package
```

```bash
cd backend
bash ./mvnw -B clean package
```

The output is **backend/target/retailos-backend-0.1.0-SNAPSHOT.jar**. The HTML,
CSS, JavaScript, and Bootstrap dependency ship with the JAR.

## Configure MySQL and production secrets

Create the database using [the SQL bootstrap](../database/setup/01-create-database.sql).
Create a MySQL login restricted to the application host with
**SELECT, INSERT, UPDATE, DELETE** grants on the RetailOS database. Create a
separate migration login scoped to the same database with the DDL and DML grants
needed by the Flyway scripts. Supply **SPRING_FLYWAY_USER** and
**SPRING_FLYWAY_PASSWORD** to use that login during startup. Set
**SPRING_FLYWAY_URL** explicitly if the migration endpoint differs. If migrations
are applied in a separate release step, use **RETAILOS_RUN_MIGRATIONS=false** on
the deployed instance. Hibernate still validates the schema.
[Spring Boot Flyway configuration](https://docs.spring.io/spring-boot/3.5/how-to/data-initialization.html)

Copy [the environment template](../deploy/retailos.env.example) to a private
configuration file on the host. Generate a signing key with **openssl rand -base64 32**.
Set **DB_URL**, **DB_USERNAME**, **DB_PASSWORD**, and **JWT_SECRET**. If using
the template's **sslMode=VERIFY_IDENTITY**, use the database certificate's
hostname and make its issuing CA trusted by the Java runtime. Put the optional
**GEMINI_API_KEY** in the same private file if you enable the assistant.

For a new database, set **RETAILOS_BOOTSTRAP_PASSWORD** during first startup.
Sign in over HTTPS with store **MAIN**, username **admin**, and that password.
Remove the bootstrap value once the first login succeeds, then restart.

## Install on a Linux host

The supplied examples use systemd and an Nginx installation that reads
**/etc/nginx/conf.d/*.conf**. Install Java 21 at **/usr/bin/java** and provision
the DNS entry and certificate for your hostname before enabling the proxy.

From the repository root, run the following on the host or after copying the
release files there:

```bash
sudo useradd --system --user-group --no-create-home --shell /usr/sbin/nologin retailos
sudo install -d -m 0755 /opt/retailos
sudo install -d -m 0700 /etc/retailos
sudo install -m 0644 backend/target/retailos-backend-0.1.0-SNAPSHOT.jar /opt/retailos/retailos.jar
sudo install -m 0600 deploy/retailos.env.example /etc/retailos/retailos.env
sudoedit /etc/retailos/retailos.env
sudo install -m 0644 deploy/retailos.service /etc/systemd/system/retailos.service
sudo systemctl daemon-reload
sudo systemctl enable --now retailos
```

Install the proxy example, then replace **retail.example.com** and the
certificate paths with your deployed values:

```bash
sudo install -m 0644 deploy/retailos.nginx.conf /etc/nginx/conf.d/retailos.conf
sudoedit /etc/nginx/conf.d/retailos.conf
sudo nginx -t
sudo systemctl reload nginx
```

Port 8080 stays on loopback. Nginx redirects HTTP to HTTPS, sets forwarded
headers, and disables response buffering for SSE. With another proxy, adapt
these settings to its trusted header and streaming behavior.
[Nginx proxy documentation](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)

## Verify and operate

- From the host, run **curl -fsS http://127.0.0.1:8080/actuator/health** and expect
  **UP** with the configured MySQL connection. Check logs with
  **sudo journalctl -u retailos -n 100**.
- From a client, request **https://your-hostname/api/v1/health** and confirm
  **PHASE_15**. Open the workspace, sign in, and check that the notifications
  connection stays open and delivers an event during a test transaction.
- In production, Swagger is disabled by default and anonymous requests to
  protected APIs receive 401. Keep deployment secrets outside the repository.
- Before an upgrade, retain the previous JAR and back up MySQL. If a deployment
  applied a schema change, check schema compatibility before restarting the previous
  JAR. Use the tested database restore procedure if the schema is incompatible.

To exercise the packaged application locally, use Node.js 22 with a development
or test database configured in **backend/.env**. The smoke test selects a
loopback port and can apply Flyway migrations to the configured database.

```powershell
cd backend
node ../deploy/smoke.cjs target/retailos-backend-0.1.0-SNAPSHOT.jar
```

This checks health, static frontend assets, anonymous access, disabled Swagger,
and the production CSRF cookie and logout behavior. Verify public TLS and SSE
through the proxy separately on the target host.

## Publish to GitHub

Create an empty repository under your GitHub account. From the workspace root:

```bash
git init -b main
git add .
git status --short
git diff --cached --stat
git commit -m "Build RetailOS through Phase 15"
git remote add origin https://github.com/YOUR-ACCOUNT/YOUR-REPOSITORY.git
git push -u origin main
```

Before committing, confirm the staged list excludes private environment files,
credentials, and generated customer documents. Open the **Actions** tab after
pushing and check the **RetailOS CI** run. It provisions a disposable MySQL
service, and a successful run publishes the executable JAR. The workflow runs
verification only. Deploy the reviewed JAR using the host steps above.
[GitHub Actions and Maven](https://docs.github.com/en/actions/tutorials/build-and-test-code/java-with-maven)

## Hosted portfolio demo

The root Dockerfile packages the existing Java application for container hosts.
On Render, create a Docker web service using the repository root and choose the
Free instance. Set the health check path to **/actuator/health**. The container
uses the platform's **PORT** and binds to all interfaces inside the container.
Render terminates public HTTPS.
[Render web services](https://render.com/docs/web-services)

Provision a dedicated MySQL database for the demo. One free testing option is
Clever Cloud's MySQL DEV plan, subject to availability. Configure the service's
private **DB_URL**, **DB_USERNAME**, **DB_PASSWORD**, and **JWT_SECRET** with
the database provider's verified TLS settings. If the provider uses a private
CA, add the trusted public CA certificate as the Render secret file
**mysql-ca.pem**. The container applies that CA to MySQL Connector/J. Prefer
**VERIFY_IDENTITY** when the certificate matches the database hostname. Use
**VERIFY_CA** with the dedicated cluster CA for certificates without a matching
DNS name. Replace the file and redeploy if the provider rotates its CA.
Use synthetic data and follow
the first-login steps above if the demo needs an administrator.
[Clever Cloud MySQL plans](https://www.clever.cloud/developers/doc/deploy/databases/mysql/)
