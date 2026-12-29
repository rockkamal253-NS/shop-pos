# Plan: several branches

**Status: a plan. Nothing here is built yet.** It describes how ShopPOS can grow from one shop to several
branches, in steps that each keep the app working. When a step is built, its facts move to the other
documents and the step is marked done here.

## What assumes one shop today

| Place | Today | Why it is a problem |
|---|---|---|
| `products.stock_quantity` | One number per product | Two branches would sell from the same stock |
| `sales`, `stock_movements` | No branch | Nobody could tell where something was sold or received |
| `day_closings` | One closing per date (`uq_day_closing_date`) | Each branch has its own cash drawer |
| `users` | No branch | The app cannot know where a cashier works |
| Dashboard, sales list, profit report, day closing | 16 queries add up the whole shop | Figures of the branches would be mixed |
| Receipt | Shop name only | The customer cannot see which branch sold the item |

## Decisions

These are sensible defaults, chosen because there is no real shop to ask. Changing one is cheap now and
expensive after step 2.

| # | Question | Decision | Reason |
|---|---|---|---|
| 1 | One database per branch, or one for all? | **One app and one database**, with a `branches` table | Reports over all branches stay simple, and there is one place to update and back up |
| 2 | What do branches share? | Products, categories, prices and the low-stock limit | One product list to maintain. Own prices per branch can be added later |
| 3 | What is separate? | Stock, sales, stock movements, day closings | These happen at a place |
| 4 | Where does a cashier work? | In exactly **one** branch, set by an admin | The app takes the branch from the login, never from the page, so it cannot be faked |
| 5 | And an admin? | All branches; picks the current one at the top of the page | Reports also get an "All branches" choice |
| 6 | A manager for one branch only? | Not now | A third role touches every permission. Add it when it is needed |
| 7 | Return or void a sale from another branch? | Always counted in the branch that **sold** it: its stock and its cash | The closing of each drawer stays correct |
| 8 | Close a branch for good? | Deactivate, never delete | Old sales and closings must keep their branch |
| 9 | Move goods between branches? | One action that takes from one and adds to the other | "Sent, on the way, received" can come later |

**One limit to know:** all branches use one server over the internet. A branch without internet cannot sell.
Selling offline is a separate, much larger project.

## The new data model

```mermaid
erDiagram
    branches ||--o{ product_stock : "holds"
    products ||--o{ product_stock : "is stocked as"
    branches |o--o{ users : "employs (cashiers)"
    branches ||--o{ sales : "sells"
    branches ||--o{ stock_movements : "records"
    branches ||--o{ day_closings : "closes each day"

    branches {
        bigint id PK
        varchar name UK
        boolean active
        timestamp created_at
    }
    product_stock {
        bigint id PK
        bigint product_id FK "unique together with branch_id"
        bigint branch_id FK
        int quantity ">= 0"
        bigint version "optimistic lock"
    }
    users {
        bigint branch_id FK "NULL for admins"
    }
    sales {
        bigint branch_id FK
    }
    stock_movements {
        bigint branch_id FK
    }
    day_closings {
        bigint branch_id FK "unique together with business_date"
    }
```

- **No row in `product_stock` means 0.** The row is created the first time a branch receives the product.
  A new branch therefore starts empty and needs no preparation.
- **The low-stock list shows only products that have a row in that branch.** Otherwise a new branch would list
  every product of the shop.
- `sale_returns` needs no branch of its own: it belongs to a sale, and the sale has one (decision 7).

## The steps

Each step is one pull request. **The order matters:** a second branch can only be created in step 4, after stock
and reports are ready for it. Until then everything belongs to one branch called "Main", and users see no change.

```mermaid
flowchart LR
    S1["1. Branch on every record"] --> S2["2. Stock per branch"]
    S2 --> S3["3. Reports and closing per branch"]
    S3 --> S4["4. Open a second branch"]
    S4 --> S5["5. Move stock between branches"]
    S4 --> S6["6. Remove the old stock column"]
```

### Step 1: a branch on every record
- New table `branches` with one row, "Main". All existing sales, movements and cashiers get it.
- New sales and movements store the branch. A cashier must have one, an admin has none.
- `ActiveUserFilter` also compares the branch, so a cashier who is moved must sign in again.
- **Done when:** old data is complete, all pages look the same.

### Step 2: stock per branch
The largest and riskiest step. 32 test files use the stock number.
- New table `product_stock`, filled from `products.stock_quantity`.
- Checkout, void, return, manual adjustment, product creation and the cart read and write `product_stock`.
- Pages get the product together with its quantity in the current branch. The lists load all quantities with one
  extra query, not one per product.
- The old column stays but is no longer used (`DB-RULES.md`: stop using first, remove later).
- **Done when:** the stock of every product equals the sum of its movements before and after the change, and
  the tests under "Risks" pass on PostgreSQL.

### Step 3: reports and closing per branch
- 16 queries get a branch filter: 9 in `SaleRepository`, 3 in `SaleItemRepository`, 4 in `SaleReturnRepository`.
- `SaleReturnRepository.summarizeTotalsBetween` has a second query inside it, which needs the filter too.
- Day closing: one per branch and date. "All branches" can be viewed but not closed.
- **Done when:** a test with sales in two branches shows that no figure of one appears in the other, and that the
  branches add up to "All branches".

### Step 4: open a second branch
- Admin page to create, rename and deactivate branches; the branch of a cashier on the Users page.
- Branch picker for admins; the branch name in the header and on the receipt.
- The cart belongs to one branch. Changing the branch is refused while the cart has items.
- A branch with stock, or with enabled cashiers, cannot be deactivated. The last active branch never can.
- New audit events for creating, renaming and deactivating a branch and for moving a cashier.
- **Attack tests needed:** a cashier must not reach another branch by changing an address, a form or a header.

### Step 5: move stock between branches
- Two movements, `TRANSFER_OUT` and `TRANSFER_IN`, saved together or not at all.

### Step 6: remove the old stock column
- Drop `products.stock_quantity`, some time after step 2 has run without problems.

## Risks, and the test for each

| Risk | What to do | Test |
|---|---|---|
| **Price protection gets lost.** Today a sale also saves the product, so a price change, or a product switched off, at the same moment makes the sale fail (`products.version`). After step 2 a sale saves only `product_stock` | Lock the product rows for reading during checkout (`PESSIMISTIC_READ`, in PostgreSQL `FOR SHARE`): a price change waits, other sales do not. H2 has no `FOR SHARE`, so this needs a PostgreSQL test | Change the price between reading and saving; the sale must be refused. `PriceChangeTest` has the current cases |
| Two tills sell the last item | `product_stock` has its own `version` and `CHECK (quantity >= 0)` | Two sales at once in one branch: one wins. In two branches: both win |
| Two people receive a new product at the same moment, and both create the first row | The unique rule refuses the second; answer "try again", not "duplicate" | Two first receipts at once |
| Two transfers in opposite directions block each other | Always lock in the same order: product, then branch | A to B and B to A at once |
| A report forgets the filter | The branch is a required argument of every report method | The two-branch test of step 3 |
| Saved logins do not fit the new code | `Cart` and `UserPrincipal` are stored with the session, and both change | After the update people may have to sign in once more; the app must start normally |
| Going back to the old version after step 2 | The old column is out of date by then | Make a backup right before the update; see [backup.md](backup.md) |

## Draft of the database changes

A draft, to show that old data fits. It ran on top of `V1` to `V8` with sample rows, on H2 and on PostgreSQL 16. Each part becomes its own migration, starting with the next free number.

```sql
-- Step 1
CREATE TABLE branches (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    name       VARCHAR(100) NOT NULL UNIQUE,
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO branches (name) VALUES ('Main');

ALTER TABLE users ADD COLUMN branch_id BIGINT;
UPDATE users SET branch_id = (SELECT MIN(id) FROM branches) WHERE role = 'CASHIER';
ALTER TABLE users ADD CONSTRAINT fk_user_branch FOREIGN KEY (branch_id) REFERENCES branches (id);
ALTER TABLE users ADD CONSTRAINT chk_user_branch CHECK (role = 'ADMIN' OR branch_id IS NOT NULL);

ALTER TABLE sales ADD COLUMN branch_id BIGINT;
UPDATE sales SET branch_id = (SELECT MIN(id) FROM branches);
ALTER TABLE sales ALTER COLUMN branch_id SET NOT NULL;
ALTER TABLE sales ADD CONSTRAINT fk_sale_branch FOREIGN KEY (branch_id) REFERENCES branches (id);
CREATE INDEX idx_sales_branch ON sales (branch_id, created_at);

ALTER TABLE stock_movements ADD COLUMN branch_id BIGINT;
UPDATE stock_movements SET branch_id = (SELECT MIN(id) FROM branches);
ALTER TABLE stock_movements ALTER COLUMN branch_id SET NOT NULL;
ALTER TABLE stock_movements ADD CONSTRAINT fk_movement_branch FOREIGN KEY (branch_id) REFERENCES branches (id);

-- Step 2
CREATE TABLE product_stock (
    id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    product_id BIGINT NOT NULL,
    branch_id  BIGINT NOT NULL,
    quantity   INT    NOT NULL DEFAULT 0,
    version    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_stock_product_branch UNIQUE (product_id, branch_id),
    CONSTRAINT fk_stock_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_stock_branch FOREIGN KEY (branch_id) REFERENCES branches (id),
    CONSTRAINT chk_stock_quantity CHECK (quantity >= 0)
);
INSERT INTO product_stock (product_id, branch_id, quantity)
SELECT p.id, (SELECT MIN(id) FROM branches), p.stock_quantity FROM products p;

-- Step 3
ALTER TABLE day_closings ADD COLUMN branch_id BIGINT;
UPDATE day_closings SET branch_id = (SELECT MIN(id) FROM branches);
ALTER TABLE day_closings ALTER COLUMN branch_id SET NOT NULL;
ALTER TABLE day_closings ADD CONSTRAINT fk_day_closing_branch FOREIGN KEY (branch_id) REFERENCES branches (id);
ALTER TABLE day_closings DROP CONSTRAINT uq_day_closing_date;
ALTER TABLE day_closings ADD CONSTRAINT uq_day_closing_branch_date UNIQUE (branch_id, business_date);
```
