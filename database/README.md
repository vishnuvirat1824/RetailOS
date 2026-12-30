# RetailOS database setup

The application uses MySQL 8 and Flyway. The setup script creates only the empty
`retailos` database; Flyway creates versioned tables when Spring Boot starts.

## Local development

```powershell
mysql -u root -p
```

Then:

```sql
SOURCE D:/RetailOS/database/setup/01-create-database.sql;
CREATE USER IF NOT EXISTS 'retailos_app'@'localhost'
  IDENTIFIED BY 'choose-a-strong-local-password';
GRANT ALL PRIVILEGES ON retailos.* TO 'retailos_app'@'localhost';
FLUSH PRIVILEGES;
EXIT;
```

Copy `backend/.env.example` to `backend/.env` and use the same local password.
Do not put that password in a committed SQL or YAML file.

For production, run Flyway with a dedicated migration identity and give the
application identity only the DML permissions it requires.

The complete Phase 2 schema, ER diagram, constraints, and index explanations are
documented in [DATABASE_SCHEMA.md](../docs/DATABASE_SCHEMA.md). Flyway migrations
live under `backend/src/main/resources/db/migration`. For production, see the
[deployment runbook](../docs/PHASE_15.md).

