# TASK-19 — Admin login throttle that grows after each failure

Branch: `admin-throttle-growth` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
After 5 failed logins a cashier is locked for 10 minutes. An admin is never locked, on purpose: locking the only admin out would block the shop. Instead, an admin must wait `app.security.admin-throttle-seconds` (5 s) between attempts. That flat 5 s still allows about 125 guesses every 10 minutes. The wait should double after each further failure, up to a cap, so guessing slows down sharply while the real admin is never locked for long.

## Files in scope (nothing else)
- `src/main/java/com/example/shoppos/user/LoginAttemptService.java`
- `src/test/java/com/example/shoppos/user/LoginAttemptServiceTest.java`
- `src/test/java/com/example/shoppos/user/LoginThrottlingIntegrationTest.java`: ONLY the test `adminIsNeverLockedAcrossFiftyFailuresSpacedFiveSecondsApart` (see "Existing tests that must change")
- `README.md`: ONLY item 10 of "Deploying to production" (the admin lockout sentence)
- `TASK-19-admin-throttle-growth.md` (this file)
- NO change to `application*.yml`, `AppUserDetailsService`, `AuthenticationEventListener`, `SecurityConfig`, `pom.xml`.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt, editing `application*.yml`.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- This task needs no browser check. Do not start the app and do not touch `data/`.

## Change (`LoginAttemptService`)
- Add `private static final int ADMIN_THROTTLE_MAX_SECONDS = 300;`. Add no new config property.
- Admin wait after the latest failure:
  `wait = min(adminThrottleSeconds * 2^(failureCount - maxAttempts), ADMIN_THROTTLE_MAX_SECONDS)`, for `failureCount >= maxAttempts`.
  With the defaults this is 5 s, 10 s, 20 s, 40 s, 80 s, 160 s, then 300 s for every later failure. Compute the shift safely: limit the exponent (for example to 10) so a large `failureCount` cannot overflow.
- Keep today's reset window: the count still resets `lock-minutes` (10 min) after the 5th failure. With the defaults the waits 5+10+20+40+80+160 s fit in that window, so an attacker gets about 11 guesses per 10 minutes instead of about 125. The 300 s cap only applies when `lock-minutes` is set higher. This is intended. Do not change the window.
- `isLocked(username, Role.ADMIN)` returns true only while `now < lastModified + wait`. Everything else in `isLocked` and `loginFailed` stays as it is. That includes the cashier rules, the 10-minute window reset, eviction, the "Possible guessing" warning, and the fact that attempts made while throttled are not counted (they never reach the password check).
- The existing warning log line stays. Do not log the wait or any password.

## Existing tests that must change (allowed for this task only; do not change any other existing test)
`LoginAttemptServiceTest.adminIsNeverHardLocked` and `LoginThrottlingIntegrationTest.adminIsNeverLockedAcrossFiftyFailuresSpacedFiveSecondsApart` space the 50 failures 5 s apart. With a growing wait, later attempts would land inside the wait, so these tests no longer describe the rule. Change ONLY the spacing from `Duration.ofSeconds(5)` to `Duration.ofSeconds(300)` (the cap). Rename the integration test to `adminIsNeverLockedAcrossFiftyFailuresSpacedAtTheCap`. Keep every assertion. The point of the test is unchanged: after waiting the longest possible wait, an admin can always log in with the right password.
`adminThrottleRejectsWithinWindowAndAllowsAfter` and `adminThrottleRejectsWithinFiveSecondsWithoutCountingAndAllowsAfter` must pass UNCHANGED (the first wait is still 5 s).

## New tests (`LoginAttemptServiceTest`, with the existing mutable clock)
- Growing wait (default service, `lockMinutes` 10): fail 5 times, then for each expected wait in 5, 10, 20, 40, 80, 160 s: at `wait - 1` s `isLocked(admin)` is true, at `wait` s it is false, then fail once more.
- Window still resets: continuing that test, once 10 minutes have passed since the 5th failure, `isLocked(admin)` is false and the next 4 failures cause no wait.
- Cap: with `new LoginAttemptService(clock, 5, 120, 10000, 5)` (120-minute window), after 30 failures (each made once the current wait has passed), the wait is exactly 300 s: locked at 299 s, free at 300 s.
- Success resets: after a growing wait, `loginSucceeded` makes the next failure count from scratch (no wait until 5 failures again).
- Cashiers unchanged: a cashier is still locked for `lockMinutes` after 5 failures.
- The growing-wait test must FAIL on current main. Report the failing run and the passing run.

## README item 10
Replace "throttled (5 s between attempts after 5 failures)" with: "throttled after 5 failures: the wait starts at 5 s and doubles after each further failure (up to 5 minutes); the count resets 10 minutes after the 5th failure". Keep the rest of item 10 as it is.

## Done when
`./mvnw -q clean verify` passes and the report shows the new test failing before the change and passing after.

## Out of scope (list as follow-ups, do not do)
Keeping admin failures past the 10-minute window; per-IP limits; storing lockouts in the database; a config property for the cap.
