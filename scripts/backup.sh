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
