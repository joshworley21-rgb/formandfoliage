#!/usr/bin/env bash
# Run on an ephemeral runner. Never include the raw dump or keys in artifacts.
set -euo pipefail
umask 077
: "${DB_URL:?Set SUPABASE_DB_URL in GitHub Actions}"
: "${BACKUP_PASSPHRASE:?Set CRM_BACKUP_PASSPHRASE in GitHub Actions}"
: "${RUNNER_TEMP:?Missing runner temporary directory}"
if [[ ${#BACKUP_PASSPHRASE} -lt 32 || "$BACKUP_PASSPHRASE" == *$'\n'* || "$BACKUP_PASSPHRASE" == *$'\r'* ]]; then
  echo "Use a single-line backup passphrase with at least 32 characters." >&2
  exit 1
fi
pass="$BACKUP_PASSPHRASE"
url="$DB_URL"
unset BACKUP_PASSPHRASE DB_URL
export GNUPGHOME="$(mktemp -d "$RUNNER_TEMP/gpg.XXXXXXXX")"
trap 'rm -rf -- "$GNUPGHOME"' EXIT
out="$RUNNER_TEMP/crm-export"
mkdir "$out"
PGDATABASE="$(printf '%s' "$url" | python3 scripts/normalise-db-url.py 2>/dev/null)" || {
  echo "Check the database URL in GitHub Actions." >&2
  exit 1
}
unset url
# libpq accepts connection URIs through the dbname argument. Expand inside
# the temporary container only. Do not log database output or URL errors.
export PGDATABASE
docker run --rm -e PGDATABASE -e PGSSLMODE=require -e PGCONNECT_TIMEOUT=30 postgres:18 \
  sh -ec 'exec pg_dump --dbname="$PGDATABASE" --no-password --schema=public --no-owner --no-privileges --format=custom --lock-wait-timeout=30s' 2>/dev/null |
  gpg --no-autostart --batch --pinentry-mode loopback --passphrase-fd 3 --no-symkey-cache \
    --symmetric --s2k-count 65011712 --cipher-algo AES256 --compress-algo none --output "$out/crm.dump.gpg" 3<<<"$pass"
unset PGDATABASE
decrypt() {
  gpg --no-autostart --batch --pinentry-mode loopback --passphrase-fd 3 --no-symkey-cache \
    --decrypt "$out/crm.dump.gpg" 3<<<"$pass"
}
decrypt | docker run --rm -i postgres:18 pg_restore --list > "$GNUPGHOME/list"
for table in clients visits invoices; do
  grep -q "TABLE DATA public $table " "$GNUPGHOME/list"
done
# Decode the whole archive to detect broken data blocks, without executing SQL.
decrypt | docker run --rm -i postgres:18 pg_restore --file=/dev/null
unset pass
(cd "$out" && sha256sum crm.dump.gpg >SHA256SUMS && sha256sum --check SHA256SUMS)
