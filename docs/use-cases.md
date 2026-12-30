# Use cases

Two roles use ShopPOS. A **cashier** runs the register. An **admin** runs the shop: everything a cashier can
do, plus products, stock, sales history, voids and users. After signing in, `HomeController` sends an admin
to `/admin/dashboard` and a cashier to `/pos`.

## Overview

```mermaid
flowchart LR
    cashier(["Cashier"])
    admin(["Admin"])

    subgraph reg["Register - cashier and admin"]
        direction TB
        uc1(["UC1 Sign in and out"])
        uc2(["UC2 Find a product: scan or search"])
        uc3(["UC3 Build the cart"])
        uc4(["UC4 Apply a discount"])
        uc5(["UC5 Take payment: cash or card"])
        uc6(["UC6 Complete the sale"])
        uc7(["UC7 Print the receipt"])
        uc8(["UC8 Change own password"])
        uc9(["UC9 View the product list"])
        uc1 ~~~ uc2 ~~~ uc3 ~~~ uc4 ~~~ uc5 ~~~ uc6 ~~~ uc7 ~~~ uc8 ~~~ uc9
    end

    subgraph office["Back office - admin only"]
        direction TB
        uc10(["UC10 View the dashboard"])
        uc11(["UC11 Manage products"])
        uc12(["UC12 Manage categories"])
        uc13(["UC13 Adjust stock"])
        uc14(["UC14 View stock history"])
        uc15(["UC15 Browse sales"])
        uc16(["UC16 Void a sale"])
        uc17(["UC17 Manage users"])
        uc18(["UC18 Profit report"])
        uc19(["UC19 Close the day"])
        uc20(["UC20 Return items"])
        uc21(["UC21 Read the audit log"])
        uc22(["UC22 Login code"])
        uc10 ~~~ uc11 ~~~ uc12 ~~~ uc13 ~~~ uc14 ~~~ uc15 ~~~ uc16 ~~~ uc17 ~~~ uc18 ~~~ uc19 ~~~ uc20 ~~~ uc21 ~~~ uc22
    end

    cashier --- reg
    reg --- admin
    admin --- office
```

An admin can use every register use case; the only register differences are that admins may give any
discount (cashiers are capped at 20% by default; the dev profile raises the cap to 100%) and may print any receipt (cashiers only their own).

## Register use cases

| # | Use case | URL | What happens | Rules enforced |
|---|---|---|---|---|
| UC1 | Sign in and out | `GET/POST /login`, `POST /logout` | Username and password form; signed-in users go to their landing page | 5 failed attempts lock a cashier for 10 min; admins get a growing wait instead (see [security.md](security.md)); one generic error message for every failure |
| UC2 | Find a product | `POST /pos/scan`, `GET /pos/search?q=` | Enter in the scan box: an exact barcode, or SKU ignoring case, adds one unit at once. Typing searches name, SKU and barcode (up to 24 results, A-Z) | Query cut to 100 characters; no exact match shows a hint toast and the search results for the text |
| UC3 | Build the cart | `POST /pos/cart/add/{id}`, `/cart/increase/{id}`, `/cart/decrease/{id}`, `/cart/qty/{id}`, `/cart/remove/{id}`, `/cart/clear` | Add one unit, one more or one less, set a quantity (0 removes), remove a line, empty the cart | Inactive or out-of-stock products cannot be added; quantity is capped at current stock with a toast; every lowered or removed quantity and every emptied cart is recorded in the audit log |
| UC4 | Apply a discount | `POST /pos/cart/discount` | None, a fixed amount, or a percentage of the subtotal | No negatives; percent at most 100; amount at most 9,999,999.99; cashiers at most 20% of the subtotal (`app.max-cashier-discount-percent`, 100 in the dev profile), checked again at checkout; recorded in the audit log when the sale is finished |
| UC5 | Take payment | `POST /pos/cart/payment/{CASH or CARD}`, `/cart/tender` | Choose cash or card; for cash, enter the amount handed over and see the change | Tendered amount not negative and at most 9,999,999.99; switching to card clears it |
| UC6 | Complete the sale | `POST /pos/checkout` | One transaction writes the sale, decrements stock and records a movement per product; the browser jumps to the receipt | All checks in the checkout flow ([flows.md](flows.md)); refused when today is closed; one automatic retry if another till changed the same product at the same moment |
| UC7 | Print the receipt | `GET /sales/{id}/receipt?print=1` | 80 mm thermal-style receipt; prints automatically after checkout, or with the Print button | A cashier can open only their own sales' receipts; anyone else's answers 404 |
| UC8 | Change own password | `GET/POST /account/password` | Current password, new password twice | Wrong current password counts as a failed login; password policy applies; other sessions of the same user are signed out |
| UC9 | View the product list | `GET /products` | Paged list (20 per page) with stock and status | Read-only for cashiers, who also do not see cost prices; editing URLs are admin-only |

## Back-office use cases (admin)

| # | Use case | URL | What happens | Rules enforced |
|---|---|---|---|---|
| UC10 | View the dashboard | `GET /admin/dashboard` | Today's revenue and number of sales, top 5 products since Monday, the number of low-stock products with the 10 lowest, and a warning when there is no good backup from the last 26 hours, or when stock, sales or closed days do not add up ([flows.md](flows.md#self-check-do-the-numbers-add-up)) | Only `COMPLETED` sales count; "today" uses the shop time zone (`Africa/Cairo`); low stock = active and stock at or below its threshold |
| UC11 | Manage products | `/products/new`, `/products/{id}/edit`, `POST /products/{id}`, `/products/{id}/delete` | Create with initial stock, edit details, deactivate, delete | SKU and barcode unique (case ignored); prices up to 9,999,999,999.99; editing never changes stock; an edit from a stale page is refused ("Someone else updated this record just now. Please try again."); delete refused once a product has sales or stock history, so a product created with initial stock (which writes a RECEIVE `INITIAL` movement) can only be deactivated |
| UC12 | Manage categories | `/categories`, `/categories/new`, `/categories/{id}/edit`, `/categories/{id}/delete` | List with product counts, create, rename, delete | Names unique; a category that still has products cannot be deleted |
| UC13 | Adjust stock | `GET/POST /inventory/adjust` | Receive goods, correct a count up or down, or write off damage | Quantity 1-999,999; reason required; cannot go below zero; writes a RECEIVE, CORRECTION or DAMAGE movement with reference `MANUAL` and the reason as the note; the same form sent twice (double click) is saved once |
| UC14 | View stock history | `GET /inventory/movements?productId=` | Every movement for one product, newest first, 25 per page | Shows who, when, change, stock after, reference and note |
| UC15 | Browse sales | `GET /sales`, `GET /sales/{id}` | Filter by date range and by who made the sale, 20 per page, open a sale's details | Dates are whole days in the shop time zone; voided sales are shown and marked; the filter lists all users, because admins can sell too |
| UC16 | Void a sale | `POST /sales/{id}/void` | Admin types a reason and confirms; the sale is marked `VOIDED`, the reason is stored and every item's stock is restored | Admin only (URL rule and `@PreAuthorize`); a sale can be voided once; refused if the sale has returned items; reason required, at most 255 characters; refused once the day of the sale is closed (use UC20 instead) or today is closed, otherwise no time limit |
| UC17 | Manage users | `GET/POST /admin/users`, `POST /admin/users/{id}/password`, `/admin/users/{id}/enabled` | Create a cashier or admin, reset a password, enable or disable | Username 3-50 characters `a-z 0-9 . _ -`; password policy; an admin cannot reset or disable their own account here; at least one enabled admin must remain; resetting or disabling signs the user out everywhere; every action is written to the log as `Admin action: ...` and to the `audit_log` table |
| UC18 | Profit report | `GET /admin/reports/profit?from=&to=` | Sales count, revenue, refunds, discounts, cost of goods, gross profit, margin, and top 50 products by profit for a date range | Only `COMPLETED` sales count; returns in the period reduce revenue, discounts, restocked cost and product rows; margin is omitted when revenue is zero or negative; lines with `unit_cost = NULL` are excluded from cost and flagged with a warning; product rows are before sale-level discounts |
| UC19 | Close the day | `GET/POST /admin/reports/closing?date=` | Live cash/card sales and refunds for a day, per-cashier breakdown (before voids and returns), void list, return list, and a form to enter starting cash and counted cash to save a permanent closing | Admin only; one closing per calendar day (never edited or deleted); future dates refused; refunds count on the day of the void or return; closing today stops sales, voids and returns until midnight, and the page warns about it |
| UC20 | Return items | `GET/POST /sales/{id}/return` | Admin returns some or all units of a completed sale, choosing per line whether each returns to stock, with a required reason | Admin only (URL rule and `@PreAuthorize`); within `app.return-window-days` (default 14); cumulative refund formula shares discounts without cent drift; stale sale version refused; refused when today is closed; recorded in `audit_log` as `SALE_RETURNED` |
| UC21 | Read the audit log | `GET /admin/audit` | Read-only list of recorded audit events (50 per page, newest first), filtered by date range, exact username and action | Admin only; no edits or deletes; invalid filters or reversed dates show a plain message with no rows; sale targets link to `/sales/{id}` |
| UC22 | Protect the own account with a login code | `GET /account/code`, `POST /account/code/start`, `/on`, `/backup`, `/off`; at the sign-in `/login/code` | Turn the code on with a key typed into an authenticator app, get 10 backup codes, turn it off | Admin only; optional; another admin can turn it off (`POST /admin/users/{id}/code-off`); see [security.md](security.md#login-code-for-admins) |

## Password policy (UC8, UC17)

| Rule | Cashier | Admin |
|---|---|---|
| Length | 8-72 characters | 12-72 characters |
| Size limit | At most 72 bytes (BCrypt limit; non-ASCII characters take 2-4 bytes each, Arabic letters 2) | Same |
| Refused | Equal to or containing the username, a common password, one repeated character, a simple sequence such as `abcdefgh` | Same |

Existing passwords are not re-checked when the policy changes.

## Not supported yet

Tax/VAT, separate closings per cashier or shift,
offline selling when the server is unreachable, and more than one app instance.
