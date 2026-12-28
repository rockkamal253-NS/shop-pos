# TASK-30 — Controllers use services, not repositories

Branch: `controller-layer` (from `origin/main`, after PR #53). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
`docs/architecture.md` says that controllers stay thin and talk to services. Two controllers skip the service and use a repository directly: `SaleController` (`UserRepository`) and `InventoryController` (`ProductRepository`, `StockMovementRepository`). Nothing stops this from happening again.

This is a refactor: **nothing changes for the user**. Same pages, same messages, same order, same page size.

## What to change (already tried; follow it)
1. `UserAdminService`: `@Transactional(readOnly = true) public List<User> listCashiers()` returns `users.findByRoleOrderByIdAsc(Role.CASHIER)`.
2. `SaleController`: take `UserAdminService users` instead of `UserRepository users`; the sales list uses `users.listCashiers()`.
3. `ProductService`, both `@Transactional(readOnly = true)`:
   - `public List<Product> listAll()` returns `products.findAll()`. Do not add sorting.
   - `public Optional<Product> find(Long id)` returns `products.findById(id)`.
4. `InventoryService`: `@Transactional(readOnly = true) public Page<StockMovement> movements(Long productId, int page)`. Move `PAGE_SIZE = 25` and `PageRequest.of(Math.max(0, page), PAGE_SIZE)` here from the controller.
5. `InventoryController`: the constructor becomes `(InventoryService inventory, ProductService products, CurrentUserService currentUser)`.
   - `products.findAll()` becomes `products.listAll()`, and `products.findById(x).orElse(null)` becomes `products.find(x).orElse(null)`. Keep the null checks.
   - In `movements`, use the existing `products.get(productId)`: it throws the same `NotFoundException("Product not found.")`.
   - Remove the imports, the constant and the fields that are now unused.

Do not change anything else in these classes, even if it looks untidy.

### New test `ControllerLayerTest` (copy it exactly)
```java
package com.example.shoppos;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Controllers talk to services, never directly to a repository (docs/architecture.md, "Layers and packages"). */
class ControllerLayerTest {

    private static final Pattern CONTROLLER = Pattern.compile("@(Rest)?Controller\\b");
    private static final Pattern REPOSITORY = Pattern.compile("\\w+Repository\\b");

    @Test
    void controllersDoNotUseRepositories() throws IOException {
        List<String> controllers = new ArrayList<>();
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (CONTROLLER.matcher(source).find()) {
                    controllers.add(file.getFileName().toString());
                    if (REPOSITORY.matcher(source).find()) {
                        offenders.add(file.getFileName().toString());
                    }
                }
            }
        }
        // Proves that the search really found the controllers.
        assertThat(controllers).contains("SaleController.java", "InventoryController.java", "PosController.java");
        assertThat(offenders).as("Controllers that use a repository: move that code into a service").isEmpty();
    }
}
```
It reads the source files, so it needs no new library. ArchUnit is NOT allowed in this task.

## Files in scope (nothing else)
- CHANGED in `src/main/java/com/example/shoppos/`: `sale/SaleController.java`, `inventory/InventoryController.java`, `inventory/InventoryService.java`, `product/ProductService.java`, `user/UserAdminService.java`
- NEW in `src/test/java/com/example/shoppos/`: `ControllerLayerTest.java`, `inventory/InventoryPagesTest.java`
- CHANGED: `src/test/java/com/example/shoppos/sale/SaleControllerTest.java`. ONLY because the constructor changes: the import, the mock field and the constructor call (`UserRepository userRepository` becomes `UserAdminService userAdminService`). No test method may change.
- CHANGED docs: `docs/architecture.md`, `docs/README.md` (ONLY the edits under "Docs")
- `TASK-30-controller-layer.md` (this file)
- NO template, migration, `pom.xml` or config change. No other existing test may change.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt. Never touch `data/` or any `*.mv.db` file.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.

## Tests
`InventoryPagesTest` (`@SpringBootTest`, `@AutoConfigureMockMvc`, profile `test`, `@Transactional`) describes the pages as they are TODAY. No test opens `/inventory/adjust` yet. Write it first: it must PASS on the unchanged code and again after the change. If a case fails on the unchanged code, STOP and report it.

| Case | Expected |
|---|---|
| GET `/inventory/adjust` | 200, the product list contains "NAME (SKU)", the page ends with `</html>` |
| GET `/inventory/adjust?productId=` an existing product | 200, "Current stock" with the product's SKU, no product list, `</html>` |
| GET `/inventory/adjust?productId=99999999` | 200 with the product list, as if no product was given |
| POST a DAMAGE of 8 when the stock is 7 | 200, the "negative stock" message, "Current stock" still shown, stock still 7 |
| POST with a blank note | 200, the form again with its error and the product, stock unchanged |
| GET `/inventory/movements` for a product with 26 movements: page 0, -1, 1 and 9 | 25, 25, 1 and 0 rows, total 26, newest first |
| GET `/inventory/movements?productId=99999999` | 404 |
| GET `/sales` as admin | the model value `cashiers` contains the cashier and not the admin |

`ControllerLayerTest` must FAIL on the unchanged code and name exactly `InventoryController.java` and `SaleController.java`. After the change it passes.

## Docs
- `docs/architecture.md`, "Layers and packages": one sentence after "Controllers stay thin": controllers never use a repository directly, and `ControllerLayerTest` checks it.
- `docs/README.md`: add TASK-30 to the sentence that lists the tasks.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), and the browser check in the prompt is done.

## Out of scope (list as follow-ups, do not do)
ArchUnit, rules for other layers, sorting the product list, the repeated lines in `InventoryController`, TASK-24.
