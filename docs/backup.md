# Backups and restore checks

ShopPOS stores its data in PostgreSQL. `scripts/backup.sh` saves it every night, encrypts it and copies it to a second place. `scripts/restore-check.sh` proves that a backup can be restored.

> **If you lose the private key or its password, all encrypted backups are lost.** Nobody can open them, not even you. Keep the key in two safe places, see [section 2](#2-create-the-keys-once).

```mermaid
flowchart LR
    db[("PostgreSQL")] --> lock["backup.sh<br/>encrypts with the public key"]
    lock --> first["BACKUP_DIR<br/>on the server"]
    first --> second["BACKUP_COPY_TO<br/>checksum compared"]
    second --> time["BACKUP_STATUS_FILE<br/>only the time"]
    time --> dash["Warning on the dashboard"]
    second --> check["restore-check.sh<br/>on your computer, with the private key"]
```

## 1. What is saved

- **Saved:** the whole PostgreSQL database (sales, returns, products, stock movements, users, audit log, day closings, Flyway history).
- **Not saved:** environment variables and passwords (`PROD_DB_URL`, `PROD_DB_USER`, `PROD_DB_PASSWORD`, `APP_ADMIN_PASSWORD`, and any others), and reverse-proxy settings (nginx, Caddy, TLS certificates). Keep those somewhere safe yourself.
- A backup does not contain `APP_SECURITY_CODEKEY`. Keep a copy of it apart from the backups: without it the login codes of admins stop working after a restore.
- A backup contains all shop data and password hashes. It is encrypted, but keep the files private anyway. Backups from before the encryption (names ending in `.dump`) are readable by anyone who has the file.

## 2. Create the keys, once

The backup uses two keys. The **public key** only locks and stays on the server. The **private key** opens and must never be on the server or next to the backups.

On **your own computer**, not on the server (needs `gpg`, on Windows it is part of Git Bash):

```bash
gpg --quick-generate-key "ShopPOS backup" default default never
gpg --armor --export "ShopPOS backup" > shoppos-backup-public.asc
gpg --armor --export-secret-keys "ShopPOS backup" > shoppos-backup-PRIVATE.asc
```

- `gpg` asks for a password for the private key. Choose a long one.
- Copy `shoppos-backup-PRIVATE.asc` to two safe places, for example a USB stick in a locked drawer and a second one in another building. Then delete the file from the computer.
- Write the password down and keep it in a different place than the key.
- Copy only `shoppos-backup-public.asc` to the server, here `/etc/shoppos-backup-public.asc`. The script refuses a file that holds the private key.

With a new key pair, old backups still need the **old** private key. Keep it as long as you keep those backups.

## 3. Set up the server

- Make sure `pg_dump` is not older than the PostgreSQL server's major version.
- Create a database user that can only read. Run this once as the PostgreSQL administrator (`postgres`):

  ```sql
  CREATE ROLE shoppos_backup LOGIN PASSWORD 'your_password_here';
  GRANT pg_read_all_data TO shoppos_backup;
  ```

  Without the `GRANT`, every backup fails with "permission denied".

- `gpg` must be installed on the server.
- The jobs below run as a system user, here `shoppos-backup`. It must **not** be the user of the app, so the app cannot open the backups. Create a folder for the backups that only this user can open, and one for the status file that everybody can read:

  ```bash
  install -d -m 700 -o shoppos-backup /var/backups/shoppos
  install -d -m 755 -o shoppos-backup /var/lib/shoppos-backup-status
  ```

- Store the database password in `~/.pgpass` with permissions `600`, never in a command or in Git:

  ```text
  localhost:5432:shoppos:shoppos_backup:your_password_here
  ```

  ```bash
  chmod 600 ~/.pgpass
  ```

- Choose the second place:
  - **A folder** on another disk, for example a USB disk or a network drive: `/mnt/backup-disk/shoppos`. The run fails when this folder is on the same disk as `BACKUP_DIR`, which also happens when the disk is not connected.
  - **Another computer** over SSH: `user@host:/folder`, without spaces. The backup user needs an SSH key without a password for it. Sign in once by hand first (`ssh user@host`), so the other computer is known.
- Put the settings in `/etc/shoppos-backup.env`:

  ```text
  PGHOST=localhost
  PGUSER=shoppos_backup
  PGDATABASE=shoppos
  BACKUP_DIR=/var/backups/shoppos
  BACKUP_PUBLIC_KEY=/etc/shoppos-backup-public.asc
  BACKUP_COPY_TO=/mnt/backup-disk/shoppos
  BACKUP_STATUS_FILE=/var/lib/shoppos-backup-status/last-backup
  ```

- Tell the app where the status file is, in its own settings (`/etc/shoppos.env`), and restart it:

  ```text
  APP_BACKUP_STATUSFILE=/var/lib/shoppos-backup-status/last-backup
  ```

## 4. Every night

Schedule a cron job of the backup user at **02:30** (the app cleans old login audit rows at 03:00). The log file must be writable for this user:

```cron
30 2 * * * set -a; . /etc/shoppos-backup.env; bash /opt/shop-pos/scripts/backup.sh >> /var/log/shoppos-backup.log 2>&1
```

Each good run:

1. writes `shoppos-YYYYMMDD-HHMMSS.dump.gpg` and `shoppos-YYYYMMDD-HHMMSS.dump.gpg.sha256` (both mode `600`). The readable data never reaches the disk;
2. copies both files to the second place and compares the checksum there;
3. writes the time to the status file;
4. removes only its own `shoppos-*` files older than `BACKUP_KEEP_DAYS` (default `14`) from `BACKUP_DIR`.

**How to notice a failure:** the script exits with code `1` and writes `Backup FAILED: ...` to the log. Old backups are kept, and the status file keeps the old time. If only the copy failed, the new backup on the server is good, but the run still counts as failed.

**The dashboard warns every admin** when:

| Message | Meaning |
|---|---|
| "No good backup is known" | `APP_BACKUP_STATUSFILE` is not set, or no backup and copy has worked yet |
| "The last good backup is too old" | More than 26 hours since the last good one started (`APP_BACKUP_MAXAGEHOURS` changes the limit) |
| "The time of the last backup cannot be read" | The app may not read the status file, or its content is wrong |

The app sees only this time, never the backups. It also warns on a development computer, because there are no backups there. The warning cannot tell whether a backup can be restored: only section 6 proves that.

## 5. Clean up the second place

The script never deletes old backups at the second place, so they fill the disk slowly. Remove them there by hand, or with a job on that computer, for example everything older than 90 days:

```bash
find /srv/shoppos-backups -maxdepth 1 -type f -name 'shoppos-*.dump.gpg*' -mtime +90 -delete
```

Unencrypted `.dump` files from before the encryption stay readable. Delete them there when you no longer need them.

## 6. Every month

Test a recent backup from the second place with `scripts/restore-check.sh`. Do it on **your own computer** with a throwaway PostgreSQL, because it needs the private key. Import the key once (`gpg --import shoppos-backup-PRIVATE.asc`). The PostgreSQL user must be allowed to create databases:

```bash
PGHOST=localhost PGUSER=postgres bash scripts/restore-check.sh /path/to/shoppos-YYYYMMDD-HHMMSS.dump.gpg
```

The script verifies the checksum, opens the backup with the private key, loads it into a new temporary database, checks the schema version and that an enabled admin exists, prints the row counts and `Newest sale`, and always drops the temporary database. Compare the row counts and `Newest sale` with what you expect. Old `.dump` files work the same way, without a key.

| Message | Meaning |
|---|---|
| "the file is damaged" | The file changed after the backup. Take the other copy. |
| "could not be decrypted" | The private key is missing or wrong, or the file was damaged before its checksum was made |

## 7. A real restore

1. Stop the app.
2. Run `scripts/restore-check.sh` on the backup file.
3. As the PostgreSQL administrator (`postgres`), create a **new** database owned by the app's user (the name in `PROD_DB_USER`, here `shoppos`):

   ```bash
   PGHOST=localhost PGUSER=postgres createdb --owner=shoppos shoppos_restored
   ```

4. Load the backup into that new database **as the app's user**. `PGUSER` matters: if another user loads it, the tables belong to that user and the app cannot start ("permission denied"). Run this on your own computer, so the private key never reaches the server:

   ```bash
   set -o pipefail
   gpg --decrypt /path/to/shoppos-YYYYMMDD-HHMMSS.dump.gpg | ssh you@server \
     "PGHOST=localhost PGUSER=shoppos pg_restore --exit-on-error --single-transaction --no-owner --no-privileges -d shoppos_restored"
   ```

   The database password comes from `~/.pgpass` of `you` on the server. For an old `.dump` file, use `cat` instead of `gpg --decrypt`.

5. Point `PROD_DB_URL` at `shoppos_restored`.
6. Start the app.
7. Check the latest sales and the stock.

Keep the old database until you are sure the restored one is right. **Never load a backup over the existing database.** Everything recorded after the backup's timestamp is missing and must be typed in again.
