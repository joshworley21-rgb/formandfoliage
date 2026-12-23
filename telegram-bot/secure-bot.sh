#!/usr/bin/env bash
# Run the bot as its own user instead of root. It can then only write to its
# own data folder: it can't change its code, read the settings file or touch
# the rest of the server. Updates are done for it by a separate root job, which
# puts the last version back if a new one won't stay running.
#
# Run once:  sudo bash /opt/formandfoliage/telegram-bot/secure-bot.sh
# Safe to run again. If the bot doesn't come back up, everything is put back.
set -euo pipefail

say() { printf '\n== %s\n' "$*"; }
die() { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run it with sudo."
HERE=/opt/formandfoliage/telegram-bot
BASE=/opt/sitelog
UNITS=/etc/systemd/system
[ -f "$BASE/secretary.env" ] || die "$BASE/secretary.env isn't there. Fill that in first (see README.md)."
DATA=$(sed -n 's/^DATA_DIR=//p' "$BASE/secretary.env" | tail -1 | tr -d '"'"'"' ')
DATA="${DATA:-$BASE/secretary_data}"
[ "$DATA" = "$BASE/secretary_data" ] || die "DATA_DIR is $DATA. Move that folder to $BASE/secretary_data, change the setting, and run this again."

say "Making the sitelog user"
id sitelog >/dev/null 2>&1 || useradd --system --home-dir "$BASE" --no-create-home --shell /usr/sbin/nologin sitelog
chmod 755 "$BASE"
chmod -R go+rX "$HERE" "$BASE/venv"
runuser -u sitelog -- "$BASE/venv/bin/python" -c 'import telegram' \
  || die "the sitelog user can't use $BASE/venv. Nothing about the running bot was changed."
runuser -u sitelog -- test -r "$HERE/jwgs_secretary.py" \
  || die "the sitelog user can't read $HERE. Nothing about the running bot was changed."

say "Switching the bot over"
systemctl stop sitelog 2>/dev/null || true
old=$(mktemp)
had_old=0
[ -f "$UNITS/sitelog.service" ] && { cp "$UNITS/sitelog.service" "$old"; had_old=1; }
install -d -o root -g root -m 755 "$BASE/update"
install -d -m 700 "$DATA"
chown -hR sitelog:sitelog "$DATA"
chown root:root "$BASE/secretary.env"
chmod 600 "$BASE/secretary.env"
install -m 644 "$HERE/sitelog.service" "$HERE/sitelog-update.service" "$HERE/sitelog-update.path" "$UNITS/"
rm -f "$DATA/started" "$DATA/update-request"
systemctl daemon-reload
systemctl enable sitelog >/dev/null 2>&1
systemctl enable --now sitelog-update.path >/dev/null 2>&1
systemctl restart sitelog

for _ in $(seq 30); do [ -e "$DATA/started" ] && break; sleep 2; done
sleep 10
if [ -e "$DATA/started" ] && systemctl is-active --quiet sitelog; then
  rm -f "$old"
  say "Done. The bot is running as the sitelog user. Send it /update to check that updating works."
  exit 0
fi

journalctl -u sitelog -n 20 --no-pager || true
systemctl disable --now sitelog-update.path >/dev/null 2>&1 || true
if [ "$had_old" = 1 ]; then
  cp "$old" "$UNITS/sitelog.service"
  rm -f "$old" "$UNITS/sitelog-update.service" "$UNITS/sitelog-update.path"
  chown -hR root:root "$DATA"
  systemctl daemon-reload
  systemctl restart sitelog
  die "the bot didn't come up, so I've put it back as it was. The log above says why."
fi
die "the bot didn't come up. The log above says why."
