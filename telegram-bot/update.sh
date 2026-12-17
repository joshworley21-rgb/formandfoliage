#!/usr/bin/env bash
# Update the bot from GitHub: fetch main, test the new version on its own,
# and only then switch to it and restart. A failed test leaves the running
# bot and the files on disk exactly as they were.
#
#   bash /opt/formandfoliage/telegram-bot/update.sh
#
# NO_RESTART=1 does everything except the restart (the bot's /update uses it,
# then restarts itself once it has replied).
set -euo pipefail

REPO="${REPO_DIR:-/opt/formandfoliage}"
VENV="${VENV_DIR:-/opt/sitelog/venv}"
SERVICE="${SERVICE_NAME:-sitelog}"

cd "$REPO"
before=$(git rev-parse --short HEAD)
git fetch -q --depth 1 origin main
after=$(git rev-parse --short FETCH_HEAD)

if [ "$before" = "$after" ]; then
  echo "UP_TO_DATE $before"
  exit 0
fi

check=$(mktemp -d)
trap 'rm -rf "$check"' EXIT
git archive FETCH_HEAD telegram-bot | tar -x -C "$check"
"$VENV/bin/pip" install -q -r "$check/telegram-bot/requirements.txt"
if ! (cd "$check/telegram-bot" && DATA_DIR="$check/data" "$VENV/bin/python" test_secretary.py >"$check/test.log" 2>&1); then
  echo "TESTS_FAILED $after"
  tail -n 15 "$check/test.log"
  exit 1
fi

git -c advice.detachedHead=false checkout -q FETCH_HEAD
echo "UPDATED $before $after"
git log -1 --format='%s' FETCH_HEAD

if [ "${NO_RESTART:-0}" != "1" ]; then
  systemctl restart "$SERVICE"
  echo "RESTARTED"
fi
