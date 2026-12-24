# TASK-26 — Security fixes from the local attack test

Branch: `security-fixes` (from `origin/main`, AFTER TASK-25 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem (all four were reproduced on a local copy)
- **A. Huge numbers hang the server.** A cashier sent `amount=1e30000000` to `/pos/cart/tender` and one request used 11 s of CPU. `discountValue` does the same, `costPrice=1e-10000000` took 6 s, and a plain number with 1,000,000 digits needs 11 s only to be parsed. Limits checked after parsing or rounding come too late.
- **B. A stranger can keep the owner out.** Knowing only the username, 5 wrong passwords throttle the admin, and one more guess after each wait doubles it, up to 5 minutes. A cashier is locked for 10 minutes the same way.
- **C. The audit log can be flooded.** `LOGIN_LIMIT_REACHED` rows skip the rate limit, are written for invented usernames, and are never purged.
- **D. Wrong guesses on Change password are not audited**, even when they lock the account.
- **E. (cosmetic)** `closing.html` uses `mt-5`, which is not in the prebuilt `app.css`, so the "Close day" button touches the inputs.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/common/web/SafeDecimalConverter.java` (NEW)
- `src/main/java/com/example/shoppos/user/TrustedBrowser.java` (NEW)
- `src/main/java/com/example/shoppos/user/TrustedBrowserLoginHandler.java` (NEW)
- `src/main/java/com/example/shoppos/user/LoginAttemptService.java`
- `src/main/java/com/example/shoppos/user/AppUserDetailsService.java`
- `src/main/java/com/example/shoppos/user/AuthenticationEventListener.java`
- `src/main/java/com/example/shoppos/user/AccountService.java`
- `src/main/java/com/example/shoppos/common/config/SecurityConfig.java` (the login success handler only)
- `src/main/java/com/example/shoppos/audit/AuditService.java`
- `src/main/java/com/example/shoppos/audit/AuditPurgeJob.java` (the action list only)
- `src/main/resources/templates/report/closing.html` (`mt-5` → `mt-4`, one place)
- `src/test/java/com/example/shoppos/common/web/SafeDecimalInputTest.java` (NEW)
- `src/test/java/com/example/shoppos/user/TrustedBrowserLoginTest.java` (NEW)
- New tests added to: `user/LoginAttemptServiceTest.java`, `user/AccountServiceTest.java`, `audit/AuditServiceTest.java`, `audit/AuditPurgeJobTest.java` (under `src/test/java/com/example/shoppos/`)
- `README.md`, `docs/security.md`, `docs/flows.md`, `docs/architecture.md` (ONLY the edits under "Docs")
- `TASK-26-security-fixes.md` (this file)
- NO change to `pom.xml`, `application*.yml`, migrations, `CartService`, `PosController`, `ProductForm`, `UserAdminService`, `app.css`.

No existing test may change. The constructors of `AccountService`, `AuditService`, `AuditPurgeJob`, `UserAdminService` and `LoginAttemptService`, and the methods `isLocked(String, Role)`, `loginFailed(String)` and `loginSucceeded(String)`, are used by existing tests: keep them all. If an existing test fails, STOP and report it.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, `curl` to `http://localhost:8099` only, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- Do not start the app against `data/`. Use a temp DB outside the repo (DB-RULES.md).
- Never send a number with an exponent above 1000000 or more than 100000 digits, in a test or by hand.

## Changes

### A. `SafeDecimalConverter`
A `@Component` implementing `org.springframework.core.convert.converter.Converter<String, BigDecimal>`. Spring Boot registers it for every request parameter and form field, so it replaces the default String → BigDecimal conversion everywhere.
- Remove all whitespace (like Spring's default). Empty → `null`.
- Longer than 40 characters → `IllegalArgumentException("Number is too long.")`, BEFORE `new BigDecimal(...)`.
- After parsing: if `scale()` is above 20 or below -20, or `precision() - scale()` is above 20 → `IllegalArgumentException("Number is out of range.")`. Compute with `long`, so the subtraction cannot overflow.
- Nothing else: no rounding and no business limits. The existing limits and messages stay where they are.

A bad request parameter then gets the existing "Invalid value for ..." message, and a bad form field shows the form again with a field error.

### B. A stranger's failures no longer count against a known browser
Idea: a browser that has signed in successfully gets a device cookie for that user. Failures from known browsers and from all other browsers are counted separately. A stranger can then only block other unknown browsers. The cookie does NOT sign anybody in and does not skip the password.

1. **`TrustedBrowser`** (final class, static methods, package-private where possible):
   - Cookie name `SHOPPOS_DEVICE_<userId>` (one per user, so several people can share a till).
   - Value: hex of HMAC-SHA256 with key = the user's stored BCrypt hash (UTF-8 bytes) and message `"shoppos-device:v1:" + userId`. No new setting is needed, it survives a restart, and it stops working when the password changes. Never log it.
   - `check(Long userId, String passwordHash)`: takes the current request from `RequestContextHolder`. No request → `false`. Compares with `MessageDigest.isEqual`. Stores the result in a request attribute and returns it.
   - `currentAttemptTrusted()`: reads that attribute; missing or no request → `false`.
2. **`LoginAttemptService`**: add overloads `isLocked(String, Role, boolean trusted)`, `loginFailed(String, boolean trusted)` and `loginSucceeded(String, boolean trusted)`.
   - Same limits and waits, separate counters. Use ONE map with a key that starts with `T:` (trusted) or `U:` (untrusted) for EVERY entry, so no typed username can reach the other counter.
   - `isLocked(String, Role)` and `loginFailed(String)` mean `trusted = false`. `loginSucceeded(String)` clears BOTH counters (used after a password reset or change). `loginSucceeded(String, boolean)` clears only its own.
   - Log lines keep showing the plain username, without the prefix.
3. **`AppUserDetailsService`**: for a known user, call `TrustedBrowser.check(user.getId(), user.getPassword())` and pass the result to `isLocked`.
4. **`AuthenticationEventListener`**: pass `TrustedBrowser.currentAttemptTrusted()` to `loginFailed` and `loginSucceeded`.
5. **`AccountService.changePassword`**: call `check` once at the start and use the result for `isLocked` and `loginFailed`. After a successful change keep `loginSucceeded(username)` (clears both).
6. **`TrustedBrowserLoginHandler`**: a `@Component` extending `SavedRequestAwareAuthenticationSuccessHandler` with default target `/`. It adds the cookie, then calls `super`. Id and hash come from the `UserPrincipal`. Use `ResponseCookie`: `HttpOnly`, `SameSite=Lax`, `Path=/`, max age 180 days, `Secure` from `${server.servlet.session.cookie.secure:false}` (the same setting as the session cookie).
7. **`SecurityConfig`**: replace `.defaultSuccessUrl("/", false)` with `.successHandler(...)`, injected as a `filterChain` parameter. The redirect after login must stay the same (the page first asked for, else `/`).

### C. `AuditService.recordLogin` and `AuditPurgeJob`
- `LOGIN_LIMIT_REACHED` gets its OWN limit of 10 rows per minute in total (constant `MAX_LIMIT_REACHED_PER_MINUTE`), separate from the `LOGIN_FAILED` limits. The existing test `loginFailedFloodGuardLimitsGlobalAndPerUserAndRecoversAfterMinute` writes one such row during a flood of failures and must still pass.
- Suppressed rows are counted in the existing "rows suppressed" warning. Share the code, do not copy it.
- `LOGIN_SUCCESS` is never suppressed.
- `AuditPurgeJob`: add `LOGIN_LIMIT_REACHED` to the purged actions.

### D. `AccountService.changePassword`
On a wrong current password: `recordLogin(LOGIN_FAILED, username)`, and `recordLogin(LOGIN_LIMIT_REACHED, username)` when `loginFailed` returns true. Use `recordLogin`, not `record`: it has the rate limit and its own transaction. A refused attempt on an already locked account records nothing, like the login page.

### E. `closing.html`
`<div class="mt-5">` → `<div class="mt-4">`.

## Tests (write each group first and see it fail)

**`SafeDecimalInputTest`** (`@SpringBootTest`, MockMvc, real security, a SAVED user):
- As a cashier with `HX-Request: true`: `/pos/cart/tender` with `amount=1e1000000`, and with 100,000 digits; `/pos/cart/discount` with `discountType=NONE` and `discountValue=1e1000000`. Each: status 200, `HX-Trigger` contains `Invalid value`, and the cart in the session has no tender or discount from it.
- `1e-1000000` as the tender → the same.
- Still works: `amount=100`, `amount=99.50`, an empty amount (clears the tender), and `10000000000` → "Amount is too large.".
- As an admin, `POST /products` with `costPrice=1e-1000000` → the form again with a field error, nothing saved.
- Converter unit cases: `" 1 000.50 "` → 1000.50; `""` → null; `1` with 39 leading zeros (40 characters) accepted, with 40 leading zeros (41 characters) refused; `1e20` and `1e21` (precision - scale is 21 and 22) refused; `1e19` accepted; `abc` refused.
- Do not assert on elapsed time.

**`LoginAttemptServiceTest`** (add): 5 untrusted failures lock the untrusted side only, for a cashier and for an admin; 5 trusted failures lock the trusted side only; `loginSucceeded(name)` clears both; `loginSucceeded(name, true)` leaves the untrusted counter; the usernames `T:admin` and `U:admin` do not touch the counters of `admin`; the "limit reached" log line shows the plain username.

**`TrustedBrowserLoginTest`** (`@SpringBootTest`, MockMvc through the real `/login`):
- A successful login sets `SHOPPOS_DEVICE_<id>` with `HttpOnly`, `SameSite=Lax` and `Path=/`. A failed login does not set it.
- Admin: log in once and keep the cookie; 6 wrong passwords WITHOUT it; the right password without the cookie is refused, and the right password WITH the cookie succeeds. The same for a cashier.
- With the cookie, 5 wrong passwords block that browser too (the cookie is not a free pass).
- A cookie with a changed value, and user X's cookie value used under user Y's cookie name, both count as unknown.
- After the password hash changes, the old cookie counts as unknown.
- The cookie alone, without a login, does not open `/pos` (login redirect).
- Asking for `/products` first, then logging in, still lands on `/products`; a login with no saved page goes to `/`.

**`AuditServiceTest`** (add): 11 `LOGIN_LIMIT_REACHED` for different names within a minute → 10 saved and a warning; after 61 s it saves again; reaching this limit does not suppress `LOGIN_FAILED` or `LOGIN_SUCCESS`.
**`AuditPurgeJobTest`** (add): a 91-day-old `LOGIN_LIMIT_REACHED` row is deleted and an 89-day-old one stays.
**`AccountServiceTest`** (add): a wrong current password calls `recordLogin(LOGIN_FAILED, "testuser")`; the 5th also calls `recordLogin(LOGIN_LIMIT_REACHED, "testuser")`; a 6th, already locked attempt records nothing more; a correct change records no `LOGIN_FAILED`.

## Docs
- `docs/security.md`:
  - "Failed logins": a bullet explaining the device cookie (what it is, separate counters, 180 days, ends when the password changes, never signs anybody in). Correct the "Admins are never locked out completely" bullet: during an attack an admin can still sign in from a browser they used before; a new browser may have to wait up to 5 minutes per attempt.
  - Audit table: `AccountService` also records `LOGIN_FAILED` and `LOGIN_LIMIT_REACHED` (wrong current password). Update the rate-limit bullet (10 limit-reached rows per minute) and the purge bullet (all three login actions).
  - One bullet on number input: decimal numbers over 40 characters or with an extreme exponent are refused before any calculation.
- `docs/flows.md`: in the sign-in diagram, `isLocked(username, role, known browser?)`; one sentence below it on the two counters; in the change-password diagram the wrong-password branch also writes the audit rows; in "Failed logins for one username" say the machine exists twice per username (known browsers, other browsers), and that admin reset and password change clear both.
- `docs/architecture.md`: add `SafeDecimalConverter` to the `common` row and `TrustedBrowser` (device cookie) to the `user` row.
- `README.md`: item 10 (same correction as in security.md; keep the spare-admin advice) and item 12 (`LOGIN_LIMIT_REACHED` rows are purged after 90 days too).
- Check that the Mermaid blocks in `docs/flows.md` still render (`mmdc` if available; otherwise say you could not check).

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), and the checks in the prompt give the expected results.

## Out of scope (list as follow-ups, do not do)
The Tomcat version, limits per IP address, two-factor login, an audit screen, friendlier messages for extreme page numbers and dates.
