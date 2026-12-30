# Security

How the app decides who may do what, and what protects it. Source: `web/SecurityConfig.java`,
`user/LoginAttemptService.java`, `user/UserSessionService.java`, `web/GlobalExceptionHandler.java`.

## Who can open which URL

Rules are checked top to bottom; the first match wins.

```mermaid
flowchart TD
    req["Incoming request"] --> pub{"/css/** /js/** /vendor/** /fonts/** /favicon*.svg<br/>/login /login/code /error ?"}
    pub -- yes --> allow["Allowed, no sign-in"]
    pub -- no --> auth{"Signed in?"}
    auth -- no --> login["Redirect to /login"]
    auth -- yes --> pos{"/pos/**<br/>GET /products<br/>/sales/id/receipt ?"}
    pos -- yes --> both["ADMIN or CASHIER"]
    pos -- no --> adm{"/products/** /categories/**<br/>/inventory/** /sales/** /admin/** /account/code/** ?"}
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
| Products, categories, inventory, sales list, void, returns (`/sales/{id}/return`), users, dashboard, profit report (`/admin/reports/profit`), day closing (`/admin/reports/closing`), audit log (`/admin/audit`) | yes | no (403) |
| Own account `/account/**` | yes | yes |
| Own login code `/account/code` | yes | no (403) |

Creating, enabling or disabling a user and resetting a password are saved in the same transaction as their audit
row, so none of them can happen without a record. Disabling an admin locks all admin rows first, so two admins
who disable each other at the same moment cannot leave the shop without an admin.

Every change of a saved user locks the user's row first and works on the newest values. So an own password change
cannot enable a user again whom an admin disabled at that moment, and cannot replace a password an admin just set:
it is refused, and the user has to sign in again. The other way round, disabling a user keeps a new password.

Defence in depth: the services check the role too, with `@PreAuthorize`. So an admin action stays admin-only even if
a URL rule is changed by mistake or a new page is added without one. Products, categories, users, dashboard, reports,
returns and the audit log are locked as a whole class; stock adjustments, the sales list and voiding are locked per
method. Open to cashiers are only the product search and what the register needs. `AdminLockTest` fails when a new
service method is neither locked nor listed there as open. `GlobalExceptionHandler` rethrows `AccessDeniedException`
and `AuthenticationException`, so such a refusal becomes a proper 403 or login redirect, not a 500 page.

### Expired login

- A normal page redirects to `/login`; after the login the browser returns to the page it asked for.
- An htmx request gets 401 with an `HX-Redirect` header, so the browser opens the login page as a page of its own
  (`LoginPage`). Such a request is never remembered, because it loads only a part of a page.
- The CSRF token is in the session, so a POST after the expiry fails on the token. When nobody is signed in, it leads
  to the login page too. A signed-in user with a wrong token still gets 403. Nothing is executed in either case.

## Passwords

- Stored as BCrypt hashes only.
- `PasswordPolicy` applies to every new password (see [use-cases.md](use-cases.md#password-policy-uc8-uc17)),
  including the first admin password in prod.
- Changing your own password needs the current one; a wrong current password counts as a failed login.

## Login code for admins

An admin can turn on a second step at `/account/code`. After the password, the app then asks for 6 digits from an
authenticator app on the phone, at every sign-in. So a stolen password alone is not enough. It is optional, and the
dashboard reminds admins who do not use it.

```mermaid
flowchart TD
    pw["Right password"] --> on{"Login code on?"}
    on -- no --> in["Signed in"]
    on -- yes --> ask["/login/code, nobody is signed in yet<br/>at most 5 minutes"]
    ask --> ok{"Code right?"}
    ok -- yes --> in
    ok -- "5 times wrong" --> wait["Wait 10 minutes, then 20, 40 ...<br/>at most 1 day"]
    wait --> ask
```

- **Nothing is open between the two steps.** For Spring Security the password step ends as a failed login
  (`LoginCodeSignIn`), so no page and no session belongs to the user before the code is right.
- **Each code works once** and for about 30 seconds before and after its own time. The clocks of the server and the
  phone must be right.
- **10 backup codes** replace the phone when it is lost. They are shown once, and each works once.
- **Turning it on** needs the password and a first right code, and signs out the user's other browsers. **Turning it off**
  or making new backup codes needs a code. Another admin can turn it off on the Users page.
- **Wrong codes** are counted apart from wrong passwords. A browser this user signed in with before has its own count, so
  a stranger who knows the password cannot lock the user out there. An admin who resets the password clears the count.
- **In the database** the secret is encrypted (AES-GCM) and the backup codes are hashed with `APP_SECURITY_CODEKEY`, which
  is only in the server settings. So a stolen backup holds no working codes.
- **Without that key** login codes cannot be turned on. If the key is lost or changed later, no code of an admin works
  any more, and the log says why. See "Nobody can sign in" in [launch.md](launch.md#nobody-can-sign-in).

## Failed logins

```mermaid
flowchart LR
    f["5th failed attempt<br/>for a username"] --> role{"Role"}
    role -- cashier --> lock["Locked 10 minutes"]
    role -- admin --> thr["Throttled: wait 5 s, then 10, 20, 40 ...<br/>at most 300 s per attempt"]
    thr --> reset["Counter clears 10 minutes after the 5th failure,<br/>or on a successful login"]
```

- During an attack an admin can still sign in from a browser they used before; a new browser may have to
  wait up to 5 minutes per attempt (the counter resets 10 minutes after the 5th failure, or on a successful
  login).
- **Device cookie (`SHOPPOS_DEVICE_<userId>`):** after a successful login the browser gets an `HttpOnly`,
  `SameSite=Lax` cookie valid for 180 days (`Secure` follows `server.servlet.session.cookie.secure`), holding
  an HMAC-SHA256 keyed by the user's current BCrypt password hash. Failures from known browsers and from all
  other browsers are counted separately, so a stranger cannot block a known browser. The cookie stops working
  when the password changes (the browser used for an own password change gets a new one at once), and it never
  signs anybody in or skips the password.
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
| Sessions in a file | off by default; see [Keeping logins over a restart](#keeping-logins-over-a-restart) |

On every page, `user/ActiveUserFilter.java` checks that the account still exists, is enabled, and has the same
password hash and role as at the login. If not, the session ends at once. This also covers sessions that were
restored after a restart, which the `SessionRegistry` does not know. The cost is one small query per page;
static files need none.

Sessions are ended on purpose when:

| Event | Sessions ended |
|---|---|
| User turns on the login code | all of that user's **other** sessions |
| User changes own password | all of that user's **other** sessions; the current one stays and gets the new password hash |
| Admin resets a user's password | **all** of that user's sessions, after the database commit |
| Admin disables a user | **all** of that user's sessions, after the database commit |

| The account is disabled or deleted, or its password or role changes, in any other way | all of that user's sessions, at their next page |

Waiting for the commit means a rolled-back change never signs anyone out.

### Keeping logins over a restart

By default a restart signs everyone out and empties the carts. The app can save the sessions to a file when it
stops and read them back when it starts:

1. Create a folder that only the app's user can open, **before** the first start:
   `install -d -m 700 -o shoppos -g shoppos /var/lib/shoppos/sessions`
2. Set `SESSION_PERSISTENT=true` and `SESSION_STORE_DIR=/var/lib/shoppos/sessions`.
3. Never put this folder into backups or Git. The file holds live logins and password hashes, and a person who
   can **change** it could run code inside the app.
4. Stop the app normally (`systemctl stop`). After a crash or a power cut there is no file: everyone signs in
   again and carts are empty. Saved sales are never affected.

A restart does not extend the 30-minute limit, because the time of the last click is saved too. If the file is
damaged, or an update changed the session classes, everyone signs in again; the app still starts. Login
lockouts are not saved.

## Browser protections

| Protection | How |
|---|---|
| CSRF | Spring Security's token on every POST. Forms carry it as a hidden field; htmx requests get it from the `_csrf` meta tag via `static/js/app.js`. |
| Content Security Policy | `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'` |
| No inline code | No inline scripts or styles anywhere, which the CSP above enforces. htmx's own injected style is turned off (`includeIndicatorStyles:false` in the `htmx-config` meta tag). |
| Clickjacking | `frame-ancestors 'none'` plus Spring Security's default `X-Frame-Options: DENY` |
| Other default headers | `X-Content-Type-Options: nosniff` |
| Browser cache | Pages are never kept (`Cache-Control: no-store`), because they show private data. CSS, JS, fonts and the tab icon are public: browsers keep them for a year, and their names contain a hash of the content, so a changed file gets a new address. |
| Compression | Only CSS and JS. Pages are not compressed, because they contain secrets such as the CSRF token, and the size of a compressed page can give hints about them (BREACH attack). |
| Output escaping | Thymeleaf `th:text` escapes everything by default |

## Errors

```mermaid
flowchart TD
    ex["Exception in a controller or service"] --> kind{"Type"}
    kind -- "BusinessRuleException,<br/>OptimisticLockingFailureException,<br/>DataIntegrityViolationException,<br/>bad parameter type" --> friendly{"htmx request?"}
    friendly -- yes --> toast["Error toast, page not swapped"]
    friendly -- no --> back["Redirect back with the error toast"]
    kind -- "NotFoundException - unknown id,<br/>missing static file" --> nf["404 page"]
    kind -- "AccessDenied / Authentication" --> sec["Rethrown: 403 page or login redirect"]
    kind -- "missing or unreadable value,<br/>wrong HTTP method" --> wrong["4xx page (400, 405, 415)"]
    kind -- "anything else" --> err["Logged, generic 500 page"]
```

- **Redirect back** uses the `Referer` header only when it points to this same host and is a normal path;
  anything else (another site, `//evil.com`, `/\evil.com`) goes to `/`. This prevents an open redirect.
- A `DataIntegrityViolationException` with SQL state 23505 says that another record already uses the value; any other
  one says that the record is referenced by other data.
- An unknown id on any screen (product, category, stock history, sale) shows the 404 page
  (`GlobalExceptionHandler.handleNotFound`, covered by `NotFoundPagesTest`).
- In prod, error responses never include stack traces, exception messages or binding errors.

## Logging

- Usernames are passed through `LogSanitizer.safe` before logging: at most 64 characters, anything other
  than ASCII letters, digits and `. _ @ -` becomes `_` (so Arabic letters are logged as `_`). This stops fake log
  lines being injected.
- Admin actions on users are also written to the application log as `Admin action: ...`.
- Passwords are never logged.

## Audit log

Important events are saved in the `audit_log` table (migration V4) by `AuditService`. The app only ever
inserts rows; the one exception is the nightly purge of old login and cart rows.

| Event (`action`) | Recorded by |
|---|---|
| `LOGIN_SUCCESS`, `LOGIN_FAILED`, `LOGIN_LIMIT_REACHED` | `AuthenticationEventListener` (and `AccountService` for `LOGIN_FAILED` / `LOGIN_LIMIT_REACHED` on a wrong current password) |
| `USER_CREATED`, `USER_PASSWORD_RESET`, `USER_ENABLED`, `USER_DISABLED` | `AdminUserController` |
| `PASSWORD_CHANGED` (own password) | `AccountService` |
| `LOGIN_CODE_ON`, `LOGIN_CODE_OFF`, `LOGIN_BACKUP_CODES_RENEWED` | `LoginCodeService` |
| `LOGIN_CODE_FAILED` (the password was right: somebody may know it), `LOGIN_BACKUP_CODE_USED` | `LoginCodeCheck` |
| `CART_ITEM_REMOVED` (old and new quantity, value; `reason=stock` when the stock ran out) | `CartService`, for every lowered or removed quantity |
| `CART_CLEARED` (units, value, products) | `CartService.discard` |
| `CART_ABANDONED` (units, value, products) | `AbandonedCartListener`, when a session ends with items in the cart: sign-out, expired login, disabled account |
| `SALE_DISCOUNTED` (type, value, amount, total) | `SaleService.completeSale` |
| `SALE_VOIDED` (total, item count and reason) | `SaleService.voidSale` |
| `SALE_RETURNED` (refund, payment, units, restocked and reason) | `SaleReturnService.returnItems` |
| `PRODUCT_CREATED`, `PRODUCT_UPDATED` (old -> new value of each changed field), `PRODUCT_DELETED` | `ProductService` |
| `STOCK_ADJUSTED` (type, delta, new stock, note) | `InventoryService.adjust` |
| `SELF_CHECK_FAILED` (number of products and sales that do not add up) | `SelfCheckJob`, as `system` |

- Each row has the time, the acting username and id (or `system`), the action, the target (type, id,
  label) and short details. No passwords, no client IP.
- Business events are saved in the same transaction as the change, so a rolled-back change leaves no
  audit row. Login events are saved in their own transaction, and a failure to save one is logged but
  never blocks the sign-in.
- Usernames go through `LogSanitizer.safe`; other text has control characters replaced and is cut to the
  column size (details at most 1,000 characters).
- Failed-login rows are rate-limited so password guessing cannot flood the table: at most one row per
  username per minute and 20 rows per minute in total; `LOGIN_LIMIT_REACHED` has its own limit of 10 rows per
  minute in total. Suppressed rows are counted in a log warning.
- `AuditPurgeJob` runs every day at 03:00 (shop time zone) and deletes `LOGIN_SUCCESS`, `LOGIN_FAILED` and
  `LOGIN_LIMIT_REACHED` rows older than 90 days (`app.audit.login-retention-days`), and the three
  `CART_...` rows older than 365 days (`app.audit.cart-retention-days`). All other rows are kept.
- On PostgreSQL the database itself guards the history (migration V9): it refuses every change, delete or `TRUNCATE` of
  `audit_log` and `stock_movements`, whoever sends it. Migration V12 does the same for `sales`, `sale_items`,
  `sale_returns`, `sale_return_items` and `day_closings`; a sale can only be voided, once. For the first two tables the one exception is the nightly purge of rows past the ages
  above. A longer time can be configured; a shorter one is ignored with a warning. H2 (dev and tests) has no lock.
  The limit: the owner of the database can remove the lock, so it stops mistakes and harmful SQL sent through the
  app, not somebody who controls the server or its database password. The nightly self-check notices many such
  changes ([flows.md](flows.md#self-check-do-the-numbers-add-up)). A copy of the backups in another place helps there.
- Cart rows are saved before the cart changes. If a row cannot be saved, the item stays in the cart. Only a session
  that ends cannot wait: then the failure is logged. A cart that is lost in a crash or a restart leaves no row.
- Decimal number inputs over 40 characters or with an extreme exponent are refused by `SafeDecimalConverter`
  before parsing or any calculation (registered as both a Spring `Converter` and a custom `PropertyEditor` via
  `@InitBinder` so Spring never falls back to `CustomNumberEditor`).
- Admins can browse the audit log at `GET /admin/audit` (read only, filtered by date, username and action).

## Backups

- Backups are encrypted with a public key (`gpg`). The server cannot open them: the private key is kept elsewhere.
  This protects stolen backup files. It does not protect the live database from somebody who controls the server.
- The app gets only the time of the last good backup, from a small file. It cannot open the backup folder when the
  backup runs as its own system user. Only admins see the warning on the dashboard.
- Setup and restore: [backup.md](backup.md).

## Startup guards

The app refuses to start when:

| Condition | Message starts with |
|---|---|
| No `dev`, `test` or `prod` profile is active | `No Spring profile is active.` |
| Not dev/test and `APP_ADMIN_PASSWORD` is empty (first start only) | `APP_ADMIN_PASSWORD must be set` |
| Prod and the admin password is the dev default | `APP_ADMIN_PASSWORD must not be the default value` |
| `APP_SECURITY_CODEKEY` is set and shorter than 32 characters | `APP_SECURITY_CODEKEY is too short` |
| Prod and `APP_SECURITY_CODEKEY` is the dev value | `APP_SECURITY_CODEKEY must not be the development value` |
| Prod and the admin password fails the password policy | `APP_ADMIN_PASSWORD is too weak:` |

The admin-password checks run only when the admin user does not exist yet.

The dev profile listens only on `127.0.0.1`, because its admin password is public (README). `SERVER_ADDRESS`
changes that. Prod is not limited by default; [launch.md](launch.md) sets `SERVER_ADDRESS=127.0.0.1`.

## Known limits

- One app instance only: carts, login counters and the session registry are in memory. The session file does not change that.
- The login code is optional: an admin without it is protected by the password only. Cashiers have none.
- A form can have at most 8,100 fields (`server.tomcat.max-parameter-count`), enough to return a sale with 2,000
  different products. Tomcat's own limit of 1,000 was too low for a sale with more than about 250.
- HTTPS is expected from a reverse proxy in front of the app (`forward-headers-strategy: framework`).
