#!/usr/bin/env bash
# Saves one encrypted backup of the production database with its checksum, copies both to a second place,
# writes the time for the app, and deletes old backups in BACKUP_DIR.
# Connection: the standard PostgreSQL variables (PGHOST, PGPORT, PGUSER, PGDATABASE, and PGPASSFILE or PGPASSWORD).
# Required: BACKUP_DIR, BACKUP_PUBLIC_KEY (key file), BACKUP_COPY_TO (/folder or user@host:/folder), BACKUP_STATUS_FILE.
# Optional: BACKUP_KEEP_DAYS (default 14). See docs/backup.md.
set -euo pipefail
umask 077

fail() { echo "Backup FAILED: $*" >&2; exit 1; }

[ -n "${PGDATABASE:-}" ] || fail "PGDATABASE is not set."
[ -n "${BACKUP_DIR:-}" ] || fail "BACKUP_DIR is not set."
[ -d "$BACKUP_DIR" ] || fail "the folder $BACKUP_DIR does not exist."
keep_days="${BACKUP_KEEP_DAYS:-14}"
[[ "$keep_days" =~ ^[1-9][0-9]{0,3}$ ]] || fail "BACKUP_KEEP_DAYS must be a whole number from 1 to 9999."

[ -n "${BACKUP_PUBLIC_KEY:-}" ] || fail "BACKUP_PUBLIC_KEY is not set."
command -v gpg > /dev/null || fail "gpg is not installed."
key_info=$(gpg --batch --quiet --with-colons --show-keys -- "$BACKUP_PUBLIC_KEY") \
    || fail "$BACKUP_PUBLIC_KEY is not a readable key file."
! grep -q '^sec:' <<< "$key_info" || fail "$BACKUP_PUBLIC_KEY holds the PRIVATE key. Remove it from this server."

[ -n "${BACKUP_COPY_TO:-}" ] || fail "BACKUP_COPY_TO is not set."
copy_host=""
copy_dir="$BACKUP_COPY_TO"
if [[ "$BACKUP_COPY_TO" =~ ^([A-Za-z0-9_][A-Za-z0-9._@-]*):(/[A-Za-z0-9._/-]*)$ ]]; then
    copy_host="${BASH_REMATCH[1]}"
    copy_dir="${BASH_REMATCH[2]}"
elif [[ "$BACKUP_COPY_TO" != /* ]]; then
    fail "BACKUP_COPY_TO must be /folder or user@host:/folder, without spaces or special characters after the host."
fi

[ -n "${BACKUP_STATUS_FILE:-}" ] || fail "BACKUP_STATUS_FILE is not set."
[ -d "$(dirname -- "$BACKUP_STATUS_FILE")" ] || fail "the folder of $BACKUP_STATUS_FILE does not exist."

started=$(date +%s)
name="shoppos-$(date -d "@$started" +%Y%m%d-%H%M%S).dump.gpg"
target="$BACKUP_DIR/$name"
[ ! -e "$target" ] || fail "$target already exists."
partial="$target.partial"
trap 'rm -f -- "$partial" "$BACKUP_STATUS_FILE.partial"' EXIT

# The dump goes straight into gpg, so a readable backup never reaches the disk.
pg_dump --format=custom --no-password \
    | gpg --batch --quiet --compress-algo none --recipient-file "$BACKUP_PUBLIC_KEY" --encrypt --output "$partial" \
    || fail "the database could not be saved and encrypted."
checksum=$(sha256sum < "$partial")
echo "${checksum%% *}  $name" > "$target.sha256"
mv -- "$partial" "$target"

# Runs these commands in the folder at the second place.
at_second_place() {
    if [ -n "$copy_host" ]; then
        ssh "${ssh_options[@]}" -- "$copy_host" "cd $copy_dir && { $1; }"
    else
        (cd -- "$copy_dir" && eval "$1")
    fi
}
not_copied() { fail "the copy to $BACKUP_COPY_TO did not work$*. The backup on this server is good: $target"; }
copy_failed() {
    at_second_place "rm -f $name.partial $name $name.sha256" || true
    not_copied "$@"
}
ssh_options=(-o BatchMode=yes -o ConnectTimeout=30 -o ServerAliveInterval=30)
if [ -n "$copy_host" ]; then
    scp -q "${ssh_options[@]}" -- "$target" "$copy_host:$copy_dir/$name.partial" || copy_failed
    scp -q "${ssh_options[@]}" -- "$target.sha256" "$copy_host:$copy_dir/$name.sha256" || copy_failed
else
    [ -d "$copy_dir" ] || not_copied " (the folder does not exist)"
    # A disk that is not mounted leaves an ordinary folder on the server's own disk.
    [ "$(stat -L -c %d -- "$copy_dir")" != "$(stat -L -c %d -- "$BACKUP_DIR")" ] \
        || not_copied " (it is on the same disk as BACKUP_DIR; is the second disk connected?)"
    cp -- "$target" "$copy_dir/$name.partial" || copy_failed
    cp -- "$target.sha256" "$copy_dir/$name.sha256" || copy_failed
fi
at_second_place "sync $name.partial $name.sha256 && mv $name.partial $name && sha256sum --check --status $name.sha256" \
    || copy_failed " (the checksum does not match)"

# Only the time, for the warning on the dashboard. The app may read this file, but not the backups.
{ date -u -d "@$started" +%Y-%m-%dT%H:%M:%SZ > "$BACKUP_STATUS_FILE.partial" \
    && chmod 644 -- "$BACKUP_STATUS_FILE.partial" \
    && mv -- "$BACKUP_STATUS_FILE.partial" "$BACKUP_STATUS_FILE"; } || fail "$BACKUP_STATUS_FILE could not be written."

# Only after a good backup and copy: remove our own files that are older than the limit.
find "$BACKUP_DIR" -maxdepth 1 -type f \( -name 'shoppos-*.dump' -o -name 'shoppos-*.dump.sha256' \
    -o -name 'shoppos-*.dump.gpg' -o -name 'shoppos-*.dump.gpg.sha256' \) -mmin +"$((keep_days * 1440))" -delete

echo "Backup OK: $target ($(wc -c < "$target") bytes), copied to $BACKUP_COPY_TO"
