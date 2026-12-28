# TASK-24 — Logins and carts survive a restart, and a blocked user is out at once

Branch: `login-restart` (from `origin/main`, after PR #54). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
1. Logins and carts live only in memory. Every restart, for example an update, signs everyone out and empties the carts.
2. Spring Boot can save the sessions to a file when it stops and read them back when it starts. But the list of signed-in users (`SessionRegistry`) is empty after a restart. A trial proved the danger: a cashier who was disabled after the restart could keep working.

## Design (already tried with a real restart; follow it)

### 1. `ActiveUserFilter`: check the user on every page
- `UserRepository`:
```java
/** Runs on every page: without an own transaction it is a single trip to the database. */
@Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
boolean existsByIdAndEnabledTrueAndRoleAndPassword(Long id, Role role, String password);
```
  The entity field is called `password`, NOT `passwordHash`. A wrong name does not fail at startup, only at the first page.
- `CurrentUserService`: `@Transactional(propagation = Propagation.SUPPORTS, readOnly = true) public boolean isStillValid(UserPrincipal principal)` calls it with the principal's id, role and password hash.
- NEW `user/ActiveUserFilter.java`:
```java
package com.example.shoppos.user;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Signs a user out when the account was disabled or its password or role changed since the login.
 * The in-memory session registry cannot do that for sessions that were restored after a restart.
 */
public class ActiveUserFilter extends OncePerRequestFilter {

    /** These need no user, so they cost no database query. */
    private static final RequestMatcher PUBLIC_FILES = new OrRequestMatcher(
            path("/css/**"), path("/js/**"), path("/vendor/**"), path("/fonts/**"));

    private final CurrentUserService currentUser;

    public ActiveUserFilter(CurrentUserService currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PUBLIC_FILES.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal
                && !currentUser.isStillValid(principal)) {
            new SecurityContextLogoutHandler().logout(request, response, authentication);
            response.sendRedirect(request.getContextPath() + "/login?expired");
            return;
        }
        chain.doFilter(request, response);
    }

    private static RequestMatcher path(String pattern) {
        return PathPatternRequestMatcher.withDefaults().matcher(pattern);
    }
}
```
- `SecurityConfig.filterChain`: take a `CurrentUserService currentUser` and add `http.addFilterBefore(new ActiveUserFilter(currentUser), AuthorizationFilter.class);`. Do NOT make the filter a `@Component` or `@Bean`: Spring Boot would then also run it a second time, outside the security chain.
- Keep the `SessionRegistry` and everything that uses it.

### 2. Own password change keeps this browser signed in
The filter compares the password hash stored in the session. After a successful own password change, the current session must get the new user data. Add this to `UserSessionService`:
```java
/**
 * Keeps this browser signed in after an own-password change: ActiveUserFilter compares the
 * password hash stored in the session, so the session needs the new one.
 */
public void refreshCurrentSession(User user, HttpServletRequest request, HttpServletResponse response) {
    UserPrincipal updated = new UserPrincipal(user);
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(updated, null, updated.getAuthorities()));
    SecurityContextHolder.setContext(context);
    new HttpSessionSecurityContextRepository().saveContext(context, request, response);
}
```
`AccountController.changePassword` calls it right after `expireOtherSessions`. Do not put this code into the controller: `ControllerLayerTest` refuses the word `...Repository` there.

### 3. Sessions in a file: `application-prod.yml`, under `server.servlet.session`
```yaml
      # Keeps logins and carts over a normal restart. See docs/security.md: the folder must be private.
      persistent: ${SESSION_PERSISTENT:false}
      store-dir: ${SESSION_STORE_DIR:}
```
It is OFF unless the owner turns it on, because the folder must be made private first. This edit of `application-prod.yml` is part of the task.

## Speed rules
- Measured on PostgreSQL: with `SUPPORTS` the check adds about 0.5 to 3 ms per page. A normal `@Transactional` is slower, because it needs an extra trip to the database for the commit. `SUPPORTS` still joins a transaction that is already open.
- The check is ONE small query by primary key per page. Do not load the whole user, do not add a cache, and do not add a second query.
- CSS, JS and fonts cost no query. `/actuator/health` has no login, so it costs none either.
- The password check at login takes about 0.1 seconds on purpose (BCrypt). It protects the passwords. Do not make it faster.

## Files in scope (nothing else)
- NEW: `src/main/java/com/example/shoppos/user/ActiveUserFilter.java`
- CHANGED in `src/main/java/com/example/shoppos/`: `user/UserRepository.java`, `user/CurrentUserService.java`, `user/UserSessionService.java` (ONLY the new method), `user/AccountController.java`, `common/config/SecurityConfig.java`
- CHANGED: `src/main/resources/application-prod.yml` (ONLY the lines above)
- NEW tests in `src/test/java/com/example/shoppos/`: `RestartTest.java`, `user/ActiveUserFilterTest.java`
- CHANGED docs: `README.md`, `docs/security.md`, `docs/architecture.md`, `docs/flows.md`, `docs/README.md`, `CLAUDE.md` (ONLY the edits under "Docs")
- `TASK-24-login-restart.md` (this file)
- CHANGED existing tests, ONLY as described under "Existing tests": `common/web/ErrorPagesChromeTest.java`, `report/ProfitReportControllerTest.java`, `user/AdminUserControllerTest.java`
- NO new dependency (no Spring Session), no migration, no change to any other existing test, `Cart` or `LoginAttemptService`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt. Never touch `data/` or any `*.mv.db` file.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report. If an existing test that is not named under "Existing tests" fails, STOP and report which one; do not change it.

## Tests

### `RestartTest` (a real restart)
Plain JUnit, no Spring test annotations. Start the app with `new SpringApplicationBuilder(ShopPosApplication.class).run(...)`: profile `test`, `--server.port=0`, `--server.address=127.0.0.1`, an H2 FILE database and `--server.servlet.session.store-dir` in a JUnit `@TempDir`, `--server.servlet.session.persistent=true`. Use `java.net.http.HttpClient` with one `CookieManager` per browser. Stop the app with `context.close()`, then start it again. Always close it in the end, also when a check fails.

| Case, after the restart (or as named) | Expected |
|---|---|
| Cashier with 1 item in the cart opens `/pos` | still signed in, the item is still there |
| That cashier is then disabled | the very next page goes to `/login?expired`; enabling the account again does not bring the old session back |
| An admin resets another cashier's password | that cashier's next page goes to `/login?expired` |
| A cashier changed their own password before the restart | that browser is still signed in |
| `SESSIONS.ser` after the start | deleted, because it was read |
| `SESSIONS.ser` contains rubbish | the app starts; old browsers go to the login page; a new login works |

### `ActiveUserFilterTest` (`@SpringBootTest`, `@AutoConfigureMockMvc`, profile `test`)
Sign in with the real login form and keep the `MockHttpSession`. Change the user directly in the database (repository), NOT through `UserAdminService`: this proves that the filter works without the session registry.

| Case | Expected |
|---|---|
| Nothing changed | 200 |
| `enabled` = false, new password hash, or other role (one test each) | redirect to `/login?expired`, the session is invalid |
| User deleted from the database | redirect to `/login?expired`, no 500 |
| `POST /pos/checkout` with a filled cart after the user was disabled | redirect, no sale saved, stock unchanged |
| Own password change in browser A, browser B signed in too | A stays signed in for the next pages, B is signed out |
| `/css/app.css` and `/login` without a login | 200 |
| Number of queries | with a spy on `CurrentUserService`: `isStillValid` is called once for `/pos` and never for `/css/app.css` |

### Existing tests (9 tests in these classes fail with the check, for good reasons)
- `ErrorPagesChromeTest` and `ProfitReportControllerTest` sign in as users who are not in the database. The filter is right to refuse them. Make both classes `@Transactional`, inject `UserRepository`, and save the user in the helper methods: `new UserPrincipal(users.save(new User(...)))`. The helpers are no longer `static`. No test method may change.
- `AdminUserControllerTest.adminPostEnabledFalse_disablesCashierAndCashierCannotDisable`: a disabled cashier is now signed out. First let the still ENABLED cashier send the same request and expect 403, before the admin disables them. After that, the disabled cashier gets a redirect to `/login?expired`, and the account is still disabled in the database.

Write `ActiveUserFilterTest` first and record that the "changed" cases fail on the unchanged code.

## Docs
- `docs/security.md`, "Sessions": the new check (what it compares, one query per page), sessions in a file (off by default), and update the table of events and the "Known limits" line. Add how to turn it on:
  1. Create a folder only the app's user can open: `install -d -m 700 -o shoppos -g shoppos /var/lib/shoppos/sessions`. Create it BEFORE the first start.
  2. Set `SESSION_PERSISTENT=true` and `SESSION_STORE_DIR=/var/lib/shoppos/sessions`.
  3. Never put this folder into backups or Git. The file holds live logins and password hashes, and a person who can CHANGE it could run code inside the app.
  4. Stop the app normally (`systemctl stop`). After a crash or a power cut the file does not exist: everyone signs in again and carts are empty. Saved sales are never affected.
  5. A restart does not extend the 30-minute limit: the time of the last click is saved too (tried on PostgreSQL).
  6. If an update changes the session classes, the old file cannot be read. Then everyone signs in again; this is safe.
- `README.md`, "Deploying to production": the two variables in item 2, with a link to `docs/security.md`; correct "A restart logs everybody out" in item 4.
- `docs/architecture.md`: the sentence "A restart empties every cart, signs everyone out" and the "Survives a restart" table. `docs/flows.md`: the "app restart - cart lost" arrow. All of them now say: lost, unless `SESSION_PERSISTENT=true` and the app was stopped normally. Lockouts are still cleared.
- `CLAUDE.md`: in the line about carts and lockouts: carts can survive a normal restart (`SESSION_PERSISTENT`), lockouts do not; still one app instance only.
- `docs/README.md`: add TASK-24 to the sentence that lists the tasks.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), every case in both tables has a test, and the browser check in the prompt is done.

## Out of scope (list as follow-ups, do not do)
Spring Session and more than one app copy, keeping the wrong-password counters over a restart, faster CSS and JS (TASK-32), "remember me".
