# ShopPOS — Cashier + Inventory for a small shop

Spring Boot 4 + Thymeleaf + HTMX point-of-sale with stock tracking. H2 file DB (dev), PostgreSQL-ready (prod).

## Run

```bash
./mvnw spring-boot:run        # dev profile, H2 file DB at ./data/shoppos
open http://localhost:8080
```

Default admin in dev: **admin / admin123** (from `application-dev.yml`).

Diagrams and design docs (architecture, use cases, flows, data model, security): see [docs/](docs/README.md).
Dev sample data adds cashier **cashier1 / cashier123** and 15 products across 4 categories.
In production, `APP_ADMIN_PASSWORD` is required (the app refuses to start otherwise) and cannot be `admin123`.
Prod: PostgreSQL — set `PROD_DB_URL`, `PROD_DB_USER`, `PROD_DB_PASSWORD`, `APP_ADMIN_PASSWORD`, then `./mvnw spring-boot:run -Dspring-boot.run.profiles=prod`. Deploy note: production must set `SPRING_PROFILES_ACTIVE=prod`; the app refuses to start with no profile.

## Tests

`./mvnw clean verify` runs the full suite. The PostgreSQL query tests use Testcontainers and need Docker; without Docker they are skipped, so before merging check that the CI log shows `Skipped: 0`.

`verify` also fails when:

- **test coverage drops** below 88% of lines or 75% of branches (JaCoCo). Open `target/site/jacoco/index.html` to see which lines no test runs.
- **SpotBugs finds a bug pattern.** Fix it; only if it is not a bug, add it with the reason to `spotbugs-exclude.xml`.

## Deploying to production

For the first start on a new server, follow [docs/launch.md](docs/launch.md) step by step. The points below are the rules behind it.

1. Profile: set `SPRING_PROFILES_ACTIVE=prod`. The app refuses to start without a profile.
2. Environment variables: `PROD_DB_URL`, `PROD_DB_USER`, `PROD_DB_PASSWORD`, `APP_ADMIN_PASSWORD` (required, must not be `admin123`) and optionally `APP_ADMIN_USERNAME`. `SESSION_COOKIE_SECURE` defaults to `true`; set it to `false` only for a plain-HTTP local test. `SESSION_PERSISTENT` and `SESSION_STORE_DIR` keep logins and carts over a restart; make the folder private first, see [docs/security.md](docs/security.md#keeping-logins-over-a-restart).
3. HTTPS: the app does not terminate TLS. Put it behind a reverse proxy (nginx, Caddy, ...) that terminates HTTPS, sends `X-Forwarded-Proto` and `X-Forwarded-Host`, overwrites any `X-Forwarded-*` headers sent by clients and adds HSTS. Do not expose the app port directly to the network.
4. One instance only: carts and login lockouts live in memory. Do not run two copies. A restart resets the login lockouts. It also logs everybody out and empties the carts, unless `SESSION_PERSISTENT=true` and the app was stopped normally.
5. Backups: run `scripts/backup.sh` nightly. It encrypts each backup and copies it to a second place; the private key stays off the server. Set `APP_BACKUP_STATUSFILE` so the dashboard can warn when the last good backup is too old, and test restores with `scripts/restore-check.sh`. See [docs/backup.md](docs/backup.md).
6. Database: Flyway creates and updates the schema on startup. Never edit an applied migration; add a new `V<n>__name.sql`.
7. Logs: watch for `Login failure limit reached for user ...` (5 failures: a cashier is locked, an admin throttled), `Possible guessing against user ...` (more than 100 failed logins in a window), `Expired N session(s) for user ...` (a user was cut off) and `Admin action: ...` (user created, password reset, user enabled or disabled).
8. Updates: Dependabot opens weekly pull requests. Merge only when CI is green and review Spring Boot upgrades by hand.
9. GitHub settings (once): protect `main` (pull request required, status check `verify` required, no force pushes) and keep CodeQL on.
10. Admin lockout: admins are never locked out. After 5 failures they are throttled instead: the wait starts at 5 s and doubles after each further failure (up to 5 minutes), and the count resets 10 minutes after the 5th failure. During an attack an admin can still sign in from a browser they used before (known browsers have a separate counter via the `SHOPPOS_DEVICE_<userId>` cookie); a new browser may have to wait up to 5 minutes per attempt. Keep a spare admin account with a non-obvious username so a second admin can reset the first one's password; restarting the app clears all in-memory locks.
11. Password policy: cashiers need 8+ characters and admins need 12+ (max 72 bytes); passwords equal to or containing the username, common passwords, repeated characters, and simple sequences are rejected when setting or changing a password (existing stored passwords are not re-checked).
12. Audit log: logins, user admin actions, password changes, items taken out of the cart, discounts, sale voids, sale returns, and product/stock changes are recorded in `audit_log` (append-only from the app; no client IP or secrets; `LOGIN_SUCCESS`, `LOGIN_FAILED` and `LOGIN_LIMIT_REACHED` rows are purged after 90 days, `CART_...` rows after 365). Admins can view it read-only at `/admin/audit`.
13. Health check: monitors can call `GET /actuator/health` (no login; returns only the status, `"status":"UP"` or 503 `"status":"DOWN"`, and no details); the reverse proxy may keep it internal-only.

## Project structure

```
src/main/java/com/example/shoppos/  (package by feature)
  common/    small helpers that use no other package: money/date formatting, exceptions, toasts
  web/       what applies to every page: security config, error pages, current user
  user/      User entity, roles, login protection, admin seed
  sample/    sample data for the dev profile
  product/   Product + Category: entities, services, controllers, forms
  inventory/ StockMovement, manual adjustments, movement history
  sale/      Sale/SaleItem, session cart, one-tx checkout + void, POS, receipts, history
  dashboard/ Admin dashboard (today's sales, low stock, top 5, warnings)
  selfcheck/ nightly check that stock, sales and closings add up
  report/    Profit report + end-of-day closing (admin)
  day/       The rule that nothing changes on a closed day
  audit/     audit_log recording (logins, user admin, voids, product/stock changes) + nightly login purge
src/main/resources/
  db/migration/V1..V8, V10, V11, V13   Flyway schema (portable H2/PostgreSQL SQL); next change is V14
  db/postgresql, db/h2       V9, V12: SQL for one database only (locks on PostgreSQL)
  templates/                 Thymeleaf pages + fragments (layout, icons, POS)
  static/                    app.css (local Tailwind build), app.js, vendored htmx, Inter font
scripts/build-css.sh         rebuilds CSS via the Tailwind standalone CLI (no CDN at runtime)
scripts/backup.sh            saves an encrypted PostgreSQL backup with checksum, copies it to a second place and prunes old ones
scripts/restore-check.sh     verifies a backup by restoring it into a temporary database and dropping it
```

Currency: `app.currency` (default EGP); all money is BigDecimal scale 2. Sales and stock adjustments run
in one transaction with optimistic locking; every change writes a stock movement record.
