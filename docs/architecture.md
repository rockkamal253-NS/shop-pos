# Architecture

ShopPOS is one Spring Boot 4.2 application (Java 21). It renders HTML on the server with Thymeleaf and
updates parts of a page with htmx. There is no separate front-end app, no JSON API and no Node build:
every screen is an HTML page or an HTML fragment, and the whole app ships as one jar.

## Deployment

```mermaid
flowchart LR
    subgraph shop["Shop network"]
        till["Till browser<br/>cashier"]
        office["Office browser<br/>admin"]
    end

    proxy["Reverse proxy<br/>nginx or Caddy<br/>TLS + HSTS"]

    subgraph app["ShopPOS - exactly ONE instance"]
        boot["Spring Boot app<br/>profile prod, port 8080"]
        mem[("In memory<br/>session carts<br/>login lockouts<br/>session registry")]
        boot --- mem
    end

    db[("PostgreSQL<br/>schema by Flyway V1-V12")]
    backup["Nightly pg_dump, encrypted<br/>copied to a second place"]

    till -- "HTTPS" --> proxy
    office -- "HTTPS" --> proxy
    proxy -- "HTTP + X-Forwarded-Proto/Host" --> boot
    boot -- "JDBC, one transaction per change" --> db
    db -. "backup" .-> backup
    backup -. "time of the last good backup" .-> boot
```

- **One instance only.** Carts, login lockouts and the list of signed-in sessions live in the JVM. A second
  copy would not see them. A restart clears all lockouts. It also empties every cart and signs
  everyone out, unless `SESSION_PERSISTENT=true` and the app was stopped normally (see [security.md](security.md#keeping-logins-over-a-restart)).
- The app never terminates TLS. The proxy must overwrite any `X-Forwarded-*` header a client sends,
  because `server.forward-headers-strategy: framework` trusts them.
- Startup refuses to run without a `dev`, `test` or `prod` profile (`ShopPosApplication.requireKnownProfile`).
  In `prod` it also refuses a missing, default (`admin123`) or weak `APP_ADMIN_PASSWORD` (`AdminSeedRunner`, first start only, when the admin user does not exist yet).
- Dev uses an H2 file database (`./data/shoppos`), tests use in-memory H2, and the PostgreSQL-specific
  queries are also tested against a real PostgreSQL container (Testcontainers). All use the same migrations, except the locks (V9 and V12), which only PostgreSQL has.

## Layers and packages

Package by feature under `com.example.shoppos`. Controllers stay thin, business rules live in services,
and every write that touches stock or money runs in one transaction. Controllers never use a repository
directly, and `ControllerLayerTest` checks it. Packages must not use each other in a circle, and
`PackageCircleTest` checks it. `product` with `inventory` and `sale` is the one exception for now: a new product
records its first stock, and deleting a product looks for its sales. The work on branches will change that part.

```mermaid
flowchart TB
    subgraph web["Web layer"]
        sec["SecurityFilterChain<br/>login, roles, CSRF, CSP, sessions"]
        ctrl["Controllers<br/>Pos, Sale, Product, Category, Inventory,<br/>Dashboard, ProfitReport, DayClosing, AdminUser, Account, Home, Login"]
        adv["GlobalExceptionHandler<br/>CurrentUserAdvice + Toasts"]
        views["Thymeleaf templates<br/>pages + htmx fragments"]
    end

    subgraph svc["Service layer - @Transactional"]
        cart["CartService<br/>session cart + totals view"]
        sale["SaleService / SaleReturnService<br/>completeSale, voidSale, returnItems, search"]
        inv["InventoryService<br/>adjust, record movement"]
        prod["ProductService<br/>CategoryService"]
        dash["DashboardService"]
        rep["ProfitReportService<br/>DayClosingService"]
        usr["UserAdminService, AccountService<br/>LoginAttemptService, UserSessionService"]
        pricing["SalePricing<br/>pure money math"]
        audit["AuditService<br/>audit_log rows"]
        days["BusinessDays<br/>closed days"]
        check["SelfCheckJob<br/>nightly, compares saved numbers"]
    end

    subgraph data["Persistence"]
        repos["Spring Data JPA repositories"]
        flyway["Flyway migrations"]
    end

    db[(Database)]

    sec --> ctrl
    ctrl --> svc
    ctrl --> views
    adv -.-> ctrl
    cart --> pricing
    sale --> pricing
    sale --> inv
    prod --> inv
    sale --> days
    rep --> days
    sale --> audit
    prod --> audit
    inv --> audit
    usr --> audit
    check --> audit
    svc --> repos
    repos --> db
    flyway --> db
```

| Package | Contents |
|---|---|
| `common` | Small helpers that use no other package: session mutex, `FormatService` for money and dates, exceptions, `Toasts`, `LoginPage`, `StaticLinkFilter`, `LogSanitizer`, `SafeDecimalConverter`, `SignedInUser` |
| `web` | What applies to every page: `SecurityConfig` (CSP, `Clock` in `Africa/Cairo`, session registry), `CurrentUserAdvice`, `GlobalExceptionHandler` |
| `user` | `User` and `Role`, admin seed, `LoginAttemptService` (lockout and throttle), `TrustedBrowser` (device cookie), session expiry, `PasswordPolicy`, user admin, change password |
| `product` | `Product` (with `@Version`), `Category`, their services, controllers and forms |
| `inventory` | `StockMovement` ledger, manual adjustments, movement history |
| `sale` | `Sale`, `SaleItem`, `SaleReturn`, `SaleReturnItem`, session `Cart`, checkout, void and partial returns, the register (POS), receipts, sales history |
| `sample` | `DevSeedRunner`: sample cashier, categories and products, only in the `dev` profile |
| `dashboard` | Today's revenue and sale count, top 5 products this week, low-stock list, `BackupStatusService` (warning when the last good backup is too old) |
| `selfcheck` | `SelfCheckJob`: nightly 03:15 and at the start, compares stock with movements and sale totals with their lines; the dashboard shows the result |
| `report` | `ProfitReportService`, `ProfitReportController`, `DayClosingService`, `DayClosingController` — admin profit report and end-of-day closing |
| `day` | `BusinessDays` (the rule: nothing changes on a closed day), `DayClosing` / `day_closings`, `DayLock` |
| `audit` | `AuditEntry` / `audit_log`, `AuditService` (records events), `AuditLogService` / `AuditController` / `AuditFilterForm` (read-only admin screen at `/admin/audit`), `AuditPurgeJob` (nightly 03:00 delete of login rows older than 90 days and cart rows older than 365 days) |

## Front end

| Part | What it is |
|---|---|
| Pages | 25 Thymeleaf templates under `src/main/resources/templates/` |
| Interactivity | htmx 2.0.4, vendored in `static/vendor/` (no CDN) |
| Styling | Tailwind CSS 3.4, prebuilt into `static/css/app.css` by `scripts/build-css.sh` (standalone CLI, no Node) |
| JavaScript | About 430 lines of plain JS in `static/js/`: CSRF header for htmx, toasts, confirm dialog, register (queue, fields, scan box), receipt printing, stock form toggle |
| Static files | Browsers keep them for a year. `StaticLinkFilter` writes the content hash into the links: `/css/app.css` becomes `/css/app-<hash>.css` |
| Font | Inter, self-hosted |

No inline scripts, event handlers or styles exist in any template (a test enforces this), which is what
allows the strict Content Security Policy described in [security.md](security.md).

## How an htmx request works

Most register actions swap one fragment instead of reloading the page. Toasts travel in the `HX-Trigger`
response header and `app.js` shows them.

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser - htmx + app.js
    participant F as Security filters
    participant C as PosController
    participant S as CartService
    participant T as Thymeleaf

    B->>F: POST /pos/cart/add/42 with X-CSRF-TOKEN header
    F->>F: signed in, role CASHIER or ADMIN, CSRF token valid
    F->>C: forward
    C->>C: synchronized on the session mutex
    C->>S: add(session, 42)
    S-->>C: message such as Added Milk 1L, or a rule error
    C->>T: render pos/fragments :: cartInner
    T-->>B: HTML fragment + HX-Trigger toast header
    B->>B: show the new parts of the cart panel and the toast
```

- **Queue:** `pos.js` sends everything that changes the cart one request at a time, in the order the cashier did it.
  Plus and minus send "one more" or "one less", never a fixed quantity. A request without an answer for 15 seconds
  is given up with an error toast.
- **Parts:** the answer is always the whole cart panel, but `pos.js` replaces only its `data-cart-part` pieces, and
  never the one with a field that is in use. Text outside such a piece is not updated, so new content belongs inside one.

- The session mutex (`HttpSessionMutexListener` + `PosController.withCartLock`) serialises requests from
  one browser session, so two fast clicks cannot corrupt the cart. Stock safety between different tills is
  handled separately, in the database (see the checkout flow in [flows.md](flows.md)).
- Register actions (scan, add, discount, tender, checkout) catch rule errors themselves and redraw the cart
  with an error toast. Any other rule error on an htmx request reaches `GlobalExceptionHandler`, which answers
  `200` with `HX-Reswap: none` and an error toast. A normal form post gets a redirect back with a flash message.

## What lives where

| State | Where | Survives a restart |
|---|---|---|
| Products, categories, sales, stock ledger, users, audit log, day closings | Database | Yes |
| Login and cart being built at a till | HTTP session (`posCart`) | Only with `SESSION_PERSISTENT=true` and a normal stop |
| Failed-login counters, locks and throttles | `LoginAttemptService` map, at most 10,000 usernames | No |
| Which sessions belong to which user | `SessionRegistryImpl` | No; `ActiveUserFilter` still checks restored sessions |
| Session cookie | Browser: `HttpOnly`, `Secure`, `SameSite=Lax` and a 30-minute idle timeout in prod | Works again only if its session was saved |
