# TASK-28 — Audit log page (admin) and correct page buttons

Branch: `audit-page` (from `origin/main`, AFTER TASK-27 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
1. The app records important events in `audit_log`, but they can only be read with SQL.
2. The Prev/Next buttons are wrong on every paged list (products, sales, stock movements). `fragments/pager.html` links to `page.number` and `page.number + 2`, but page numbers start at 0. With 3 pages, "Next" jumps from page 1 to page 3 and "Prev" stays where it is. The new page needs this fragment, so fix it first.

## Part 1: the page buttons
In `fragments/pager.html` change only the two links:
- Prev: `page=${page.first ? 0 : page.number - 1}`
- Next: `page=${page.last ? page.number : page.number + 1}`

## Part 2: the page
`GET /admin/audit?from=&to=&user=&action=&page=`. `/admin/**` is already admin only: do NOT change `SecurityConfig`.

**Read only.** No button, form or URL that adds, changes or deletes a row.

| Column | Content |
|---|---|
| Time | `@fmt.dateTime(occurredAt)` |
| User | `actorUsername` |
| Action | `action.label()` |
| Target | `targetLabel`; if it is empty and there is a `targetId`: the type and id, for example `USER #5`; otherwise a dash. When `targetType` is `SALE` and there is a `targetId`, link to `/sales/{id}`. No other links (products can be deleted) |
| Details | `details`, or a dash |

Filters (a GET form like `sale/list.html`, with "Apply filters" and "Clear"):
- `from`, `to`: whole days, `[from 00:00, to + 1 day 00:00)`. Empty means no limit.
- `user`: exact username, ignoring case. Blank means everybody. Trim it, then pass it through `LogSanitizer.safe`, because that is how names were stored.
- `action`: a select with "All actions" and every `AuditAction`, showing `label()`.
- Newest first: `occurredAt` DESC, then `id` DESC (rows can share the same time). 50 rows per page.
- `from` after `to`: HTTP 200, no rows, the message "The start date must be on or before the end date."
- A bad value (`from=abc`, `action=abc`): HTTP 200, no rows, the message "One of the filters is not valid." Put a `BindingResult` right after the filter parameter; without it Spring throws and the page becomes a 500.
- No rows: an empty state like the one in `sale/list.html`, without the "Open register" button.
- The page buttons keep all the filters.

## Code
- `AuditAction.label()`: `SALE_VOIDED` gives `Sale voided` (lower case with `Locale.ROOT`, `_` becomes a space, first letter upper case). Computed from the name, so later actions work by themselves. Do not add or rename any value.
- `AuditFilterForm`: `from`, `to` (`@DateTimeFormat` ISO DATE, as in `SaleFilterForm`), `user`, `action` (`AuditAction`).
- `AuditRepository.search`, a new method:
```java
@Query("""
        select a from AuditEntry a
        where (cast(:from as LocalDateTime) is null or a.occurredAt >= :from)
          and (cast(:to as LocalDateTime) is null or a.occurredAt < :to)
          and (cast(:username as String) is null or lower(a.actorUsername) = lower(cast(:username as String)))
          and a.action in :actions
        """)
Page<AuditEntry> search(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                        @Param("username") String username,
                        @Param("actions") Collection<AuditAction> actions, Pageable pageable);
```
  `:actions` is never null or empty: the one chosen action, or `EnumSet.allOf(AuditAction.class)`. This avoids an untyped null parameter on PostgreSQL.
- `AuditLogService` (NEW, `@Transactional(readOnly = true)`): turns the filter into the query. Clamp the page with `Math.max(0, page)`. Keep it out of `AuditService`, which only writes.
- `AuditController` (NEW): reads the request, calls the service, returns `audit/list`. No repository in the controller.

## Files in scope (nothing else)
- NEW under `src/main/java/com/example/shoppos/audit/`: `AuditController.java`, `AuditLogService.java`, `AuditFilterForm.java`
- CHANGED there: `AuditAction.java` (only `label()`), `AuditRepository.java` (only `search`)
- NEW: `src/main/resources/templates/audit/list.html`
- CHANGED: `src/main/resources/templates/fragments/pager.html` (Part 1), `src/main/resources/templates/fragments/layout.html` (one admin link "Audit Log" after "Users", icon `eye`, active when `currentPath.startsWith('/admin/audit')`; copy the markup of the "Users" link)
- NEW tests under `src/test/java/com/example/shoppos/`: `audit/AuditLogServiceTest.java`, `audit/AuditControllerTest.java`, `common/web/PagerTest.java`
- Tests ADDED to: `common/PostgresFilterQueriesTest.java`
- `docs/use-cases.md`, `docs/security.md`, `docs/architecture.md`, `docs/README.md`, `README.md` (ONLY the edits under "Docs")
- `TASK-28-audit-page.md` (this file)
- NO migration, `pom.xml`, `application*.yml`, `SecurityConfig` or `app.css` change. No existing test may change. If one fails, STOP and report it.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, `curl` to `http://localhost:8099` only, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- Do not start the app against `data/`. Use a temp DB outside the repo (DB-RULES.md).
- Template: only CSS classes that already appear in other templates (`app.css` is prebuilt). No inline script, handler or `style=`. Show every value with `th:text`, never `th:utext`: product names and reasons are typed by people.

## Tests (write `PagerTest` first and see it fail)
**`PagerTest`** (MockMvc, 45 products whose names share a prefix, so 3 pages): the links on `/products?q=<prefix>&page=N` are:

| Page opened | Prev link | Next link |
|---|---|---|
| 0 | `page=0` | `page=1` |
| 1 | `page=0` | `page=2` |
| 2 | `page=1` | `page=2` |

The `q` filter stays in the links, also when the prefix contains `&`.

**`AuditLogServiceTest`**: no filter returns all; a row at 00:00 of `from` and one at 23:59 of `to` are included, one at 00:00 of the next day is not; the user filter ignores case and surrounding spaces, and does not match part of a name; the action filter; all filters together; two rows with the same time come newest id first; 51 rows make two pages; a negative page shows the first page; `label()` for `SALE_VOIDED` and `LOGIN_SUCCESS`, and a non-blank label for every value.
Other tests also write audit rows, so use usernames that are unique to the test or an empty table inside a rolled-back transaction. Never depend on the total number of rows left by other tests.
**`AuditControllerTest`** (real security, SAVED users): admin 200 with view `audit/list`; cashier 403; anonymous goes to login; POST to `/admin/audit` changes nothing and does not succeed; `from=abc`, `action=abc` and `from` after `to` give 200 with their message; a target label and details containing `<script>alert(1)</script>` appear escaped; a `SALE` row links to its sale, a `PRODUCT` row has no link; a `USER` row without a label shows `USER #id`; the page links keep the filters; the menu shows "Audit Log" to an admin and not to a cashier.
**`PostgresFilterQueriesTest`** (add): `search` with every optional value null, then each filter alone, then all together, with the sort and a page size smaller than the result.

## Docs
- `docs/use-cases.md`: UC21 "Read the audit log" in the overview diagram (after UC20, extend the `~~~` chain) and a row in the back-office table.
- `docs/security.md`: add the page to the admin-only row of the access table; replace "There is no screen for the audit log yet; read it with SQL." with one line about the page (read only, admins only).
- `docs/architecture.md`: the `audit` package row; the number of templates (count them, do not add one to the old figure).
- `docs/README.md`: add TASK-28 to the list. `README.md`: item 12 mentions `/admin/audit`.
- Check that changed Mermaid diagrams render (`mmdc` if available; otherwise say you could not check).

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), and the browser check in the prompt gives the expected results.

## Out of scope (list as follow-ups, do not do)
CSV export, free-text search in details, recording new kinds of events, tamper protection of the table, the 500 on `/sales?from=abc`.
