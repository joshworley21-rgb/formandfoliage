#!/usr/bin/env bash
# The invoice PDFs (as sent to clients), encrypted with the same passphrase as
# the database backup. Run after encrypted-backup.sh on the same runner.
set -euo pipefail
umask 077
: "${SUPABASE_ACCESS_TOKEN:?Set SUPABASE_ACCESS_TOKEN in GitHub Actions}"
: "${PROJECT_REF:?Set SUPABASE_PROJECT_REF in GitHub Actions}"
: "${BACKUP_PASSPHRASE:?Set CRM_BACKUP_PASSPHRASE in GitHub Actions}"
: "${RUNNER_TEMP:?Missing runner temporary directory}"
pass="$BACKUP_PASSPHRASE"
unset BACKUP_PASSPHRASE
out="$RUNNER_TEMP/crm-export"
mkdir -p "$out"
work="$(mktemp -d "$RUNNER_TEMP/pdfs.XXXXXXXX")"
export GNUPGHOME="$(mktemp -d "$RUNNER_TEMP/gpg.XXXXXXXX")"
trap 'rm -rf -- "$work" "$GNUPGHOME"' EXIT

# The storage key comes from Supabase's management API with the deploy token,
# so no extra secret is needed. Kept in a variable, never echoed.
SERVICE_KEY="$(curl -fsS -H "Authorization: Bearer $SUPABASE_ACCESS_TOKEN" \
  "https://api.supabase.com/v1/projects/$PROJECT_REF/api-keys?reveal=true" |
  python3 -c 'import json,sys; print(next(k["api_key"] for k in json.load(sys.stdin) if k.get("name") == "service_role"))')"
unset SUPABASE_ACCESS_TOKEN
export SERVICE_KEY SUPABASE_URL="https://$PROJECT_REF.supabase.co"
python3 scripts/fetch-invoice-pdfs.py "$work/invoices"
unset SERVICE_KEY

tar -C "$work" -cf - invoices |
  gpg --no-autostart --batch --pinentry-mode loopback --passphrase-fd 3 --no-symkey-cache \
    --symmetric --s2k-count 65011712 --cipher-algo AES256 --output "$out/invoices.tar.gpg" 3<<<"$pass"
# Check it opens and lists the same number of PDFs.
count=$(gpg --no-autostart --batch --pinentry-mode loopback --passphrase-fd 3 --no-symkey-cache \
  --decrypt "$out/invoices.tar.gpg" 3<<<"$pass" | tar -tf - | grep -c '\.pdf$' || true)
expected=$(find "$work/invoices" -name '*.pdf' | wc -l)
unset pass
[ "$count" = "$expected" ] || { echo "The invoice archive didn't check out." >&2; exit 1; }
echo "Invoice archive checked: $count PDFs"
(cd "$out" && sha256sum invoices.tar.gpg >>SHA256SUMS && sha256sum --check SHA256SUMS)
