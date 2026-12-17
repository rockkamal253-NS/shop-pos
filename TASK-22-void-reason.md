# TASK-22 — A void needs a typed reason

Branch: `void-reason` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
An admin can void any sale with two clicks and nothing records WHY. The owner wants every void to carry a reason typed by the admin, stored with the sale, shown on the sale page, and written into the stock history. There is NO time limit on voids (owner's decision): do not add one.

## Files in scope (nothing else)
- `src/main/resources/db/migration/V5__sale_void_reason.sql` (NEW)
- `src/main/java/com/example/shoppos/sale/Sale.java` (new field + getter/setter only)
- `src/main/java/com/example/shoppos/sale/SaleService.java` (`voidSale` only)
- `src/main/java/com/example/shoppos/sale/SaleController.java` (`voidSale` only)
- `src/main/resources/templates/sale/detail.html` (the void form and the "voided" notice only)
- `src/main/resources/templates/sale/list.html` (remove the per-row void form only)
- `src/test/java/com/example/shoppos/sale/SaleServiceTest.java`
- `src/test/java/com/example/shoppos/sale/SalesAccessIntegrationTest.java`
- `src/test/java/com/example/shoppos/audit/AuditIntegrationTest.java` (ONLY the two `voidSale` calls and the one `SALE_VOIDED` details assertion, see below)
- `docs/data-model.md`, `docs/use-cases.md`, `docs/flows.md`, `docs/architecture.md`, `docs/README.md`, `docs/security.md`, `README.md`, `CLAUDE.md` (ONLY the exact edits listed under "Docs")
- `TASK-22-void-reason.md` (this file)
- NO change to `pom.xml`, `application*.yml`, `V1`–`V4`, other Java files, other templates, `app.css`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- Do not start the app against `data/`. If you do a browser check, use a temp DB outside the repo (see DB-RULES.md).

## Changes
1. **Migration `V5__sale_void_reason.sql`** (portable SQL, H2 and PostgreSQL):
   `ALTER TABLE sales ADD COLUMN void_reason VARCHAR(255);`
   Nullable on purpose: sales voided before V5 have no reason (NULL = unknown). No backfill, no default.
2. **`Sale`**: `@Column(name = "void_reason", length = 255) private String voidReason;` with `getVoidReason()` / `setVoidReason(String)`.
3. **`SaleService.voidSale(Long saleId, User admin, String reason)`** (keep `@PreAuthorize("hasRole('ADMIN')")` and `@Transactional`):
   - `reason` is trimmed. Null, empty or blank after trim → `BusinessRuleException("A reason is required to void a sale.")`.
   - More than 255 characters after trim → `BusinessRuleException("The reason can be at most 255 characters.")`.
   - Both checks run BEFORE any stock or sale change, so a refused void changes nothing.
   - On success: `sale.setVoidReason(trimmedReason)`, and each `VOID_RESTORE` movement's note is the trimmed reason (replacing today's fixed text "Sale voided by admin"). Reference stays `VOID #<id>`.
   - Everything else (already-voided check, sorted product order, stock restore, `voidedAt`, `voidedBy`) unchanged.
   - **Audit log (added by TASK-14D1, keep it):** `voidSale` already calls `auditService.record(AuditAction.SALE_VOIDED, ...)` after saving. Keep that call and its position, and append the reason to its details: `"total=" + ... + " items=" + ... + " reason=" + trimmedReason` (AuditService truncates details to 1000 characters itself). A refused void must write NO audit row.
4. **`SaleController.voidSale`**: add `@RequestParam(name = "reason", required = false) String reason` and pass it on. `required = false` on purpose, so a missing reason reaches the service and shows the friendly error toast instead of a 400 page. The existing `catch (BusinessRuleException e)` already turns it into `toastError`.
5. **`sale/detail.html`**:
   - In the void form, before the button, add `<input class="input" type="text" name="reason" required maxlength="255" placeholder="Reason for void" aria-label="Reason for void">`. Keep the confirm dialog (`data-confirm`) as it is.
   - In the "This sale was voided" notice, add a line `Reason: <reason>` using `th:text` (escaped), shown only when `sale.voidReason != null`.
   - **`sale/list.html`** also has a quick void button on every row (a `<form ... /void>` with `data-confirm`). It has no room for a reason, so REMOVE that form; the row keeps its Details (eye) and Receipt links, and voids are done from the sale page. Do not remove anything else in the row.
   - Use ONLY CSS classes that already appear in existing templates (`app.css` is prebuilt; new Tailwind classes would have no style). If the input and button sit badly side by side, use classes already used elsewhere (for example `flex items-center gap-2`), and report what you used.

## Existing tests that must change (only like this)
- `SaleServiceTest`: every existing `sales.voidSale(id, admin)` call becomes `sales.voidSale(id, admin, "Customer changed mind")`. In the cashier test (expects `AccessDeniedException`), pass a valid reason too, so it still proves the role check. No assertion may be removed or weakened.
- `SalesAccessIntegrationTest.voidSale_cashier403_adminVoidsAndRestoresStock_secondVoidShowsToastError`: add `.param("reason", "Customer changed mind")` to its three `post("/sales/{id}/void", ...)` requests. Everything else unchanged.
- `AuditIntegrationTest` (added by TASK-14D1): its two `saleService.voidSale(sale.getId(), admin)` calls (the first void, and the second void inside `assertThatThrownBy`) both become `saleService.voidSale(sale.getId(), admin, "Customer changed mind")`. The second one MUST get a valid reason too, so it still fails on "already voided" and not on a missing reason. Its `SALE_VOIDED` details assertion (`"total=12.00 items=1".equals(e.getDetails())`, around line 312) becomes `"total=12.00 items=1 reason=Customer changed mind".equals(e.getDetails())` (exact match kept, not loosened). Nothing else in that file changes.

## New tests
In `SaleServiceTest`:
- null, `""` and `"   "` reason → `BusinessRuleException` with the "A reason is required" message; the sale stays `COMPLETED`, stock unchanged, no `VOID_RESTORE` movement written.
- A successful void writes exactly one `SALE_VOIDED` audit row whose details end with `reason=Customer changed mind` (use `AuditRepository`); a refused void (blank reason) writes none.
- 256-character reason → refused with the "at most 255" message; nothing changes. A 255-character reason → accepted.
- `"  Wrong item scanned  "` → `getVoidReason()` is `"Wrong item scanned"` after reload, and every `VOID_RESTORE` movement of that sale has note `"Wrong item scanned"`.
In `SalesAccessIntegrationTest`:
- Admin POSTs `/sales/{id}/void` with NO `reason` param → 3xx to `/sales/{id}`, flash `toastError` = "A reason is required to void a sale.", sale still `COMPLETED`, stock unchanged.
- Admin voids with reason `<b>Damaged</b>`, then `GET /sales/{id}` → page contains `Reason:` and `&lt;b&gt;Damaged&lt;/b&gt;` (escaped), and does NOT contain `<b>Damaged</b>`.
- Admin `GET /sales` with a completed sale listed → the page does NOT contain `/sales/<id>/void` (the quick void form is gone), and still contains `/sales/<id>/receipt`.
- The "no reason" test must FAIL on current main (today the void succeeds). Record the failing run, then make the change.

## Docs (keep them true)
- `docs/data-model.md`: in the `sales` entity of the ER diagram add `varchar void_reason "V5, NULL before V5"` after `voided_by_id`. In the intro paragraph that lists the migrations, add `V5__sale_void_reason.sql` (`sales.void_reason`).
- `docs/architecture.md`: `schema by Flyway V1-V4` → `schema by Flyway V1-V5`.
- `docs/README.md`: in the sentence about which `main` the docs describe, add "and TASK-22 (void reason, migration `V5`)".
- `README.md`: `db/migration/V1..V4        Flyway schema (portable H2/PostgreSQL SQL); next change is V5` → `V1..V5` and `next change is V6` (keep the alignment).
- `CLAUDE.md`: `The next schema change is \`V5__<name>.sql\`` → `V6__<name>.sql`. Nothing else in CLAUDE.md.
- `docs/security.md`: in the Audit log table, `SALE_VOIDED (total and item count)` → `SALE_VOIDED (total, item count and reason)`.
- `docs/use-cases.md`: UC16 "What happens" → "Admin types a reason and confirms; the sale is marked `VOIDED`, the reason is stored and every item's stock is restored"; rules add "reason required, at most 255 characters, no time limit". In "Not supported yet", delete "a reason for voids".
- `docs/flows.md` (void sequence): the admin step becomes `POST /sales/id/void with reason`; add `Sales->>Sales: reason given, at most 255 chars, else refuse` before the already-voided check; the movement step mentions `note = reason`; the final sale update mentions `void_reason`.
- Check the Mermaid blocks still render (`mmdc -i docs/flows.md -o <temp dir>/out.md` if `mmdc` is available; otherwise say you could not check).

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running, so V4 and V5 are also applied on PostgreSQL by `PostgresFilterQueriesTest`), and the report shows the "no reason" test failing before and passing after.

## Out of scope (list as follow-ups, do not do)
Time limit on voids, partial voids/returns, showing the reason in the sales list, changing the audit log beyond the reason detail above, editing a reason after the void.
