#!/usr/bin/env bash
# Put today's encrypted backup in a private repository, away from this public one.
# Keeps the last 30 days, and the first of each month for a year. Run after
# encrypted-backup.sh (and encrypted-invoice-backup.sh) on the same runner.
set -euo pipefail
umask 077
: "${BACKUP_TOKEN:?Set CRM_BACKUP_TOKEN in GitHub Actions}"
: "${BACKUP_REPO:?Set BACKUP_REPO, for example you/formandfoliage-backups}"
: "${RUNNER_TEMP:?Missing runner temporary directory}"
from="$RUNNER_TEMP/crm-export"
today="${TODAY:-$(date -u +%F)}"
[ -s "$from/crm.dump.gpg" ] || { echo "There's no database backup to store." >&2; exit 1; }

# Never into a repository other people can read.
if [ -z "${BACKUP_URL:-}" ]; then
  private="$(curl -fsS -H "Authorization: Bearer $BACKUP_TOKEN" "https://api.github.com/repos/$BACKUP_REPO" |
    python3 -c 'import json,sys; print(json.load(sys.stdin).get("private"))')" || {
    echo "::error::Can't reach $BACKUP_REPO. Check it exists and that CRM_BACKUP_TOKEN hasn't expired." >&2
    exit 1
  }
  [ "$private" = "True" ] || { echo "::error::$BACKUP_REPO isn't private, so nothing was stored there." >&2; exit 1; }
  BACKUP_URL="https://github.com/$BACKUP_REPO.git"
  auth="$(printf 'x-access-token:%s' "$BACKUP_TOKEN" | base64 -w0)"
  echo "::add-mask::$auth"
  export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0="http.https://github.com/.extraheader" \
    GIT_CONFIG_VALUE_0="Authorization: Basic $auth"
fi
unset BACKUP_TOKEN

work="$(mktemp -d "$RUNNER_TEMP/backups.XXXXXXXX")"
trap 'rm -rf -- "$work"' EXIT
git init -q "$work"
cd "$work"
git remote add origin "$BACKUP_URL"
# A branch of its own, so nothing else in that repository is touched.
old=""
refs="$(git ls-remote origin refs/heads/backups)"
if [ -n "$refs" ]; then
  git fetch -q --depth 1 origin backups
  old="$(git rev-parse FETCH_HEAD)"
  git checkout -q "$old" -- .
fi

rm -rf "$today"
mkdir "$today"
cp "$from/crm.dump.gpg" "$from/SHA256SUMS" "$today/"
[ ! -f "$from/invoices.tar.gpg" ] || cp "$from/invoices.tar.gpg" "$today/"
(cd "$today" && sha256sum --quiet --check SHA256SUMS)

month_ago="$(date -u -d "$today - 30 days" +%F)"
year_ago="$(date -u -d "$today - 366 days" +%F)"
for day in ????-??-??; do
  if [[ "$day" < "$year_ago" ]] || { [[ "$day" < "$month_ago" ]] && [ "${day: -2}" != 01 ]; }; then
    rm -rf "$day"
  fi
done

cat >README.md <<'TEXT'
Encrypted copies of the CRM, one folder a day. To open one, with the
CRM_BACKUP_PASSPHRASE:

    gpg --decrypt crm.dump.gpg > crm.dump          # then pg_restore
    gpg --decrypt invoices.tar.gpg | tar -x        # the invoice PDFs
TEXT
git add -A
git -c user.name="CRM backup" -c user.email="backup@users.noreply.github.com" commit -q -m "Backup $today" || true
# One commit, replaced each day, so what's dropped above is really gone.
git push -q --force-with-lease="refs/heads/backups:$old" origin HEAD:refs/heads/backups
echo "Stored $today. Copies kept: $(ls -d ????-??-?? | wc -l)"
