# Security

How the app decides who may do what, and what protects it. Source: `common/config/SecurityConfig.java`,
`user/LoginAttemptService.java`, `user/UserSessionService.java`, `common/web/GlobalExceptionHandler.java`.

## Who can open which URL

Rules are checked top to bottom; the first match wins.

```mermaid
flowchart TD
    req["Incoming request"] --> pub{"/css/** /js/** /vendor/** /fonts/**<br/>/login /error ?"}
    pub -- yes --> allow["Allowed, no sign-in"]
    pub -- no --> auth{"Signed in?"}
    auth -- no --> login["Redirect to /login"]
    auth -- yes --> pos{"/pos/**<br/>GET /products<br/>/sales/id/receipt ?"}
    pos -- yes --> both["ADMIN or CASHIER"]
    pos -- no --> adm{"/products/** /categories/**<br/>/inventory/** /sales/** /admin/** ?"}
    adm -- yes --> admin{"ADMIN?"}
    admin -- yes --> ok["Allowed"]
    admin -- no --> deny["403 page"]
    adm -- no --> any["Any signed-in user<br/>( / , /account/** , /logout )"]
```

| Area | Admin | Cashier |
|---|---|---|
| Register `/pos/**` | yes | yes |
| Product list `GET /products` | yes, with cost prices | read-only, cost prices hidden |
| Receipt `/sales/{id}/receipt` | any sale | **own sales only**; another cashier's receipt returns 404, so ids cannot be probed |
| Products, categories, inventory, sales list, void, users, dashboard | yes | no (403) |
| Own account `/account/**` | yes | yes |

Defence in depth: `SaleService.voidSale` also carries `@PreAuthorize("hasRole('ADMIN')")`, so the void stays
admin-only even if a URL rule is changed by mistake. `GlobalExceptionHandler` rethrows `AccessDeniedException`
and `AuthenticationException`, so such a refusal becomes a proper 403 or login redirect, not a 500 page.

## Passwords

- Stored as BCrypt hashes only.
- `PasswordPolicy` applies to every new password (see [use-cases.md](use-cases.md#password-policy-uc8-uc17)),
  including the first admin password in prod.
- Changing your own password needs the current one; a wrong current password counts as a failed login.

## Failed logins

```mermaid
flowchart LR
    f["5th failed attempt<br/>for a username"] --> role{"Role"}
    role -- cashier --> lock["Locked 10 minutes"]
    role -- admin --> thr["Throttled: wait 5 s, then 10, 20, 40 ...<br/>at most 300 s per attempt"]
    thr --> reset["Counter clears 10 minutes after the 5th failure,<br/>or on a successful login"]
```

- Admins are never locked out completely, so a stranger guessing passwords cannot keep the only admin out of
  the system; they are slowed down instead.
- While an existing account is locked or throttled, the password is not checked and the attempt is not
  counted. Failures for names that do not exist (including a wrong-case spelling of a real name) are always
  counted, under the lowercase name.
- The message on the login page is the same for every failure, so it reveals nothing about the account.
- Counters live in memory: a restart clears them, and they are per app instance (see
  [architecture.md](architecture.md)).

The full state machine is in [flows.md](flows.md#failed-logins-for-one-username).

## Sessions

| Setting | Value |
|---|---|
| Idle timeout (prod) | 30 minutes |
| Cookie (prod) | `HttpOnly`, `Secure` (unless `SESSION_COOKIE_SECURE=false`), `SameSite=Lax` |
| Sessions per user | unlimited (`maximumSessions(-1)`), but all are tracked in a `SessionRegistry` |
| Expired session lands on | `/login?expired` (the login page shows no special message for it) |

Sessions are ended on purpose when:

| Event | Sessions ended |
|---|---|
| User changes own password | all of that user's **other** sessions, the current one stays |
| Admin resets a user's password | **all** of that user's sessions, after the database commit |
| Admin disables a user | **all** of that user's sessions, after the database commit |

Waiting for the commit means a rolled-back change never signs anyone out.

## Browser protections

| Protection | How |
|---|---|
| CSRF | Spring Security's token on every POST. Forms carry it as a hidden field; htmx requests get it from the `_csrf` meta tag via `static/js/app.js`. |
| Content Security Policy | `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'` |
| No inline code | No inline scripts or styles anywhere, which the CSP above enforces. htmx's own injected style is turned off (`includeIndicatorStyles:false` in the `htmx-config` meta tag). |
| Clickjacking | `frame-ancestors 'none'` plus Spring Security's default `X-Frame-Options: DENY` |
| Other default headers | `X-Content-Type-Options: nosniff`, cache control on pages |
| Output escaping | Thymeleaf `th:text` escapes everything by default |

## Errors

```mermaid
flowchart TD
    ex["Exception in a controller or service"] --> kind{"Type"}
    kind -- "BusinessRuleException,<br/>OptimisticLockingFailureException,<br/>DataIntegrityViolationException,<br/>bad parameter type" --> friendly{"htmx request?"}
    friendly -- yes --> toast["Error toast, page not swapped"]
    friendly -- no --> back["Redirect back with the error toast"]
    kind -- "NotFoundException under /sales,<br/>missing static file" --> nf["404 page"]
    kind -- "AccessDenied / Authentication" --> sec["Rethrown: 403 page or login redirect"]
    kind -- "anything else, including<br/>NotFoundException outside /sales" --> err["Logged, generic 500 page"]
```

- **Redirect back** uses the `Referer` header only when it points to this same host and is a normal path;
  anything else (another site, `//evil.com`, `/\evil.com`) goes to `/`. This prevents an open redirect.
- Known issue: only `SaleController` maps `NotFoundException` to 404. An unknown id on product, category or
  inventory pages falls into the catch-all and shows the 500 page.
- In prod, error responses never include stack traces, exception messages or binding errors.

## Logging

- Usernames are passed through `LogSanitizer.safe` before logging: at most 64 characters, anything other
  than ASCII letters, digits and `. _ @ -` becomes `_` (so Arabic letters are logged as `_`). This stops fake log
  lines being injected.
- Admin actions are logged as `Admin action: ...`.
- Passwords are never logged.

## Startup guards

The app refuses to start when:

| Condition | Message starts with |
|---|---|
| No `dev`, `test` or `prod` profile is active | `No Spring profile is active.` |
| Not dev/test and `APP_ADMIN_PASSWORD` is empty (first start only) | `APP_ADMIN_PASSWORD must be set` |
| Prod and the admin password is the dev default | `APP_ADMIN_PASSWORD must not be the default value` |
| Prod and the admin password fails the password policy | `APP_ADMIN_PASSWORD is too weak:` |

The admin-password checks run only when the admin user does not exist yet.

## Known limits

- One app instance only: carts, login counters and the session registry are in memory.
- No two-factor login.
- HTTPS is expected from a reverse proxy in front of the app (`forward-headers-strategy: framework`).
