# CLAUDE.md — shop-pos

Cashier + inventory POS for a small shop: Spring Boot 4.2, Java 21, Thymeleaf + HTMX, Flyway.
H2 file DB in dev/test, PostgreSQL in prod. Package by feature under `src/main/java/com/example/shoppos/`.
See README.md for running, deploying and the project layout.

## Rules (always apply)
@WORKING-PRINCIPLES.md
@DB-RULES.md

Where these rules say "task" or "Files in scope" and there is no TASK file, read: the user's request and
the files it needs. If the requested change needs another file, edit it and name it in the report; this
replaces "STOP and report" in WORKING-PRINCIPLES.md, section 3. Ask first if it goes beyond the request.

`RULES.md` and `AWAY-MODE.md` are written for the Antigravity agent (Turbo mode) and stay in force for it;
their workflow and mode settings just do not apply to Claude Code. These limits from them do:
- Never touch `data/` (the dev H2 database) or any `*.mv.db` file.
- Never edit an applied migration. The next schema change is `V9__<name>.sql`.
- No new dependencies in `pom.xml` unless the user allows it by name.
- No `git push`, force push, `reset --hard`, `clean`, `rebase` or branch deletion unless the user asks.
  Work on a branch, never directly on `main`.

## Build and test
- `./mvnw clean verify` runs everything. It must pass before a change is called done.
- `verify` includes JaCoCo limits (lines 88%, branches 75%) and SpotBugs. Never lower a limit or add to
  `spotbugs-exclude.xml` just to make it pass; write the test or fix the code.
- The PostgreSQL tests (`PostgresFilterQueriesTest`, `LastAdminPostgresTest`, Testcontainers) need Docker running; without it they
  are skipped. CI fails on any skipped test, so a run with skips is not a full pass. Say so if Docker was off.

## Facts that are easy to get wrong
- Money is `BigDecimal` scale 2, HALF_UP. Never `double`/`float`.
- Carts and login lockouts live in memory: one app instance only. Logins and carts can survive a normal restart (`SESSION_PERSISTENT`), lockouts do not.
- `sale_items.unit_cost` is the cost at the time of sale; rows from before V3 are NULL (unknown), not zero.
- Times use the `Africa/Cairo` zone via the injected `Clock` (`app.timezone`).
- The dev profile sets `max-cashier-discount-percent: 100`, so the 20% cashier cap only shows in tests and prod.
