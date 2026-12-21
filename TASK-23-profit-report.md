# TASK-23 — Profit report (admin)

Branch: `profit-report` (from `origin/main`, AFTER TASK-22 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
The owner can see revenue on the dashboard but not profit. Since V3 every sale line stores `unit_cost` (the product's cost price at the moment of sale), so profit for a period can now be computed. Lines sold before V3 have `unit_cost = NULL` = UNKNOWN cost (not zero) and must be reported honestly.

## What the page shows
URL `GET /admin/reports/profit?from=YYYY-MM-DD&to=YYYY-MM-DD` (admin only — `/admin/**` is already admin-only in `SecurityConfig`; do NOT change `SecurityConfig`).
- Defaults when a date is missing: `from` = first day of the current month, `to` = today, both from the injected `Clock` (shop time zone). The range is whole days: `[from 00:00, to+1 00:00)`, exactly like `SaleController.list`.
- `from` after `to` → no figures; show the message "The start date must be on or before the end date." on the page (HTTP 200). A non-date value (e.g. `from=abc`) must not give a 500 page (the existing `MethodArgumentTypeMismatchException`/binding handling, or a binding error shown on the page, are both fine — say which).
- Only `COMPLETED` sales count. `VOIDED` sales are excluded everywhere.

**Totals (cards at the top):**
| Figure | Definition |
|---|---|
| Sales | number of completed sales in the range |
| Revenue | `sum(sales.total)` — what customers paid, after discounts |
| Discounts given | `sum(sales.discount_amount)` |
| Cost of goods | `sum(sale_items.quantity * sale_items.unit_cost)` over lines whose `unit_cost` is NOT NULL |
| Gross profit | Revenue − Cost of goods |
| Margin | Gross profit ÷ Revenue × 100, 1 decimal, HALF_UP; show "—" when Revenue is 0 |

If any line in the range has `unit_cost IS NULL`, show a warning above the totals: "N sale lines in this period were sold before cost prices were recorded. Their cost is unknown and not included, so profit is shown higher than it really is." (N = number of such lines.)

**By product (table below):** one row per `sale_items.product_id` (+ `product_name` snapshot, grouped like `SaleItemRepository.findTopProducts`), columns: product, quantity sold, sales (`sum(line_total)`, before sale-level discounts), cost (known lines only), profit (sales − cost), margin. Rows with at least one unknown-cost line show "cost partly unknown" in the cost cell next to the amount. Sort by profit descending, at most 50 rows; under the table: "Product figures are before sale-level discounts (Discounts given: X). Top 50 by profit." Empty range → "No completed sales in this period."

All money is `BigDecimal` scale 2, HALF_UP, formatted with `@fmt.money(...)`. Never `double`.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/report/ProfitReportController.java` (NEW)
- `src/main/java/com/example/shoppos/report/ProfitReportService.java` (NEW, `@Transactional(readOnly = true)`, takes `Clock`)
- `src/main/java/com/example/shoppos/sale/SaleRepository.java` and `src/main/java/com/example/shoppos/sale/SaleItemRepository.java` (new query methods only)
- `src/main/resources/templates/report/profit.html` (NEW, uses `fragments/layout`)
- `src/main/resources/templates/fragments/layout.html` (one new admin nav link only: "Profit", icon `trending`, active when `currentPath.startsWith('/admin/reports')`, placed after "Sales History"; copy the markup of the existing links)
- `src/test/java/com/example/shoppos/report/ProfitReportServiceTest.java` (NEW)
- `src/test/java/com/example/shoppos/report/ProfitReportControllerTest.java` (NEW)
- `src/test/java/com/example/shoppos/common/PostgresFilterQueriesTest.java` (new tests for the new queries only)
- `docs/use-cases.md`, `docs/architecture.md`, `docs/security.md` (ONLY the edits under "Docs")
- `TASK-23-profit-report.md` (this file)
- NO change to `pom.xml`, `application*.yml`, migrations, entities, `SecurityConfig`, other templates, `app.css`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- Do not start the app against `data/`. For a browser check use a temp DB outside the repo (DB-RULES.md).

## Implementation rules
- Aggregates in JPQL (or portable native SQL) — do NOT load every sale into memory. Wrap sums in `coalesce(..., 0)`. Count unknown-cost lines with `sum(case when si.unitCost is null then 1 else 0 end)` or a separate count query.
- Dates are always set before querying (defaults applied in the service), so no optional-null filters are needed. If you do add any optional filter, follow DB-RULES.md (typed casts) and test it on PostgreSQL.
- Do not combine `Pageable` with a collection fetch (DB-RULES.md). Use `PageRequest.of(0, 50)` on the grouped product query.
- Template: use ONLY CSS classes that already appear in existing templates (`app.css` is prebuilt; new Tailwind classes have no style). Copy the card/table markup from `dashboard/dashboard.html` and `sale/list.html`. The date filter is a GET form like the one in `sale/list.html`.
- No inline `<script>` or `style=` attributes (the CSP blocks them).

## Tests
`ProfitReportServiceTest` (`@SpringBootTest`, `@ActiveProfiles("test")`, `@Transactional`; create users/products/sales through the real services like `SaleServiceTest`; use `JdbcTemplate` to move a sale's `created_at` or set a line's `unit_cost` to NULL):
- One sale: 2 × product (sell 10.00, cost 6.00) + 1 × product (sell 5.00, cost 2.00), no discount → revenue 25.00, cost 14.00, profit 11.00, margin 44.0.
- A 10% percent discount on that sale → revenue 22.50, discounts 2.50, cost 14.00, profit 8.50, margin 37.8; product rows still show sales 20.00 and 5.00.
- A voided sale in the range is excluded from every figure.
- A sale whose `created_at` is moved to the day before `from` is excluded; one at `to` 23:59 is included.
- A line with `unit_cost` set to NULL → excluded from cost, unknown-line count = 1, its product row is flagged partly unknown.
- No sales → zeros, margin "—"/null, empty product list.
- Defaults: no dates → `from` = first of month and `to` = today of a FIXED clock (inject a fixed `Clock` bean in the test).
`ProfitReportControllerTest` (MockMvc):
- Cashier → 403. Anonymous → redirect to login. Admin → 200, view `report/profit`.
- `from=2026-05-10&to=2026-05-01` → 200 with "The start date must be on or before the end date."
- `from=abc` → not 500.
- The admin nav shows a "Profit" link; a cashier's page does not.
`PostgresFilterQueriesTest`: each new repository query runs on PostgreSQL and returns the expected sums for a small fixture (include one NULL `unit_cost` line).
- Write the first service test before the code exists and record that it fails to compile or fails.

## Docs
- `docs/use-cases.md`: add `UC18 Profit report` to the overview diagram (back office column, after UC17, extend the `~~~` chain) and a row in the back-office table (URL, what it shows, rules: completed sales only, unknown costs excluded and warned, product rows before sale discounts). In "Not supported yet" remove nothing else.
- `docs/architecture.md`: add the `report` package to the package table (and to the layers diagram's service box as `ProfitReportService`).
- `docs/security.md`: in the "Who can open which URL" table, add the profit report to the admin-only row.
- Check the Mermaid blocks still render (`mmdc` if available; otherwise say you could not check).

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), the report lists the numbers from the first two service tests, and says which CSS classes the page reuses.

## Out of scope (list as follow-ups, do not do)
Per-day or per-cashier breakdown, CSV export, charts, VAT, caching, allocating sale-level discounts to products, a profit card on the dashboard.
