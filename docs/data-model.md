# Data model

Thirteen tables, created by Flyway: `V1__init.sql` (schema), `V2__sale_version.sql` (`sales.version`),
`V3__sale_item_unit_cost.sql` (`sale_items.unit_cost`), `V4__audit_log.sql` (`audit_log`), `V5__sale_void_reason.sql` (`sales.void_reason`), `V6__day_closings.sql` (`day_closings`), `V7__sale_returns.sql` (`sale_returns`, `sale_return_items`, `RETURN_RESTORE` movement type), `V8__sale_checkout_key.sql` (`sales.checkout_key`), `V9__lock_history.sql` (PostgreSQL only: triggers that refuse changes to `audit_log` and `stock_movements`, in `db/postgresql`; the H2 file does nothing), `V10__day_lock.sql` (`day_lock`), `V11__sale_rules.sql` (rules against impossible sales), `V12__lock_sales.sql` (PostgreSQL only, like V9: locks sales, returns and closings, and makes SKU, barcode and category name unique in any letters), `V13__login_codes.sql` (`login_codes`, `login_backup_codes`). Hibernate only validates the schema
(`ddl-auto: validate`); it never changes it. All SQL is portable between H2 and PostgreSQL.

## Tables and relationships

```mermaid
erDiagram
    users ||--o{ sales : "rings up (cashier_id)"
    users |o--o{ sales : "voids (voided_by_id)"
    users ||--o{ stock_movements : "performs (user_id)"
    users ||--o{ day_closings : "closes (closed_by_id)"
    users ||--o{ sale_returns : "processes (returned_by_id)"
    categories ||--o{ products : "groups"
    products ||--o{ sale_items : "sold as"
    products ||--o{ stock_movements : "changes stock of"
    users ||--o| login_codes : "signs in with (user_id)"
    users ||--o{ login_backup_codes : "has"
    sales ||--|{ sale_items : "contains"
    sales ||--o{ sale_returns : "has returns"
    sale_returns ||--|{ sale_return_items : "contains"
    sale_items ||--o{ sale_return_items : "returned as"

    users {
        bigint id PK
        varchar username UK "max 50, format checked by the app"
        varchar password_hash "BCrypt"
        varchar display_name
        varchar role "ADMIN or CASHIER"
        boolean enabled
        timestamp created_at
    }
    login_codes {
        bigint user_id PK
        varchar secret "encrypted"
        bigint last_step "each code works once"
        timestamp created_at
    }
    login_backup_codes {
        bigint id PK
        bigint user_id FK
        varchar code_hash "deleted when used"
    }
    categories {
        bigint id PK
        varchar name UK
        timestamp created_at
    }
    products {
        bigint id PK
        varchar name
        varchar sku UK
        varchar barcode UK
        bigint category_id FK
        numeric cost_price "12,2 and >= 0"
        numeric sell_price "12,2 and >= 0"
        int stock_quantity ">= 0"
        int low_stock_threshold
        boolean active
        bigint version "optimistic lock"
        timestamp created_at
        timestamp updated_at
    }
    sales {
        bigint id PK
        bigint cashier_id FK
        numeric subtotal
        varchar discount_type "NONE, AMOUNT or PERCENT"
        numeric discount_value
        numeric discount_amount
        numeric total
        varchar payment_method "CASH or CARD"
        numeric cash_tendered "cash only"
        numeric change_due "cash only"
        varchar status "COMPLETED or VOIDED"
        timestamp voided_at
        bigint voided_by_id FK
        varchar void_reason "V5, NULL before V5"
        bigint version "optimistic lock, V2"
        uuid checkout_key UK "V8, NULL before V8"
        timestamp created_at
    }
    sale_items {
        bigint id PK
        bigint sale_id FK
        bigint product_id FK
        varchar product_name "snapshot"
        varchar product_sku "snapshot"
        numeric unit_price "snapshot"
        numeric unit_cost "snapshot, V3, NULL before V3"
        int quantity "> 0"
        numeric line_total
    }
    stock_movements {
        bigint id PK
        bigint product_id FK
        varchar movement_type "RECEIVE CORRECTION DAMAGE SALE VOID_RESTORE RETURN_RESTORE"
        int quantity_delta "+ or -"
        int stock_after
        varchar reference "SALE #id, VOID #id, RETURN #id, MANUAL, INITIAL"
        bigint user_id FK
        varchar note
        timestamp created_at
    }
    audit_log {
        bigint id PK
        timestamp occurred_at
        varchar actor_username "or system"
        bigint actor_id "nullable, no FK"
        varchar action "event code"
        varchar target_type "nullable"
        bigint target_id "nullable"
        varchar target_label "nullable"
        varchar details "nullable"
    }
    day_closings {
        bigint id PK
        date business_date UK
        bigint sale_count
        bigint void_count
        numeric cash_sales
        numeric cash_refunds
        numeric card_sales
        numeric card_refunds
        numeric opening_float
        numeric expected_cash
        numeric counted_cash
        numeric cash_difference
        bigint closed_by_id FK
        timestamp closed_at
    }
    sale_returns {
        bigint id PK
        bigint sale_id FK
        timestamp created_at
        bigint returned_by_id FK
        varchar reason "max 255"
        numeric gross_amount "12,2"
        numeric refund_amount "12,2, 0 <= refund <= gross"
    }
    sale_return_items {
        bigint id PK
        bigint return_id FK
        bigint sale_item_id FK
        int quantity "> 0"
        boolean restocked
        numeric line_total "12,2"
    }
```

## Design decisions

- **Snapshots on sale lines.** A sale line copies the product's name, SKU, price and (since V3) cost at the
  moment of sale. Renaming, repricing or re-costing a product later never changes an old receipt or report.
  Lines written before V3 have `unit_cost = NULL`, meaning *unknown*, not zero; profit reports must skip or
  flag them.
- **Money** is `NUMERIC(12,2)` in the database and `BigDecimal` at scale 2 with `HALF_UP` rounding in Java.
  One sale (subtotal and total) is capped at `9,999,999.99` (`CartService.MAX_AMOUNT`).
- **Optimistic locking.** `products.version` and `sales.version` increase on every update. Two transactions
  that read the same version cannot both write: the second gets `OptimisticLockingFailureException`.
  This is what stops two tills overselling the last unit and two admins voiding the same sale.
- **Nothing is hard-deleted once it has history.** A product with sales or stock movements cannot be
  deleted (deactivate it instead); a category with products cannot be deleted; sales are voided, not removed.
- **Database checks back up the code:** non-negative prices and stock, `quantity > 0`, `unit_cost >= 0`,
  and fixed value lists for role, discount type, payment method, sale status and movement type.
- **Day closings are saved snapshots.** One closing per calendar day (`business_date`), never edited or deleted once saved; nothing can be sold, voided or returned on a closed day (`day_lock` is the one-row table that makes closing and changes wait for each other); cash and card refunds count on the day of the void or return.
- **Returns.** A return counts on its own day (not the sale's day), refunds never add up to more than the sale total (cumulative rounding formula), and returns are never edited or deleted.

## Indexes

| Index | Serves |
|---|---|
| `idx_products_name (name)` | Product list sorted by name |
| `idx_sales_created (created_at)` | Sales history date filter, dashboard "today" |
| `idx_sales_cashier (cashier_id, created_at)` | Sales history filtered by cashier |
| `idx_items_sale (sale_id)` | Loading a sale's lines |
| `idx_items_product (product_id, sale_id)` | "Has this product been sold?" before delete, top products |
| `idx_movements_product (product_id, created_at)` | Stock history of one product |
| `idx_returns_sale (sale_id)` | Loading returns for a sale |
| `idx_returns_created (created_at)` | Returns date filter for reports and day closing |
| `idx_return_items_sale_item (sale_item_id)` | Returned quantities per sale line |
| `idx_audit_occurred (occurred_at)` | Audit log by time, nightly purge of login and cart rows |
| `idx_audit_actor (actor_username, occurred_at)` | Audit log filtered by actor |
| `idx_audit_action (action, occurred_at)` | Audit log filtered by action |
| Unique: `users.username`, `categories.name`, `products.sku`, `products.barcode`, `day_closings.business_date` | Exact barcode scan, login, and one closing per calendar day. SKU lookups and duplicate checks ignore case, so they do not use these indexes |
| Unique on `upper(...)`, PostgreSQL only (V12): `products.sku`, `products.barcode`, `categories.name` | Two people cannot save the same code or name in other letters at the same moment. If such values already exist, V12 stops and names them: change one of each, then start the app again |

## The stock ledger

`products.stock_quantity` is the current number; `stock_movements` is the history that explains it. Every
change writes one movement in the same transaction, with the signed change and the stock right after it.

```mermaid
flowchart LR
    stock(("products.<br/>stock_quantity"))

    receive["RECEIVE<br/>goods arrived<br/>+qty, admin"]
    initial["RECEIVE / INITIAL<br/>new product with stock<br/>+qty, admin"]
    corrUp["CORRECTION up<br/>count was higher<br/>+qty, admin"]
    corrDown["CORRECTION down<br/>count was lower<br/>-qty, admin"]
    damage["DAMAGE<br/>broken or expired<br/>-qty, admin"]
    sale["SALE<br/>checkout<br/>-qty, cashier or admin"]
    voidr["VOID_RESTORE<br/>sale voided<br/>+qty, admin"]
    retr["RETURN_RESTORE<br/>item returned to stock<br/>+qty, admin"]

    receive --> stock
    initial --> stock
    corrUp --> stock
    voidr --> stock
    retr --> stock
    stock --> corrDown
    stock --> damage
    stock --> sale
```

- Manual adjustments (`InventoryService.adjust`) need a quantity of 1 to 999,999 and a reason (up to 255
  characters), and are refused if they would make stock negative. `SALE`, `VOID_RESTORE` and `RETURN_RESTORE` cannot be
  entered by hand.
- Editing a product never changes its stock; the edit form only displays it. Stock changes go through the
  Stock page so the ledger stays complete.
- For any product, the sum of `quantity_delta` over its movements equals its current stock, and each row's
  `stock_after` shows the running total.
