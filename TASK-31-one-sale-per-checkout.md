# TASK-31 — One checkout can never save two sales

Branch: `one-sale-per-checkout` (from `origin/main`, after PR #52). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
Only the memory of one app instance stops a double sale: the session lock makes a second click wait, and the cleared cart refuses it. Two cases still go wrong:
1. **The database saves the sale, but its answer is lost** (connection drops at commit). The app sees an error and keeps the cart. The next click sells everything AGAIN: two sales, stock reduced twice.
2. **The browser never receives the answer** (Wi-Fi drops). The cart is already cleared, so the next click says "The cart is empty." The cashier cannot tell that the sale was saved, and may ring it up again.

It also has to be safe before TASK-24 (carts that survive a restart) and before more than one app copy.

## Design (already tried on H2 and PostgreSQL 16; follow it)
Every cart gets a random key (`java.util.UUID`) when it is created. The sale stores that key in a UNIQUE column, so the database accepts it once. A repeated checkout with the same key answers with the receipt of the sale that already exists.

### 1. Migration `V8__sale_checkout_key.sql`
```sql
-- One sale per checkout (TASK-31). NULL for sales made before this change. Portable SQL: works on H2 and PostgreSQL.
ALTER TABLE sales ADD COLUMN checkout_key UUID;
ALTER TABLE sales ADD CONSTRAINT uq_sales_checkout_key UNIQUE (checkout_key);
```
The column stays nullable: old sales have no key, and many NULLs are allowed in a UNIQUE column.

### 2. `Cart`
`private final UUID checkoutKey = UUID.randomUUID();` with a getter and no setter. Changing items, discount or payment keeps the key. `CartService.clear` already removes the whole cart, so the next sale gets a new key.

### 3. `Sale`, `SaleRepository`, `SaleService`
- `Sale`: field `checkoutKey` (`@Column(name = "checkout_key", unique = true, updatable = false)`), getter and setter. Do not change the constructor.
- `SaleRepository`: `Optional<Sale> findByCheckoutKeyAndCashierId(UUID checkoutKey, Long cashierId);`
- `SaleService.completeSale(cart, cashier)`: keep the signature; call `sale.setCheckoutKey(cart.getCheckoutKey())` before saving.
- `SaleService.findCompleted(UUID checkoutKey, User cashier)`: read-only transaction, returns that `Optional<Sale>`. The cashier is part of the search, so nobody can use another person's key.

### 4. `PosController.checkout`
Add `@RequestParam(required = false) UUID checkoutKey`. Inside the existing session lock, in this order:
1. `key` = the parameter, or the cart's own key when it is missing (an old page, existing tests).
2. If `findCompleted(key, cashier)` finds a sale, use that sale and save nothing.
3. Otherwise: an empty cart gives "The cart is empty." A key different from the cart's key gives "This page was out of date. Please check the cart and try again." Both go through the existing `BusinessRuleException` handling, which redraws the cart.
4. Otherwise complete the sale with the method below.
5. Clear the cart ONLY if `key` equals the cart's key. An old page must never clear a newer cart.
6. Answer with the same `HX-Redirect` as today.

```java
/**
 * Completes the sale, with one retry when stock changed at the same moment. If it fails because the same
 * checkout was already saved (another request, or a lost answer from the database), returns that sale.
 */
private Sale completeOnce(Cart cart, User cashier) {
    try {
        try {
            return sales.completeSale(cart, cashier);
        } catch (OptimisticLockingFailureException ignored) {
            return sales.completeSale(cart, cashier);
        }
    } catch (RuntimeException e) {
        return sales.findCompleted(cart.getCheckoutKey(), cashier).orElseThrow(() -> e);
    }
}
```
Catching `RuntimeException` here is on purpose, and it hides nothing: without a saved sale the same exception is thrown again. Do not narrow it to `DataIntegrityViolationException`. When the first request sold the last units, the second one fails with "not enough stock", not with a duplicate key.
This must stay OUTSIDE a transaction, because the failed transaction has to be finished before the search.

`fillModel` also adds `checkoutKey` (from `carts.getCart(session).getCheckoutKey()`) to the model.

### 5. `templates/pos/fragments.html` (fragment `cartInner`)
Directly before the "Complete sale" button: `<input type="hidden" id="checkoutKey" name="checkoutKey" th:value="${checkoutKey}">`. On the button: `hx-include="#checkoutKey"`. No other change to the page.

## Files in scope (nothing else)
- NEW: `src/main/resources/db/migration/V8__sale_checkout_key.sql`
- NEW: `src/test/java/com/example/shoppos/sale/OneSalePerCheckoutTest.java`
- CHANGED: `Cart.java`, `Sale.java`, `SaleRepository.java`, `SaleService.java`, `PosController.java` (all in `src/main/java/com/example/shoppos/sale/`), `src/main/resources/templates/pos/fragments.html`
- CHANGED: `src/test/java/com/example/shoppos/common/PostgresFilterQueriesTest.java` (ONLY add the PostgreSQL tests below)
- CHANGED docs: `docs/flows.md`, `docs/data-model.md`, `docs/README.md`, `README.md`, `CLAUDE.md` (ONLY the edits under "Docs")
- `TASK-31-one-sale-per-checkout.md` (this file)
- NO new dependency, no change to existing tests, `CartService`, returns, voids or reports.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt. Never touch `data/` or any `*.mv.db` file.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.

## Tests (write them first and see them fail)
`OneSalePerCheckoutTest`: `@SpringBootTest`, `@AutoConfigureMockMvc`, profile `test`, with `@MockitoSpyBean SaleService`. No `@Transactional` on the class: the test needs real commits, so clean up its own rows by hand as `CheckoutIntegrationTest` does. "One sale" always means: 1 new row in `sales`, stock reduced once, 1 SALE movement.

| Case | Expected |
|---|---|
| Lost answer from the database: the sale commits, then an exception is thrown (see below) | the request still answers with the receipt; one sale; cart cleared |
| The same request again with the same key, after a success (lost answer in the browser) | the SAME receipt address; one sale |
| Six requests at once: six sessions that hold the SAME `Cart` object; repeat 10 times | all six get the same receipt; one sale |
| The same, but the cart holds the WHOLE stock; repeat 10 times | the same; nobody sees "not enough stock" |
| Old page: the key of a finished sale, while the session has a new cart | the old receipt; the new cart is unchanged; nothing sold |
| Unknown key with a filled cart | "This page was out of date. Please check the cart and try again."; nothing sold; cart kept |
| No key sent | works as today |
| Key `abc` | no sale, no server error (status below 500) |
| Another cashier sends the key of this sale | "The cart is empty."; no receipt; nothing sold |
| Two normal sales one after the other in one session | two sales with different keys |
| Checkout refused (not enough stock), then corrected and sent again | first refused with the cart and key kept, then one sale |
| GET `/pos` | the page contains the hidden `checkoutKey` with the cart's key, and the button has `hx-include="#checkoutKey"` |

How to simulate the lost answer: throwing after `callRealMethod()` is WRONG, because the transaction is still open and rolls back. In the `doAnswer`, first register a `TransactionSynchronization` whose `afterCommit()` throws `DataAccessResourceFailureException`, then return `callRealMethod()`. Do this for the first call only.

`PostgresFilterQueriesTest` (real PostgreSQL): `findByCheckoutKeyAndCashierId` finds the sale for its cashier and nothing for another cashier; a second sale with the same key is refused with `DataIntegrityViolationException`; two sales with a NULL key are accepted.

## Docs
- `docs/flows.md`, checkout: add the key to the diagram (search for an earlier sale first; the insert includes the key) and rewrite the "No double sale" point: the session lock handles the double click, and the UNIQUE key in the database handles everything else. Name the new test.
- `docs/data-model.md`: V8 in the list of migrations and `uuid checkout_key UK "V8, NULL before V8"` in the `sales` table.
- `docs/README.md`: add TASK-31 (migration `V8`) to the sentence that lists the tasks.
- `README.md`: `V1..V8`, next change is V9. `CLAUDE.md`: the next schema change is `V9__<name>.sql`.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), every case in the table has a test, and the browser check in the prompt is done.

## Known limit (write it in `docs/flows.md`)
If the answer was lost and the cashier then changes the cart before clicking again, the receipt shows the sale as it was saved, without the later change. The receipt is always the truth.

## Out of scope (list as follow-ups, do not do)
Carts that survive a restart (TASK-24), moving repository code out of controllers (TASK-30), the same protection for returns, a message when the Wi-Fi is down.
