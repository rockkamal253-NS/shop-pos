# TASK-21 — Health check URL for monitoring (Actuator, health only)

Branch: `health-endpoint` (from `origin/main`). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
There is no URL a monitor (uptime checker, Docker/systemd health check, the reverse proxy) can call to ask "is the app up and can it reach its database?". Today the only option is loading `/login`, which says nothing about the database.

## Approval
The owner approved adding exactly ONE dependency, by name: `org.springframework.boot:spring-boot-starter-actuator` (version managed by the Spring Boot parent — do NOT write a `<version>`). No other dependency may be added.

## Files in scope (nothing else)
- `pom.xml` (add the one dependency, nothing else)
- `src/main/resources/application.yml` (a new `management:` block only)
- `src/main/java/com/example/shoppos/common/config/SecurityConfig.java` (one new permit rule only)
- `src/test/java/com/example/shoppos/common/config/HealthEndpointTest.java` (NEW)
- `README.md` (one sentence in "Deploying to production")
- `TASK-21-health-endpoint.md` (this file)
- NO change to `application-dev.yml`, `application-prod.yml`, any other Java file, templates or migrations.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.
- No browser check needed. Do not start the app and do not touch `data/`.

## Required behaviour
1. `GET /actuator/health` works WITHOUT signing in and returns HTTP 200 with the body `{"status":"UP"}` and nothing else: no `components`, no `details`, no database name, no disk numbers. When the database is down it returns 503 with `{"status":"DOWN"}` (Actuator's default; no test needed for DOWN).
2. Every other Actuator endpoint is OFF and not exposed: `/actuator`, `/actuator/info`, `/actuator/env`, `/actuator/beans`, `/actuator/metrics`, `/actuator/heapdump`, `/actuator/loggers`, `/actuator/health/db`, etc. Exposing them to admins is NOT wanted either.
3. Security: add ONE rule `requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()` next to the existing public rule. Do not add `/actuator/**` to any rule. Everything else under `/actuator` stays covered by `anyRequest().authenticated()` (an anonymous request is redirected to `/login`; a signed-in user gets 404 because the endpoint does not exist).
4. The CSP and other security headers must still be sent on `/actuator/health` (they are, if you only add the permit rule).

## Suggested configuration (`application.yml`)
Use Spring Boot 4.2 property names. Verify each one against the Spring Boot 4.2 reference documentation — do not guess. Expected shape:
```yaml
management:
  endpoints:
    access:
      default: none          # every endpoint off unless listed below
    web:
      exposure:
        include: health      # only health is reachable over HTTP
      discovery:
        enabled: false       # no /actuator links page
  endpoint:
    health:
      access: read-only
      show-details: never
      show-components: never
```
If a property name above is wrong for 4.2, use the correct one and say so in your report. The tests below decide what "correct" means.

## Tests (`HealthEndpointTest`, `@SpringBootTest` + `@AutoConfigureMockMvc` + `@ActiveProfiles("test")`, like `ErrorPagesTest`)
- Anonymous `GET /actuator/health` → 200, JSON `$.status` = `UP`, `$.components` does not exist, `$.details` does not exist.
- Anonymous `GET /actuator/health` → response has a `Content-Security-Policy` header.
- Anonymous `POST /actuator/health` (with CSRF) → NOT 200 (any of 302/401/403/404/405 is fine; assert `status().is(not(200))` or equivalent).
- Anonymous `GET /actuator/env` → redirect to `/login` (3xx, `redirectedUrlPattern("**/login")`).
- Signed in as ADMIN (`user("admin").roles("ADMIN")`): each of `/actuator`, `/actuator/info`, `/actuator/env`, `/actuator/beans`, `/actuator/metrics`, `/actuator/heapdump`, `/actuator/loggers`, `/actuator/health/db` → 404 (a `@ParameterizedTest`).
- Run `HealthEndpointTest` BEFORE adding the dependency and record that it FAILS (the health test gets a login redirect). Then make the change.

## README
In "Deploying to production", add one sentence: monitors can call `GET /actuator/health` (no login; returns only `{"status":"UP"}` or 503 `{"status":"DOWN"}`); the reverse proxy may keep it internal-only.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), and the report shows `HealthEndpointTest` failing before and passing after.

## Out of scope (list as follow-ups, do not do)
Liveness/readiness groups, metrics/Prometheus, `info` endpoint, a separate management port, custom health indicators.
