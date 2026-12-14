#!/usr/bin/env bash
# Schedule on a trusted backup host with a configured PostgreSQL service.
set -euo pipefail
umask 077
: "${PGSERVICE:?Configure a read-only PostgreSQL service first}"
: "${CRM_BACKUP_DIR:?Set a private encrypted backup destination}"
mkdir -p "$CRM_BACKUP_DIR"
stage="$(mktemp -d "$CRM_BACKUP_DIR/.partial.XXXXXXXX")"
trap 'rm -f "$stage/data.dump" "$stage/contents.txt" "$stage/SHA256SUMS"; rmdir "$stage" 2>/dev/null || true' EXIT
pg_dump --no-password --format=custom --schema=public --no-owner --no-privileges --file="$stage/data.dump"
pg_restore --list "$stage/data.dump" > "$stage/contents.txt"
for table in invoices visits clients; do
  grep -q "TABLE DATA public $table " "$stage/contents.txt"
done
(cd "$stage" && sha256sum data.dump >SHA256SUMS && sha256sum --check SHA256SUMS)
dest="$CRM_BACKUP_DIR/$(date -u +%Y%m%dT%H%M%SZ)-${stage##*.}"
mv "$stage" "$dest"
trap - EXIT
printf 'Backup completed in %s\n' "$dest"
