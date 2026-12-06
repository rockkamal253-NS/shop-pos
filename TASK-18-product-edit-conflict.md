# TASK-18 — Detect two admins editing the same product

Branch: `product-edit-conflict` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
`Product` has `@Version`, but the edit form does not carry it. `ProductService.update` loads the product fresh and saves it, so the version check never sees a conflict. Example: admin A opens the edit page for a product and changes its price, while admin B opens the same page and changes its name. Whoever saves second silently overwrites the other's change.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/product/ProductForm.java`: add `private Long version;` with getter and setter. No validation annotation.
- `src/main/java/com/example/shoppos/product/ProductController.java`: in `editForm`, add `form.setVersion(product.getVersion())`. Nothing else in the controller.
- `src/main/java/com/example/shoppos/product/ProductService.java`: the `update` method only.
- `src/main/resources/templates/product/form.html`: ONE hidden input `<input type="hidden" th:field="*{version}">` next to the existing hidden `id` input.
- `src/test/java/com/example/shoppos/product/ProductServiceTest.java` (add tests; do not change existing ones)
- `TASK-18-product-edit-conflict.md` (this file)
- NO change to `Product`, `GlobalExceptionHandler`, migrations, `pom.xml`, `application*.yml`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, `curl` to `http://localhost:8099` only, read-only commands. Forbidden: rm (except `target/` or a temp database file you created under the system temp folder), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.

## Change (`ProductService.update`)
- After loading the product: if `form.getVersion() != null` and it is not equal to `product.getVersion()`, throw `new ObjectOptimisticLockingFailureException(Product.class, id)`. Do this before changing any field.
- A `null` version (an old form, or existing tests that build a `ProductForm` without one) keeps today's behavior. Do not reject it.
- Do NOT catch the exception. The existing `GlobalExceptionHandler.handleOptimisticLock` already shows the red toast "Someone else updated this record just now. Please try again." and redirects back to the edit page, which then shows the latest data.
- Known and accepted: a sale or stock adjustment also bumps the product's version, so an edit that overlaps a sale of the same product is rejected too. The admin reloads and saves again. Do not try to work around this here.

## Tests (`ProductServiceTest`)
- Same version: `update` with `form.version == product.getVersion()` succeeds and the change is saved.
- Stale version: load the product, update it once (the version goes up), then call `update` again with a form holding the OLD version. It throws `OptimisticLockingFailureException` and the product in the database still has the FIRST update's values.
- Null version: `update` with `form.version == null` succeeds (today's behavior).
- The stale-version test must FAIL on current main. Report the failing run and the passing run.

## Browser check (after the build is green; RULES.md "Manual browser check" applies; temp database, port 8099, dev profile via `./mvnw spring-boot:run`)
Report PASS or FAIL for each, with the exact message seen:
- Log in as `admin`. Open the edit page of one product in TWO browser tabs.
- Tab 1: change the sell price, save. Toast "Product "…" updated."
- Tab 2 (still showing the old data): change the name, save. Red toast "Someone else updated this record just now. Please try again." The product list still shows tab 1's price and the OLD name.
- Tab 2: the edit page now shows tab 1's price. Change the name again and save. It works.

## Done when
`./mvnw -q clean verify` passes and the report gives every browser-check result with evidence.

## Out of scope (list as follow-ups, do not do)
Keeping the admin's typed values after a conflict; ignoring version changes caused only by stock; the same check for categories.

## Amendment: product edit was always rejected
form.html shows stock as a disabled input on edit, so stockQuantity is never submitted and @NotNull rejects every edit. Fix: in edit mode also send the current stock in a hidden input. ProductService.update never changes stock, so the posted value is ignored. Added files in scope: NEW src/test/java/com/example/shoppos/product/ProductEditFlowTest.java.
