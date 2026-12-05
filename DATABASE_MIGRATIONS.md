# Database migrations

Since `feature/v2-api`, the database schema is changed only by versioned SQL scripts in
`src/main/resources/db/migration`, run by Flyway when the application starts. Hibernate no longer
creates or alters tables (`ddl-auto=update` is gone); it checks at start-up that the tables match the
code and refuses to start if they do not.

## First deployment on the existing database

1. **Back up the database** (`mysqldump --single-transaction --routines myservers > backup.sql`).
2. Optional but recommended: restore the backup into a scratch database and start the new version
   against it once (`DB_URL=jdbc:mysql://…/scratch`). If it starts, the real deployment will too.
3. Deploy and start the application. Flyway then:
   - creates the `flyway_schema_history` table,
   - records the existing schema as version 1 (`BASELINE`) without running `V1__baseline.sql`,
   - runs the later scripts (`V2__…` to `V5__…`) in order.
4. Check the log for `Successfully applied N migrations` and that the application started.

If Hibernate refuses to start because a column differs from the code (`Schema-validation: …`), the
production schema has drifted from what the code expects. Start with `JPA_DDL_AUTO=none` to get the
site back, then send the error message to a developer so a migration can align that column.

## What the migrations do

| Version | Content |
|---|---|
| V1 | Baseline: the schema of the deployed version, generated from its entities. Only run on an empty database. |
| V2 | Enum columns become `VARCHAR` (MySQL `ENUM` columns had to be altered for every new value, which never happened, so new values failed with "Data truncated"); duplicate notification deliveries removed and a unique constraint added. |
| V3 | Wallet ledger: table `wallet_entries`; `users.balance` becomes `DECIMAL(14,3)` (exact millimes, FLOAT values rounded); one `OPENING` entry per customer with their balance at that moment; the legacy `user_balances` mirror is set to the real balance. |
| V4 | Prices, costs, the top-up history (`balance_change_history`), the `user_balances` mirror and discount percentages become `DECIMAL` (amounts `DECIMAL(14,3)`, percentages `DECIMAL(6,3)`); FLOAT values are rounded to 3 decimals (12.30000019 becomes 12.300). Discounts above 100 % are set to 100 %, which is how they always counted. |
| V5 | `users.deleted_at`: deleting an account marks it (kept for purchases and the ledger, refused at sign-in whatever its role) instead of only disabling it. Accounts deleted before this version stay "disabled" and reappear in the users screen with that status. |

After V3, `GET /api/v1/users/admin/wallet/check` lists the accounts whose balance is not the sum of
their entries. It must stay empty; anything listed means a balance was changed outside
`WalletService` (for example by hand in SQL).

The hand-written scripts that existed before Flyway are kept in `db/legacy` for reference. They are
not migrations and never run.

## Adding a migration

- New file `V<next number>__what_it_does.sql`. Never edit a script that has been deployed: Flyway
  checks their checksums and refuses to start if one changed.
- Write MySQL 8 SQL. Change the entities in the same commit.
- Run the migration tests (below) before committing.

## Migration tests

`EmptyDatabaseMigrationTests` builds a database from scratch; `ExistingDatabaseMigrationTests` starts
from a database shaped like production (created before migrations, with the hand-made changes and
some data) and checks the baseline, every migration and the data they move. Both need a MySQL or
MariaDB server on which they may **drop and create** the databases `ms_migration_empty` and
`ms_migration_existing`, so never point them at a production server:

```bash
MIGRATIONS_DB_URL=jdbc:mysql://127.0.0.1:3306/ MIGRATIONS_DB_USER=root MIGRATIONS_DB_PASSWORD=… \
  mvn test -Dtest='*MigrationTests'
```

Without `MIGRATIONS_DB_URL` they are skipped; the rest of the suite uses an in-memory H2 database.
