# Backups and restore checks

ShopPOS stores its data in PostgreSQL. Use `scripts/backup.sh` for nightly backups and `scripts/restore-check.sh` to prove a backup can be restored.

## 1. What is saved

- **Saved:** the whole PostgreSQL database (sales, returns, products, stock movements, users, audit log, day closings, Flyway history).
- **Not saved:** environment variables and passwords (`PROD_DB_URL`, `PROD_DB_USER`, `PROD_DB_PASSWORD`, `APP_ADMIN_PASSWORD`, and any others), and reverse-proxy settings (nginx, Caddy, TLS certificates). Keep those somewhere safe yourself.
- A backup contains all shop data and password hashes. Treat every backup file as secret.

## 2. Set up

- Make sure `pg_dump` is not older than the PostgreSQL server's major version.
- Create a database user that can only read. Run this once as the PostgreSQL administrator (`postgres`):

  ```sql
  CREATE ROLE shoppos_backup LOGIN PASSWORD 'your_password_here';
  GRANT pg_read_all_data TO shoppos_backup;
  ```

  Without the `GRANT`, every backup fails with "permission denied".

- Create a backup folder that only the backup user can open:

  ```bash
  mkdir -p /var/backups/shoppos
  chmod 700 /var/backups/shoppos
  ```

- Store the database password in `~/.pgpass` with permissions `600`, never in a command or in Git:

  ```text
  localhost:5432:shoppos:shoppos_backup:your_password_here
  ```

  ```bash
  chmod 600 ~/.pgpass
  ```

## 3. Every night

Schedule a cron job at **02:30** (the app cleans old login audit rows at 03:00):

```cron
30 2 * * * PGHOST=localhost PGUSER=shoppos_backup PGDATABASE=shoppos BACKUP_DIR=/var/backups/shoppos bash /opt/shop-pos/scripts/backup.sh >> /var/log/shoppos-backup.log 2>&1
```

Each good run writes `shoppos-YYYYMMDD-HHMMSS.dump` and `shoppos-YYYYMMDD-HHMMSS.dump.sha256` (both mode `600`), then removes only its own `shoppos-*` files older than `BACKUP_KEEP_DAYS` (default `14`).

**How to notice a failure:** the script exits with code `1` and writes `Backup FAILED: ...` to the log. Old backups are kept when a backup fails.

## 4. Copy both files to another machine

A backup on the same disk is lost together with the server. Copy **both** the `.dump` file and the `.dump.sha256` file to another machine or off-site storage. `scripts/backup.sh` does not copy files off the server.

## 5. Every month

Test a recent backup with `scripts/restore-check.sh`, best on another machine with a throwaway PostgreSQL rather than on the busy production server. The PostgreSQL user must be allowed to create databases:

```bash
PGHOST=localhost PGUSER=postgres bash /opt/shop-pos/scripts/restore-check.sh /path/to/shoppos-YYYYMMDD-HHMMSS.dump
```

The script verifies the checksum, loads the backup into a new temporary database, checks the schema version and that an enabled admin exists, prints the row counts and `Newest sale`, and always drops the temporary database. Compare the row counts and `Newest sale` with what you expect.

## 6. A real restore

1. Stop the app.
2. Run `scripts/restore-check.sh` on the backup file.
3. As the PostgreSQL administrator (`postgres`), create a **new** database owned by the app's user (the name in `PROD_DB_USER`, here `shoppos`):

   ```bash
   PGHOST=localhost PGUSER=postgres createdb --owner=shoppos shoppos_restored
   ```

4. Load the backup into that new database **as the app's user**. `PGUSER` matters: if another user loads it, the tables belong to that user and the app cannot start ("permission denied"):

   ```bash
   PGHOST=localhost PGUSER=shoppos pg_restore --exit-on-error --single-transaction --no-owner --no-privileges -d shoppos_restored /path/to/shoppos-YYYYMMDD-HHMMSS.dump
   ```

5. Point `PROD_DB_URL` at `shoppos_restored`.
6. Start the app.
7. Check the latest sales and the stock.

Keep the old database until you are sure the restored one is right. **Never load a backup over the existing database.** Everything recorded after the backup's timestamp is missing and must be typed in again.
