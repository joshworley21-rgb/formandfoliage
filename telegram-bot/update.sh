#!/usr/bin/env bash
# Update the bot from GitHub: fetch main, test the new version on its own,
# and only then switch to it and restart. A failed test leaves the running
# bot, its packages and the files on disk exactly as they were. If the new
# version then won't stay running, the last one is put back.
#
#   bash /opt/formandfoliage/telegram-bot/update.sh
#
# NO_RESTART=1 does everything except the restart and the check after it (used
# by the bot's /update where secure-bot.sh hasn't been run: it restarts itself).
# FORCE=1 tries a version again that was put back before.
set -euo pipefail

main() {
  REPO="${REPO_DIR:-/opt/formandfoliage}"
  VENV="${VENV_DIR:-/opt/sitelog/venv}"
  SERVICE="${SERVICE_NAME:-sitelog}"
  ENV_FILE="${ENV_FILE:-/opt/sitelog/secretary.env}"
  BAD="$(dirname "$VENV")/bad-version"
  data=$(sed -n 's/^DATA_DIR=//p' "$ENV_FILE" 2>/dev/null | tail -1 | tr -d '"'"'"' ' || true)
  STARTED="${data:-$(dirname "$VENV")/secretary_data}/started"

  cd "$REPO"
  before=$(git rev-parse HEAD)
  # Git's own tidying-up is done apart, silently: the bot reads what's printed here.
  git -c gc.auto=0 -c maintenance.auto=false fetch -q --depth 1 origin main
  git gc --auto --quiet >/dev/null 2>&1 || true
  after=$(git rev-parse FETCH_HEAD)

  if [ "$before" = "$after" ]; then
    echo "UP_TO_DATE ${before:0:7}"
    return 0
  fi
  if [ "${FORCE:-0}" != 1 ] && [ "$(cat "$BAD" 2>/dev/null || true)" = "$after" ]; then
    echo "SKIPPED_BAD ${after:0:7}"
    return 0
  fi

  check=$(mktemp -d)
  trap 'rm -rf "$check" "$VENV.new"' EXIT
  git archive "$after" telegram-bot | tar -x -C "$check"

  # Different packages go in a fresh set beside the live one, never into it.
  py="$VENV/bin/python"
  new_packages=0
  if ! cmp -s "$REPO/telegram-bot/requirements.txt" "$check/telegram-bot/requirements.txt"; then
    new_packages=1
    rm -rf "$VENV.new"
    "$("$py" -c 'import sys; print(sys._base_executable)')" -m venv "$VENV.new"
    py="$VENV.new/bin/python"
    "$py" -m pip install -q -r "$check/telegram-bot/requirements.txt"
  fi

  # The tests get none of the bot's keys, and as root they run as "nobody".
  as=()
  if [ "$(id -u)" = 0 ] && runuser -u nobody -- "$py" -c 'import telegram' 2>/dev/null; then
    as=(runuser -u nobody --)
    chown -R nobody "$check"
  fi
  mkdir -p "$check/tmp" && chmod 1777 "$check/tmp"
  if ! (cd "$check/telegram-bot" && env -i PATH="$PATH" HOME="$check/tmp" TMPDIR="$check/tmp" LANG=C.UTF-8 \
        PYTHONDONTWRITEBYTECODE=1 "${as[@]}" "$py" test_secretary.py) >"$check.log" 2>&1; then
    echo "TESTS_FAILED ${after:0:7}"
    tail -n 15 "$check.log"
    rm -f "$check.log"
    return 1
  fi
  rm -f "$check.log"

  switch_to "$after"
  title=$(git log -1 --format='%s' "$after")

  if [ "${NO_RESTART:-0}" = 1 ]; then
    echo "UPDATED ${before:0:7} ${after:0:7}"
    echo "$title"
    return 0
  fi

  if restart_and_check; then
    rm -f "$BAD"
    echo "UPDATED ${before:0:7} ${after:0:7}"
    echo "$title"
    return 0
  fi
  echo "$after" > "$BAD"
  switch_to "$before"
  systemctl restart "$SERVICE" || true
  echo "ROLLED_BACK ${after:0:7} ${before:0:7}"
  echo "$title"
  return 1
}

# Files and packages together. Called again with the old version, it swaps back.
switch_to() {
  git -C "$REPO" -c advice.detachedHead=false checkout -q "$1"
  [ "$new_packages" = 1 ] || return 0
  if [ "$1" = "$after" ]; then
    rm -rf "$VENV.old"
    mv "$VENV" "$VENV.old"
    mv "$VENV.new" "$VENV"
  else
    rm -rf "$VENV.bad"
    mv "$VENV" "$VENV.bad"
    mv "$VENV.old" "$VENV"
    rm -rf "$VENV.bad"
  fi
}

# Up, and still the same process a little later (not starting and dying in a loop).
restart_and_check() {
  rm -f "$STARTED"
  systemctl restart "$SERVICE" || return 1
  for _ in $(seq "${START_TRIES:-30}"); do
    [ -e "$STARTED" ] && break
    sleep 2
  done
  [ -e "$STARTED" ] || return 1
  pid=$(systemctl show -p MainPID --value "$SERVICE")
  sleep "${SETTLE_SECONDS:-20}"
  systemctl is-active --quiet "$SERVICE" && [ "$(systemctl show -p MainPID --value "$SERVICE")" = "$pid" ]
}

main "$@"
exit
