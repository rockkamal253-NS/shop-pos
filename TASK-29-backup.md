# TASK-29 — Backup script and a check that a backup can be restored

Branch: `backup-scripts` (from `origin/main`, AFTER TASK-28 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
The README only says "take a nightly `pg_dump`". There is no script, nothing notices a failed or damaged backup, and nobody has proved that a backup can be restored.

## What to build
1. `scripts/backup.sh`: one compressed backup with a checksum file; deletes its own files older than 14 days, only after a new good backup.
2. `scripts/restore-check.sh FILE`: checks the checksum, loads the backup into a NEW temporary database, checks it, prints the row counts, and always drops that database. It never touches an existing database.
3. `.gitattributes` with the one line `*.sh text eol=lf`. Without it, Git on Windows writes Windows line endings and Bash on Linux refuses the scripts.
4. A test that runs both scripts on real PostgreSQL 16, and `docs/backup.md`.

The scripts below were already tested on PostgreSQL 16. Copy them EXACTLY, with LF line endings. If you think a line is wrong, STOP and report it; do not change it.

### `scripts/backup.sh`
```bash
#!/usr/bin/env bash
# Saves one compressed backup of the production database with its checksum, and deletes old ones.
# Connection: the standard PostgreSQL variables (PGHOST, PGPORT, PGUSER, PGDATABASE, and PGPASSFILE or PGPASSWORD).
# Settings: BACKUP_DIR (required), BACKUP_KEEP_DAYS (default 14). See docs/backup.md.
set -euo pipefail
umask 077

fail() { echo "Backup FAILED: $*" >&2; exit 1; }

[ -n "${PGDATABASE:-}" ] || fail "PGDATABASE is not set."
[ -n "${BACKUP_DIR:-}" ] || fail "BACKUP_DIR is not set."
[ -d "$BACKUP_DIR" ] || fail "the folder $BACKUP_DIR does not exist."
keep_days="${BACKUP_KEEP_DAYS:-14}"
[[ "$keep_days" =~ ^[1-9][0-9]{0,3}$ ]] || fail "BACKUP_KEEP_DAYS must be a whole number from 1 to 9999."

target="$BACKUP_DIR/shoppos-$(date +%Y%m%d-%H%M%S).dump"
[ ! -e "$target" ] || fail "$target already exists."
partial="$target.partial"
trap 'rm -f -- "$partial"' EXIT

pg_dump --format=custom --no-password --file="$partial" || fail "pg_dump did not finish."
pg_restore --list "$partial" > /dev/null || fail "the backup file cannot be read back."
checksum=$(sha256sum < "$partial")
echo "${checksum%% *}  $(basename -- "$target")" > "$target.sha256"
mv -- "$partial" "$target"

# Only after a good backup: remove our own files that are older than the limit.
find "$BACKUP_DIR" -maxdepth 1 -type f \( -name 'shoppos-*.dump' -o -name 'shoppos-*.dump.sha256' \) \
    -mmin +"$((keep_days * 1440))" -delete

echo "Backup OK: $target ($(wc -c < "$target") bytes)"
```

### `scripts/restore-check.sh`
```bash
#!/usr/bin/env bash
# Proves that a backup can be restored: loads it into a new temporary database, checks it, then drops that database.
# It never touches an existing database. Usage: scripts/restore-check.sh FILE
# Connection: PGHOST, PGPORT, PGUSER, and PGPASSFILE or PGPASSWORD. The user must be allowed to create databases.
set -euo pipefail

fail() { echo "Restore check FAILED: $*" >&2; exit 1; }

[ $# -eq 1 ] || fail "give exactly one backup file."
file="$1"
[ -f "$file" ] || fail "$file does not exist."
[ -f "$file.sha256" ] || fail "$file.sha256 is missing. Copy both files."
(cd -- "$(dirname -- "$file")" && sha256sum --check --status -- "$(basename -- "$file").sha256") \
    || fail "the file is damaged: its checksum does not match."

db="shoppos_restore_check_$(date +%Y%m%d%H%M%S)_$$"
created=no
cleanup() {
    if [ "$created" = yes ]; then
        dropdb --no-password --if-exists "$db" || echo "Please drop the database $db by hand." >&2
    fi
}
trap cleanup EXIT

query() { psql --no-password --no-psqlrc -v ON_ERROR_STOP=1 -At -d "$db" -c "$1"; }

createdb --no-password "$db" || fail "the temporary database could not be created."
created=yes
pg_restore --no-password --exit-on-error --single-transaction --no-owner --no-privileges -d "$db" "$file" \
    || fail "the backup could not be loaded."

version=$(query "select version from flyway_schema_history where success and version is not null order by installed_rank desc limit 1") \
    || fail "this is not a ShopPOS backup."
[ -n "$version" ] || fail "no applied migration was found."
[ "$(query "select count(*) from flyway_schema_history where not success")" = 0 ] || fail "a migration had failed."
[ "$(query "select count(*) from users where role = 'ADMIN' and enabled")" -gt 0 ] || fail "there is no enabled admin."

echo "Schema version: V$version"
tables=$(query "select table_name from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' order by table_name")
for table in $tables; do
    echo "$table: $(query "select count(*) from \"$table\"") rows"
done
echo "Newest sale: $(query "select coalesce(max(created_at)::text, 'none') from sales")"
echo "Restore check OK: $file"
```

## Files in scope (nothing else)
- NEW: `scripts/backup.sh`, `scripts/restore-check.sh`, `.gitattributes`, `docs/backup.md`
- NEW: `src/test/java/com/example/shoppos/BackupScriptsTest.java`
- CHANGED: `README.md`, `docs/README.md` (ONLY the edits under "Docs")
- `TASK-29-backup.md` (this file)
- NO change to `src/main`, `pom.xml`, migrations, CI, `scripts/build-css.sh` or any existing test.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt.
- NEVER run the two scripts, `pg_dump`, `pg_restore`, `createdb` or `dropdb` directly on this computer: a PostgreSQL client is installed here and could reach a real database. They run only inside the test's container.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.

## Tests: `BackupScriptsTest` (write it first and see it fail, because the scripts do not exist)
Plain JUnit with `@Testcontainers(disabledWithoutDocker = true)` and a static `PostgreSQLContainer<>("postgres:16")`; no Spring context. The image already contains Bash, `pg_dump`, `pg_restore`, `psql`, `createdb` and `sha256sum`.
- Setup: copy both scripts from the project into the container with `MountableFile.forHostPath`. Create the real schema with `Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").load().migrate()`. Insert by JDBC one enabled admin with an Arabic display name, one category, one product, and one sale with one line.
- Run the scripts with `execInContainer("bash", "-c", ...)`, setting `PGUSER`, `PGPASSWORD`, `PGDATABASE`, `BACKUP_DIR`. Check the exit code AND the message. Give each test its own backup folder.
- Two backups in the same second are refused on purpose: use separate folders instead of `sleep`.

| Case | Expected |
|---|---|
| Good backup, in a folder with a space in its name | exit 0, "Backup OK", one `.dump` and one `.dump.sha256`, both with permissions 600, no `.partial` left |
| Restore check of that file | exit 0, "Schema version: V7", `users: 1 rows`, `sales: 1 rows`, "Restore check OK" |
| Load the backup into another new database by hand | the Arabic name and the sale total are the same as in the original |
| Files 13 and 15 days old (`touch -d`), plus a 99 days old `holiday.dump` | after a good backup only the 15 days old `shoppos-` files are gone |
| Wrong database name, with a 15 days old backup present | exit 1, "Backup FAILED", the old backup is STILL there, no `.partial` left |
| `BACKUP_KEEP_DAYS` = `0`, `-1`, `abc`, `1.5`; `BACKUP_DIR` empty or missing; `PGDATABASE` empty | exit 1 with the matching message |
| One byte changed in the file | exit 1, "the file is damaged" |
| File cut in half, with a NEW correct checksum | exit 1, "could not be loaded" |
| The `.sha256` file is missing | exit 1, "is missing. Copy both files." |
| Backup of an empty database | exit 1, "this is not a ShopPOS backup" |
| Backup with no enabled admin | exit 1, "there is no enabled admin" |
| After every restore check, good or failed | no database whose name starts with `shoppos_restore_check_`, and the original rows are unchanged |
| Both script files | contain no `\r` |

If the expected schema version is no longer 7, read it from Flyway in the test instead of writing the number.

## Docs
- `docs/backup.md` (NEW, short, simple English):
  1. **What is saved**: the whole database. NOT saved: the environment variables and passwords, the proxy settings. Keep those somewhere safe yourself. A backup contains all shop data and the password hashes: treat it as secret.
  2. **Set up**: `pg_dump` must not be older than the server's major version; a folder only the backup user can open (`chmod 700`); the password in `~/.pgpass` (`chmod 600`), never in the command or in Git.
  3. **Every night**: a cron example at 02:30 (the app cleans old login rows at 03:00) that sets `PGHOST`, `PGUSER`, `PGDATABASE`, `BACKUP_DIR`, runs `bash scripts/backup.sh` and appends to a log. How to notice a failure: exit code 1 and "Backup FAILED" in the log.
  4. **Copy both files to another machine.** A backup on the same disk is lost together with the server. The script does not do this.
  5. **Every month**: `restore-check.sh`, best on another machine with a throwaway PostgreSQL, not on the busy server. The user must be allowed to create databases. Compare the row counts and "Newest sale" with what you expect.
  6. **A real restore**: stop the app; run the restore check on the file; create a NEW database owned by the app's user (`createdb --owner=shoppos shoppos_restored`); load it as that user (`pg_restore --exit-on-error --single-transaction --no-owner --no-privileges -d shoppos_restored FILE`); point `PROD_DB_URL` at it; start the app; check the latest sales and the stock. Keep the old database until you are sure. Never load a backup over the existing database. Everything after the backup's time is missing and must be typed in again.
- `README.md`: deploy item 5 becomes one or two sentences with a link to `docs/backup.md`; add both scripts to the project structure.
- `docs/README.md`: a row for `backup.md` in the table, and TASK-29 in the list.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running) and every case in the table has a test.

## Out of scope (list as follow-ups, do not do)
Copying to another machine, encryption, alerts by mail, backups of H2, a script that replaces the production database, a scheduled CI job.
