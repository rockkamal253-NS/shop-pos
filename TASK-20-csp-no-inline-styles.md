# TASK-20 — Remove 'unsafe-inline' from the CSP style-src

Branch: `csp-no-inline-styles` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
`SecurityConfig.CONTENT_SECURITY_POLICY` has `style-src 'self' 'unsafe-inline'`. The templates have no `style="…"` attributes and no `<style>` blocks, and the app's CSS comes from `/css/app.css`. The only inline style is the `<style>` element that htmx 2 injects for its loading-indicator classes. The templates do not use `htmx-indicator`, so that injected style can be turned off with htmx's `includeIndicatorStyles` setting, and then `'unsafe-inline'` can be removed.
Note: setting `element.style` from JavaScript is not blocked by this CSP. Only `style` attributes in HTML and `<style>` elements are.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/common/config/SecurityConfig.java`: ONLY the `CONTENT_SECURITY_POLICY` string
- `src/main/resources/templates/fragments/layout.html`: ONE meta tag in `<head>`, before the htmx `<script>`:
  `<meta name="htmx-config" content='{"includeIndicatorStyles":false}'>`
- `src/test/java/com/example/shoppos/common/config/CspHeaderTest.java` (add checks; do not change existing ones)
- `TASK-20-csp-no-inline-styles.md` (this file)
- NO change to other templates, `static/js/*`, `static/vendor/*`, `app.css`, `pom.xml`, `application*.yml`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, `curl` to `http://localhost:8099` only, read-only commands. Forbidden: rm (except `target/` or a temp database file you created under the system temp folder), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- If the browser check shows ANY CSP violation in the console, STOP and report the exact message. Do not add `'unsafe-inline'`, hashes or nonces back to make it pass.

## Change
- In `CONTENT_SECURITY_POLICY` change `style-src 'self' 'unsafe-inline'` to `style-src 'self'`. Leave every other directive exactly as it is.
- Add the meta tag above to `layout.html`. Login, receipt and error pages do not load htmx and need nothing.

## Tests (`CspHeaderTest`)
- The CSP header's `style-src` directive does NOT contain `unsafe-inline` (use the existing `extractDirective` helper).
- No template under `src/main/resources/templates` contains a `style="` attribute, a `th:style` attribute or a `<style` element (same file walk as the existing inline-handler check).
- `fragments/layout.html` contains the `htmx-config` meta with `"includeIndicatorStyles":false`.
- The `style-src` test must FAIL on current main. Report the failing run and the passing run.

## Browser check (after the build is green; RULES.md "Manual browser check" applies; temp database, port 8099, dev profile via `./mvnw spring-boot:run`)
Open the browser console on every page and report PASS or FAIL for each, plus whether ANY "Content Security Policy" message appeared:
- Login page renders with its normal styling (logo, card, button colors).
- As `cashier1`: the register loads; searching, adding an item, changing quantity, picking card payment and completing a sale all work; the receipt page renders and Print works.
- As `admin`: dashboard, products (list and edit), inventory adjust, sales list and detail, users page all render with normal styling; a toast appears after saving a product.
- The 404 page (`/does-not-exist`) renders with styling.

## Done when
`./mvnw -q clean verify` passes, the browser check shows no CSP messages, and the report gives every result with evidence.

## Out of scope (list as follow-ups, do not do)
Other CSP changes (for example `require-trusted-types-for`); adding a CSP report endpoint; upgrading htmx.
