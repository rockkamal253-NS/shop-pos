#!/usr/bin/env bash
# Proves that a backup can be restored: loads it into a new temporary database, checks it, then drops that database.
# It never touches an existing database. Usage: scripts/restore-check.sh FILE
# An encrypted backup (.dump.gpg) needs the private key in the gpg keyring of the user who runs this. See docs/backup.md.
# Connection: PGHOST, PGPORT, PGUSER, and PGPASSFILE or PGPASSWORD. The user must be allowed to create databases.
set -euo pipefail

fail() { echo "Restore check FAILED: $*" >&2; exit 1; }

[ $# -eq 1 ] || fail "give exactly one backup file."
file="$1"
[ -f "$file" ] || fail "$file does not exist."
[ -f "$file.sha256" ] || fail "$file.sha256 is missing. Copy both files."
(cd -- "$(dirname -- "$file")" && sha256sum --check --status -- "$(basename -- "$file").sha256") \
    || fail "the file is damaged: its checksum does not match."

# Writes the readable backup to the output, never to the disk. Old backups (.dump) are not encrypted.
read_backup() {
    case "$file" in
        *.gpg) gpg --quiet --decrypt -- "$file" ;;
        *) cat -- "$file" ;;
    esac
}
if [[ "$file" = *.gpg ]]; then
    command -v gpg > /dev/null || fail "gpg is not installed."
    if [ -t 0 ]; then GPG_TTY=$(tty); export GPG_TTY; fi
    read_backup > /dev/null || fail "the file could not be decrypted: the private key is missing or wrong, or the file is damaged."
fi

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
read_backup | pg_restore --no-password --exit-on-error --single-transaction --no-owner --no-privileges -d "$db" \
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
