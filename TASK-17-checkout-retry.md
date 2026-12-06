# TASK-17 — Retry checkout once on a stock conflict

Branch: `checkout-retry` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
When two registers sell the same product at the same moment, `SaleService.completeSale` can fail with `OptimisticLockingFailureException` (the `@Version` check on `Product`). `PosController.checkout` then shows "Stock just changed. Please review the cart and try again." The cart is kept, so the cashier only has to press Complete Sale again. But in almost every case nothing is wrong: there is still enough stock and a second attempt would succeed. The app should make that second attempt itself.

`completeSale` re-reads every product and re-checks stock, active status, totals and the discount cap on every call, and runs in its own transaction. So calling it again is safe: it either succeeds against the fresh data or fails with the right business error.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/sale/PosController.java` (the `checkout` method only)
- `src/test/java/com/example/shoppos/sale/PosControllerTest.java`
- `TASK-17-checkout-retry.md` (this file)
- NO change to `SaleService`, `CartService`, entities, migrations, templates, `pom.xml`, `application*.yml`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- This task needs no browser check. Do not start the app and do not touch `data/`.

## Change (`PosController.checkout`)
- Inside the existing `withCartLock` block, call `sales.completeSale(cart, cashier)`. If it throws `OptimisticLockingFailureException`, call it ONE more time with the same cart and cashier.
- Retry ONLY on `OptimisticLockingFailureException`. `InsufficientStockException`, `BusinessRuleException` and anything else are NOT retried and keep their current handling.
- If the second attempt also throws `OptimisticLockingFailureException`, show the current "Stock just changed…" message exactly as today. If the second attempt throws `InsufficientStockException` or `BusinessRuleException`, show that error exactly as today.
- No sleep or backoff, no loop, no new config property, no new class. The controller must not be `@Transactional`: each attempt has to run in its own transaction, which it does today because `completeSale` is called through the Spring proxy.
- Clear the cart only after a successful attempt (unchanged).

## Tests (`PosControllerTest`, Mockito standalone like the existing tests)
- The existing `checkoutOptimisticLockFailureRendersCartInnerAndDoesNotClearCart` keeps all its current assertions and must still pass (its mock throws on every call). Add `verify(saleService, times(2)).completeSale(any(), any())` to it. This only adds a check, it does not weaken the test.
- NEW: first call throws `ObjectOptimisticLockingFailureException`, second returns a sale with id 42: response has `HX-Redirect` `/sales/42/receipt?print=1`, the cart is cleared, and `completeSale` was called exactly twice.
- NEW: first call throws `ObjectOptimisticLockingFailureException`, second throws `InsufficientStockException`: the model has the "not enough stock" `checkoutError`, the cart is NOT cleared, and `completeSale` was called twice.
- NEW: first call throws `InsufficientStockException`: `completeSale` was called exactly ONCE (no retry).
- The first NEW test must FAIL on current main. Report the failing run and the passing run.

## Done when
`./mvnw -q clean verify` passes, `PosCheckoutConcurrencyTest` still passes, and the report shows the new test failing before the change and passing after.

## Out of scope (list as follow-ups, do not do)
More than one retry; backoff; retries for product or stock-adjustment edits; changing the "Stock just changed" wording.
