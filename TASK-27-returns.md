# TASK-27 — Return some items of a sale (partial refund)

Branch: `returns` (from `origin/main`, AFTER TASK-26 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
Only a whole sale can be cancelled. A customer who brings back 1 item out of 5 cannot be handled: stock, the cash drawer and the profit report would be wrong.

## Owner's decisions (do not change them)
- Admin only.
- The money goes back the same way it was paid (cash sale: cash, card sale: card). The app does not talk to a card machine; it only tells the admin what to refund.
- For each returned line the admin chooses whether it goes back into stock. A damaged item is refunded but not added to stock.
- At most 14 calendar days after the sale (a setting). A sale on 1 December can be returned up to and including 15 December.
- A reason is required.

## The money rules
**Refund.** Items are refunded at the price actually paid, so a sale discount is shared out. For one sale:
- `gross` = sum of `unit_price x quantity` of everything returned so far INCLUDING this return.
- `refund so far` = `sale.total x gross / sale.subtotal`, scale 2, HALF_UP (0.00 if the subtotal is 0).
- this return's refund = `refund so far` minus what earlier returns of this sale already refunded.

So the cents never drift: when everything is returned, the refunds add up to exactly `sale.total`. Do not round per line or per unit.

Example: 3 x 5.00, discount 5.00, total 10.00. Returned one at a time: 3.33, then 3.34, then 3.33.

**Which day counts.** A return counts on the day of the RETURN, not of the sale. Old reports and closed days never change.

**Reports** (for returns made in the period):

| Figure | Change |
|---|---|
| Revenue | minus refunds |
| Discounts given | minus (gross returned - refund) |
| Cost of goods | minus `unit_cost x quantity` of lines put BACK IN STOCK only. A damaged item stays a cost. `unit_cost` NULL counts as 0 |
| Sales count, unknown-cost lines | unchanged |
| Product row | quantity and sales (before discount) minus the returned ones; cost minus restocked ones |
| Margin | `null` when revenue is zero or negative |
| Day closing: cash / card refunds | voids of that day plus returns of that day, by the sale's payment method |
| Dashboard: today's revenue | minus today's refunds. Transactions and top products are unchanged |

A period can be negative (a return today of last month's sale). That is correct.

## Rules for a return
- Refuse with a clear message, and write nothing, when: the sale is voided; it is older than the limit; no quantity above 0; a quantity is negative; a quantity is above what is left (`sold - already returned`); a line is not part of this sale or is sent twice; the reason is blank or over 255 characters.
- **Double click and two admins.** The form carries `sale.version`. If it differs from the current one, refuse: "This sale changed since you opened the page. Check it and try again." Every return must also raise `sales.version`, so two returns, or a return and a void, saved at the same moment cannot both succeed.
- A sale with a return can no longer be voided: "This sale has returned items, so it cannot be voided. Return the remaining items instead."
- A return is never edited or deleted.
- Voiding keeps its present rules (no time limit).

## Files in scope (nothing else)
NEW under `src/main/java/com/example/shoppos/sale/`: `SaleReturn.java`, `SaleReturnItem.java`, `SaleReturnRepository.java`, `SaleReturnService.java`, `SaleReturnController.java`, `SaleReturnForm.java`
NEW: `src/main/resources/db/migration/V7__sale_returns.sql`, `src/main/resources/templates/sale/return.html`
CHANGED under `src/main/java/com/example/shoppos/`: `sale/Sale.java`, `sale/SaleItem.java`, `sale/SaleRepository.java`, `sale/SaleService.java`, `sale/SalePricing.java`, `inventory/MovementType.java`, `inventory/InventoryService.java`, `audit/AuditAction.java`, `report/ProfitReportService.java`, `report/DayClosingService.java`, `dashboard/DashboardService.java`
CHANGED templates: `sale/detail.html`, `sale/list.html`, `sale/receipt.html`, `inventory/movements.html`, `report/closing.html`, `report/profit.html`, `dashboard/dashboard.html`
CHANGED: `src/main/resources/application.yml` (one setting)
NEW tests under `src/test/java/com/example/shoppos/`: `sale/SaleReturnServiceTest.java`, `sale/SaleReturnControllerTest.java`, `sale/SaleReturnConcurrencyTest.java`, `report/ReturnReportsTest.java`
New tests ADDED to: `common/PostgresFilterQueriesTest.java`
Docs: `docs/data-model.md`, `docs/flows.md`, `docs/use-cases.md`, `docs/security.md`, `docs/architecture.md`, `docs/README.md`, `README.md`, `CLAUDE.md` (ONLY the edits under "Docs")
`TASK-27-returns.md` (this file)

No existing test may change. Keep the constructors of `DashboardService`, `SaleController`, `SaleService` and `Sale`, and every existing repository method, as they are: tests use them. If an existing test fails, STOP and report it. No `pom.xml`, no `SecurityConfig` change (`/sales/**` is already admin only), no `app.css` change: use existing CSS classes only.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, `curl` to `http://localhost:8099` only, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- Do not start the app against `data/`. Use a temp DB outside the repo (DB-RULES.md).

## Changes

### 1. `V7__sale_returns.sql` (portable H2 and PostgreSQL; never edit V1 to V6)
- `sale_returns`: `id`, `sale_id` (FK `sales`), `created_at` TIMESTAMP, `returned_by_id` (FK `users`), `reason` VARCHAR(255), `gross_amount` NUMERIC(12,2), `refund_amount` NUMERIC(12,2). All NOT NULL. CHECK `refund_amount >= 0 AND refund_amount <= gross_amount`. Indexes on `(sale_id)` and `(created_at)`.
- `sale_return_items`: `id`, `return_id` (FK `sale_returns`), `sale_item_id` (FK `sale_items`), `quantity` INT, `restocked` BOOLEAN, `line_total` NUMERIC(12,2) (unit price x quantity, before discount). All NOT NULL. CHECK `quantity > 0`. UNIQUE `(return_id, sale_item_id)`. Index on `(sale_item_id)`.
- `stock_movements`: drop `chk_movement_type` and add it again with `RETURN_RESTORE` added to the present five values.

### 2. Domain
- `SaleReturn` and `SaleReturnItem` entities. `Sale` gets `@OneToMany(mappedBy = "sale", cascade = ALL, orphanRemoval = true) @BatchSize(size = 50) @OrderBy("id") List<SaleReturn> returns`.
- Do NOT add `returns` to the `@EntityGraph` of `findWithDetailsById`: two lists fetched together throw `MultipleBagFetchException`. `SaleService.get` and `SaleService.search` call `Hibernate.initialize` on the returns (`get` also on each return's items) inside the transaction, because `open-in-view` is false.
- Helpers on `Sale`: `getRefundedTotal()`, `returnedQuantity(SaleItem)`, `remainingQuantity(SaleItem)`, `hasReturns()`, `isFullyReturned()`.
- `SalePricing.refundSoFar(total, subtotal, grossReturned)`: the pure formula above.
- `MovementType.RETURN_RESTORE`; the `switch` in `InventoryService.adjust` refuses it by hand with the same message as `SALE` and `VOID_RESTORE`. `AuditAction.SALE_RETURNED`.

### 3. `SaleReturnService`
`@PreAuthorize("hasRole('ADMIN')") @Transactional SaleReturn returnItems(Long saleId, SaleReturnForm form, User admin)`:
1. Load the sale with a new `SaleRepository` method using `@Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)` and an explicit `@Query`. Not found: `NotFoundException`.
2. Check every rule above BEFORE changing anything. Use the injected `Clock` for "today" and for `created_at`.
3. Work out the refund with the money rules.
4. For restocked lines, in product id order (as `voidSale` does): add the stock, `saveAndFlush`, and `inventory.record(product, RETURN_RESTORE, +qty, "RETURN #" + returnId, admin, reason)`. The return needs its id first, so save and flush it before this step. A line that is not restocked writes no movement.
5. Audit in the same transaction: `SALE_RETURNED`, target the sale, details `refund=… payment=… units=… restocked=… reason=…`.
- The limit is `app.return-window-days` (default 14, 0 = same day only, negative: refuse to start). Add it to `application.yml` with a one-line comment.
- `SaleService.voidSale` refuses a sale with returns (message above), right after the "already voided" check.

### 4. Screens
- `SaleReturnController`: `GET` and `POST /sales/{id}/return`. `SaleReturnForm`: `version`, `reason`, `lines` (`saleItemId`, `quantity`, `restock`, ticked by default).
- `sale/return.html`: one row per sale line with product, unit price, sold, already returned, left, a quantity input (empty = nothing; `min=0`, `max=left`; no inputs when nothing is left) and a "Back to stock" checkbox; the reason; the note "Refunds use the price paid after the sale's discount."; a submit button with `data-confirm`. If returning is not possible (voided, too old, nothing left), show the message instead of the form.
- A refused form is shown again with the error and what was typed. The stale-version error redirects to the sale page with `toastError`.
- Success: redirect to `/sales/{id}` with `toastSuccess`. Cash: "Return saved. Give the customer 13.50 EGP in cash." Card: "Return saved. Refund 13.50 EGP to the customer's card on the card machine." (amount through `FormatService.money`). If the refund is 0.00: "Return saved. Nothing to refund."
- `detail.html`: a "Return items" button when the sale is not voided and something is left; hide the void form when there are returns; a "Returns" card (date, admin, reason, items with quantity and "back to stock" / "not restocked", refund); in the payment summary "Refunded" and "Net paid" when there are returns; badge "Partly returned" or "Returned" beside the status.
- `list.html`: the same badge beside the status. `receipt.html`: when there are returns, a "Returned" block (date, quantity x product, refund) and "Net paid". A cashier may see it on their own receipt.
- `movements.html`: a badge "Return" for `RETURN_RESTORE`.
- `closing.html`: a "Returns on this day" table like the voids one (sale, return time, method, refund, returned by, reason); captions "Voids and returns on this day, cash" / "…, card"; heading "By cashier (before voids and returns)".
- `profit.html`: a card "Refunds" (returns only) after Revenue; Revenue caption "After discounts and returns"; Cost caption "Known costs, minus items put back in stock"; quantity heading "Quantity sold (net)". `dashboard.html`: revenue caption "Completed sales minus returns since midnight".

### 5. Reports
- `SaleRepository`: add `refundsBetween(from, to)` (used by the dashboard, whose constructor must not change). Other return queries go in `SaleReturnRepository`: refunds by payment method, totals (gross, refund, restocked known cost), per-product totals (product id, name snapshot, quantity, gross, restocked known cost), and the returns of a day.
- `ProfitReportService`: load product sales with `Pageable.unpaged()`, merge the product returns in Java by product id + name, then sort by profit desc, sales desc, name asc and keep 50. (Cutting to 50 before the merge would give a wrong top 50.) A product with only returns in the period gets a row.
- `DayClosingService`: add the returns to `cashRefunds` / `cardRefunds` and to `DaySummary`. No new column in `day_closings`; `voidCount` still counts voids only. The "changed after closing" warning then works by itself.

## Tests (write the money example test first and see it fail)

**Main example** (`SaleReturnServiceTest` and `ReturnReportsTest`, fixed `Clock`). Tea price 10.00 cost 6.00, Cup price 5.00 cost 2.00. Cash sale on 1 Dec: 3 Tea + 2 Cup, discount 4.00, subtotal 40.00, total 36.00. On 5 Dec: return 1 Tea (back to stock) and 1 Cup (damaged).
- Gross 15.00, refund **13.50**. Tea stock +1 with one `RETURN_RESTORE` movement, Cup stock unchanged and no movement, one `SALE_RETURNED` audit row.

| Profit report | 1-31 Dec | 1 Dec only | 5 Dec only |
|---|---|---|---|
| Sales count | 1 | 1 | 0 |
| Revenue | 22.50 | 36.00 | -13.50 |
| Refunds | 13.50 | 0.00 | 13.50 |
| Discounts | 2.50 | 4.00 | -1.50 |
| Cost | 16.00 | 22.00 | -6.00 |
| Gross profit | 6.50 | 14.00 | -7.50 |
| Margin | 28.9% | 38.9% | none |
| Tea: qty / sales / cost / profit | 2 / 20.00 / 12.00 / 8.00 | 3 / 30.00 / 18.00 / 12.00 | -1 / -10.00 / -6.00 / -4.00 |
| Cup: qty / sales / cost / profit | 1 / 5.00 / 4.00 / 1.00 | 2 / 10.00 / 4.00 / 6.00 | -1 / -5.00 / 0.00 / -5.00 |

- Day closing 5 Dec with starting cash 100.00: cash refunds 13.50, card refunds 0.00, expected cash 86.50. 1 Dec is unchanged (cash sales 36.00, refunds 0.00). A return made after a day was closed shows the "changed after closing" warning for the day of the return.
- Dashboard on 5 Dec: today's revenue -13.50.

**`SaleReturnServiceTest`** also: the 3.33 / 3.34 / 3.33 example, adding up to 10.00; a sale with a 100% discount refunds 0.00; every refusal in "Rules for a return" changes no stock and writes no row; the 15 December boundary (accepted) and 16 December (refused); stale version refused; the version rises after a return; void refused after a return; return refused after a void; a cashier gets `AccessDeniedException`; a line with `unit_cost` NULL works; a renamed product still returns.
**`SaleReturnControllerTest`** (real security, SAVED users): a cashier gets 403 on GET and POST; POST without CSRF is 403; a good POST redirects with the exact cash message, and a card sale with the card message; the same form posted twice makes ONE return; too many units shows the form again with the error; unknown sale is 404; the detail, list, receipt, closing, profit and movements pages render with a return present; a cashier's own receipt shows the "Returned" block.
**`SaleReturnConcurrencyTest`**: two threads return the last unit at once: exactly one succeeds, stock rises once. A return and a void at once: exactly one succeeds. Clean up as `PosCheckoutConcurrencyTest` does.
**`PostgresFilterQueriesTest`** (add): every new query with data and with an empty period; `RETURN_RESTORE` is accepted and an unknown movement type refused; the refund CHECK refuses a refund above the gross.
**By hand**: `RETURN_RESTORE` through the stock adjust form is refused (add it to `SaleReturnControllerTest`).

## Docs
- `docs/data-model.md`: ten tables, V7, the two new tables and relations in the ER diagram, the new movement type (diagram, reference `RETURN #id`, "cannot be entered by hand"), the new indexes, and one design bullet: a return counts on its own day, refunds never add up to more than the total, returns are never edited. Correct the bullet on day closings (refunds are voids and returns).
- `docs/flows.md`: a "Return items (UC20)" sequence after the void one; void refused when there are returns; a note in the sale state diagram that returns do not change the status.
- `docs/use-cases.md`: UC20 (diagram and table); UC16, UC18 and UC19 rows; remove returns from "Not supported yet".
- `docs/security.md`: access table and audit table. `docs/architecture.md`: the `sale` row and the sale service box. `docs/README.md`: add TASK-26 and TASK-27 (V7) to the list.
- `README.md`: item 12 mentions returns; `V1..V7`, next change is V8. `CLAUDE.md`: next schema change is `V8__<name>.sql`.
- Check that all changed Mermaid diagrams render (`mmdc` if available; otherwise say you could not check).

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), and the browser check in the prompt gives the expected figures.

## Out of scope (list as follow-ups, do not do)
Exchanges, returns without a receipt, returns by cashiers, a printed return slip, changing who may void or a time limit for voids, VAT.
