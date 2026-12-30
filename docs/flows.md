# Flows

Step-by-step behaviour of the important operations, as implemented. Class and method names are given so
each step can be found in the code.

## Checkout (UC6)

`PosController.checkout` → `SaleService.completeSale`. Everything from loading products to writing
movements is one database transaction: either the whole sale is saved or nothing is.

```mermaid
sequenceDiagram
    autonumber
    actor Cashier
    participant Pos as PosController
    participant Sales as SaleService
    participant DB as Database
    participant Cart as Session cart

    Cashier->>Pos: POST /pos/checkout with checkoutKey (htmx)
    Pos->>Pos: lock the session mutex
    Pos->>Sales: findCompleted(key, cashier)
    alt already saved
        Sales-->>Pos: existing sale
        Pos->>Cart: clear only if key matches current cart
        Pos-->>Cashier: HX-Redirect to /sales/id/receipt?print=1
    else not yet saved
        Pos->>Cart: getCart - refuse if empty or key does not match cart
        Pos->>Sales: completeSale(cart, cashier)

    rect rgba(120, 120, 120, 0.08)
    note over Sales,DB: one transaction
    Sales->>DB: share the day lock, refuse if today is closed
    Sales->>DB: load cart products in sorted id order
    Sales->>Sales: every product exists and is active
    Sales->>Sales: stock covers every quantity, else list all shortages
    Sales->>Sales: totals via SalePricing, at most 9,999,999.99
    Sales->>Sales: CASH only - amount tendered entered and at least the total, CARD skips this
    Sales->>Sales: cashier discount at most 20 percent, admins exempt
    Sales->>DB: insert sale (with checkout_key) + items with name, SKU, price and cost snapshots
    loop each product, sorted by id
        Sales->>DB: stock minus qty, version plus 1 (saveAndFlush)
        Sales->>DB: insert SALE movement, reference SALE #id
    end
    end

    alt committed
        DB-->>Sales: ok
        Sales-->>Pos: sale
        Pos->>Cart: clear only if key matches current cart
        Pos-->>Cashier: HX-Redirect to /sales/id/receipt?print=1
    else another till changed one of these products first
        DB-->>Sales: version conflict, whole transaction rolled back
        Sales-->>Pos: OptimisticLockingFailureException
        Pos->>Sales: completeSale again, once, in a new transaction
        note over Pos,Sales: success - same as committed. Second conflict - "Stock just changed. Please review the cart and try again."
    else failure after another request or lost commit answer already saved the key
        Sales-->>Pos: RuntimeException
        Pos->>Sales: findCompleted(cart.checkoutKey, cashier)
        note over Pos,Sales: if found, return that sale and clear the cart, otherwise rethrow
    else a rule fails
        Sales-->>Pos: InsufficientStockException or BusinessRuleException
        Pos-->>Cashier: cart redrawn with the error, cart kept, no retry
    end
    end
```

Why it is safe:

- **No overselling between tills.** Each product row carries a `version`. If two tills sell the last unit at
  the same moment, the second update finds the version changed, its transaction rolls back, and the
  automatic retry re-reads stock and then either succeeds or reports the shortage.
- **No deadlocks.** Products are always updated in ascending id order, so two transactions never wait on
  each other in a circle.
- **No double sale.** The session lock handles the double click, and the UNIQUE `checkout_key` in the database handles everything else: lost answers from the database, lost answers in the browser, stale tabs, and concurrent requests sharing the same cart (`PosCheckoutConcurrencyTest`, `OneSalePerCheckoutTest`).
- **Known limit.** If the answer was lost and the cashier then changes the cart before clicking again, the receipt shows the sale as it was saved, without the later change. The receipt is always the truth.
- **The customer pays what the screen shows.** The page sends the total it showed (`expectedTotal`). If a price
  changed in between, nothing is saved: the cart is redrawn with the new total and the cashier confirms again
  (`PriceChangeTest`).
- **Prices come from the database at checkout**, not from the page, and the discount cap is checked again
  here even though the discount form already checked it.

## Scan a barcode (UC2)

```mermaid
sequenceDiagram
    autonumber
    actor Cashier
    participant Pos as PosController
    participant Carts as CartService
    participant DB as Database

    Cashier->>Pos: Enter in the scan box - POST /pos/scan q=6221234567890
    Pos->>Carts: findByBarcodeOrSku(q)
    Carts->>DB: exact barcode match
    alt no barcode match
        Carts->>DB: SKU match, case ignored
    end
    alt found, active and in stock
        Pos->>Carts: add(session, productId)
        Carts-->>Pos: "Added name"
    else found, but inactive, out of stock or all units already in the cart
        Carts-->>Pos: BusinessRuleException - is inactive / is out of stock / Only N in stock
        Pos-->>Cashier: error toast
    else not found
        Pos-->>Cashier: error toast - No exact match for "term", and the search results for it
    end
    Pos-->>Cashier: refreshed cart and product grid
```

The scan box is emptied at the moment of Enter, and scans wait in a queue in the browser, so scanning faster than the
server answers loses nothing (see [architecture.md](architecture.md#how-an-htmx-request-works)).

## Void a sale (UC16)

`SaleController.voidSale` → `SaleService.voidSale`, admin only, one transaction.

```mermaid
sequenceDiagram
    autonumber
    actor Admin
    participant Ctl as SaleController
    participant Sales as SaleService
    participant DB as Database

    Admin->>Ctl: confirm dialog, POST /sales/id/void with reason
    Ctl->>Sales: voidSale(id, admin, reason) - @PreAuthorize ADMIN
    Sales->>Sales: reason given, at most 255 chars, else refuse
    Sales->>DB: share the day lock, refuse if today is closed
    Sales->>DB: load sale with items
    Sales->>Sales: refuse if already VOIDED or has returns
    Sales->>DB: is the day of the sale closed? then refuse
    loop each item, sorted by product id
        Sales->>DB: product stock plus qty, version plus 1
        Sales->>DB: insert VOID_RESTORE movement, reference VOID #id, note = reason
    end
    Sales->>DB: status VOIDED, voided_at, voided_by, void_reason, sale version plus 1
    Sales-->>Ctl: done
    Ctl-->>Admin: redirect to the sale - "Sale #id voided. Stock has been restored."
```

The code also refuses a void if a product on the sale no longer exists, but this is only a defensive check:
`sale_items.product_id` is a foreign key and products with sales cannot be deleted. Two admins voiding
the same sale at once: the sale's `version` lets only one succeed.

A sale from a day that is already closed cannot be voided, because a void takes the sale out of the profit report of
its own day. The admin uses *Return items*, which counts on the day of the return. Returns have a time limit
(`app.return-window-days`, default 14); after it, such a sale can be neither voided nor returned.

## Return items (UC20)

`SaleReturnController.submit` → `SaleReturnService.returnItems`, admin only, one transaction.

```mermaid
sequenceDiagram
    autonumber
    actor Admin
    participant Ctl as SaleReturnController
    participant Ret as SaleReturnService
    participant DB as Database

    Admin->>Ctl: confirm dialog, POST /sales/id/return with version, reason, lines
    Ctl->>Ret: returnItems(id, form, admin) - @PreAuthorize ADMIN
    Ret->>DB: share the day lock, refuse if today is closed
    Ret->>DB: load sale with OPTIMISTIC_FORCE_INCREMENT lock
    Ret->>Ret: check version, not voided, within return window, reason, quantities and no duplicate lines
    Ret->>Ret: compute cumulative refund so total never exceeds sale.total
    Ret->>DB: saveAndFlush sale_return + sale_return_items
    loop each restocked item, sorted by product id
        Ret->>DB: product stock plus qty, version plus 1
        Ret->>DB: insert RETURN_RESTORE movement, reference RETURN #id, note = reason
    end
    Ret->>DB: insert SALE_RETURNED audit row, sale version plus 1
    Ret-->>Ctl: saved return
    Ctl-->>Admin: redirect to the sale with cash or card refund message
```

A return counts on the day of the return, not the sale. Damaged items are refunded without restoring stock
or writing a movement. Two concurrent returns, or a return and a void, cannot both succeed because of
`sales.version`.

## Closed days: nothing changes

A closing is a saved report, so nothing may change its day afterwards. `BusinessDays` holds the rule, and sales, voids,
returns and closing all use it.

- A sale, a void and a return count on the day they are made. When **today** is closed, all three are refused until
  midnight; the cart is kept. The closing page warns about this before today is closed.
- When only the **day of the sale** is closed, a void is refused and *Return items* is used instead.
- **At the same moment:** each change shares one row (`day_lock`) and a closing takes it alone. The closing waits for
  changes that are being saved and then counts them. A change that comes later waits, sees the closing and is refused.
  Registers do not wait for each other (on H2 they do, because it has no shared row lock).
- The lock is taken before any other lock, so there is no circle of waiting.
- `ClosedDayTest` tests all of this on H2 and on PostgreSQL.

## Self-check: do the numbers add up?

`SelfCheckJob.run`, every night at 03:15 (shop time zone) and each time the app starts.

```mermaid
flowchart TD
    start["03:15, or the app starts"] --> stock["Stock of each product =<br/>sum of its movements?"]
    stock --> total["Total of each sale =<br/>its lines minus the discount?"]
    total --> history["Items in each sale, void and return =<br/>its movements?"]
    history --> days["Each closed day =<br/>its saved closing?"]
    days --> equal{"All equal?"}
    equal -- yes --> quiet["No message"]
    equal -- no --> warn["Red message on the dashboard,<br/>SELF_CHECK_FAILED row in the audit log"]
    stock -. database error .-> broken["Dashboard: the self-check<br/>could not be finished"]
```

The app always changes both sides in one transaction. So a difference means a bug, or that somebody changed the
database by hand. The check only reports and never changes a number, because it cannot know which side is right. The
dashboard shows the last result until the next run.

What it cannot see: a changed price on a day that is not closed yet, or a change made on both sides. So close every
day. A day that was closed before version V10 and got more sales afterwards is also reported.

**What to do with a difference:**

1. Do not adjust the stock yet. An adjustment changes the stock **and** adds a movement, so the difference stays.
2. Open the product or the sale from the message, and look at the audit log for the time around the first
   `SELF_CHECK_FAILED` row. The difference started after the last run without such a row.
3. For a product, count the real items. For a sale, compare it with the paper receipt. For a closed day, compare the
   closing page with an older backup.
4. Keep a fresh backup, then let somebody who knows the database correct the wrong side by hand (the locks of V9
   and V12 must be switched off for that and on again after it), and restart the app to run the check again.

## Adjust stock (UC13)

```mermaid
flowchart TD
    find["Admin scans or searches the product<br/>and chooses it"] --> start["Admin submits the Stock form:<br/>type, quantity, reason"] --> valid{"Quantity 1-999,999<br/>and reason given?"}
    valid -- no --> err1["Form shows the field error"]
    valid -- yes --> again{"Same form<br/>already saved?"}
    again -- yes --> once["Nothing is saved, message:<br/>already saved"]
    again -- no --> type{"Type"}
    type -- RECEIVE --> plus["delta = +quantity"]
    type -- "CORRECTION, increase" --> plus
    type -- "CORRECTION, decrease" --> minus["delta = -quantity"]
    type -- DAMAGE --> minus
    plus --> check{"stock + delta >= 0?"}
    minus --> check
    check -- no --> err2["Refused: would leave negative stock"]
    check -- yes --> save["Save new stock (version + 1)<br/>insert movement: reference MANUAL, note = reason"]
    save --> done["Toast + movement visible in stock history"]
```

Each opened form has its own random key. The session remembers the keys of the last 50 saved forms, and the
session mutex lets the second request of a double click wait for the first.

## Sign in (UC1)

Spring Security's `DaoAuthenticationProvider` with `AppUserDetailsService` and `LoginAttemptService`.

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant Sec as Spring Security
    participant UDS as AppUserDetailsService
    participant LAS as LoginAttemptService

    User->>Sec: POST /login username + password
    Sec->>UDS: loadUserByUsername
    alt unknown username
        UDS-->>Sec: not found - reported as bad credentials
        Sec->>LAS: loginFailed(username)
    else known user
        UDS->>LAS: isLocked(username, role, known browser?)
        UDS-->>Sec: user, marked locked if LAS says so
        alt locked or disabled
            Sec-->>User: /login?error - password NOT checked, attempt NOT counted
        else password wrong
            Sec->>LAS: loginFailed(username)
            Sec-->>User: /login?error
        else password right
            Sec->>LAS: loginSucceeded - counter cleared
            Sec-->>User: redirect to the page first asked for, else / then /admin/dashboard or /pos
        end
    end
```

Every failure shows the same message ("Invalid username or password, or too many attempts. Try again later."),
so the page never reveals whether a username exists, is locked or is disabled. Known browsers (carrying a valid
`SHOPPOS_DEVICE_<userId>` cookie) and all other browsers use separate counters, so a stranger cannot block a
known browser.

## Change own password (UC8)

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant Ctl as AccountController
    participant Acc as AccountService
    participant LAS as LoginAttemptService
    participant Sess as UserSessionService

    User->>Ctl: POST /account/password current, new, confirm
    Ctl->>Acc: changePassword
    Acc->>LAS: locked? then refuse
    Acc->>Acc: current password matches?
    alt wrong current password
        Acc->>LAS: loginFailed - counts toward the lockout, and records LOGIN_FAILED / LOGIN_LIMIT_REACHED
    end
    Acc->>Acc: PasswordPolicy, differs from current, confirm matches
    alt any error
        Acc-->>User: form with field errors
    else ok
        Acc->>Acc: lock the user row, read it again
        opt disabled or password changed in the meantime
            Acc-->>User: refused, sign in again
        end
        Acc->>Acc: save new BCrypt hash, clear failed-login counter
        Ctl->>Sess: expireOtherSessions - keep this one
        Ctl->>Ctl: new device cookie for this browser
        Ctl-->>User: success, other devices are signed out
    end
```

An admin resetting someone else's password (UC17) is simpler: no current password is asked for, only
`PasswordPolicy` and a matching confirmation are checked (a mismatch shows as an error toast), the user's
failed-login counter is cleared, and **all** of that user's sessions are signed out after the database commit.

## State machines

### Cart (per browser session)

```mermaid
stateDiagram-v2
    [*] --> Empty: first visit to /pos
    Empty --> Open: add or scan a product
    Open --> Open: change qty, discount, payment, tender
    Open --> Empty: remove last line or clear cart
    Open --> Open: checkout refused - rule error, cart kept
    Open --> Empty: checkout succeeded - cart cleared
    Open --> [*]: sign out, 30 min idle, or app restart without saved sessions - cart lost
    Empty --> [*]: session ends
```

### Sale

```mermaid
stateDiagram-v2
    [*] --> COMPLETED: checkout commits
    COMPLETED --> VOIDED: admin voids, day not closed - stock restored
    VOIDED --> [*]
    note right of COMPLETED
        Partial or full returns do not
        change the status; they are shown
        as a separate badge.
    end note
    note right of VOIDED
        Kept for history, excluded from
        dashboard revenue and counts.
        Cannot be voided twice or un-voided.
    end note
```

### Failed logins for one username

```mermaid
stateDiagram-v2
    [*] --> Counting: wrong password or unknown name
    Counting --> Counting: more failures, fewer than 5
    Counting --> [*]: successful login, own password change, or admin password reset

    Counting --> CashierLocked: 5th failure, cashier
    CashierLocked --> [*]: 10 minutes after the 5th failure, or admin password reset

    Counting --> AdminThrottled: 5th failure, admin
    AdminThrottled --> AdminThrottled: each further failure doubles the wait - 5, 10, 20 s up to 300 s
    AdminThrottled --> [*]: successful login, or 10 minutes after the 5th failure
```

While an existing account is locked or throttled, its sign-in attempts are rejected without checking the
password and are not counted. This state machine exists twice per username: once for known browsers (carrying
a valid `SHOPPOS_DEVICE_<userId>` cookie) and once for all other browsers; a successful login clears only its
own counter, while an admin password reset or own password change clears both. Names are matched exactly but
counted in lowercase, so a wrong-case spelling ("Cashier1") is an unknown name: it is always counted, and it
adds to the real user's untrusted counter. A restart clears every counter.
