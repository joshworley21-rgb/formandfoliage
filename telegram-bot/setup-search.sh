#!/usr/bin/env bash
# Web search for the team, on this server, free: SearXNG (an open-source search
# engine that asks Google, Bing, DuckDuckGo and others) in Docker, behind Caddy
# with a free HTTPS address made from the server's IP (sslip.io). Only requests
# carrying the secret key get through.
#
# Run once:  sudo bash /opt/formandfoliage/telegram-bot/setup-search.sh
# Safe to run again: it keeps the same key and address.
set -euo pipefail

say() { printf '\n== %s\n' "$*"; }
die() { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run it with sudo."
command -v apt-get >/dev/null || die "this script is for Ubuntu or Debian."

DIR=/opt/searxng
mkdir -p "$DIR"
chmod 755 "$DIR"

# --- room for it ----------------------------------------------------------
avail_mb=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
swap_mb=$(awk '/SwapTotal/ {print int($2/1024)}' /proc/meminfo)
say "Memory free: ${avail_mb}MB, swap: ${swap_mb}MB"
if [ "$avail_mb" -lt 350 ] && [ "$swap_mb" -lt 512 ]; then
  say "Adding 1GB of swap so search fits beside the bot"
  if [ ! -f /swapfile ]; then
    fallocate -l 1G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=1024
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
  fi
  swapon /swapfile 2>/dev/null || true
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
avail_mb=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
swap_mb=$(awk '/SwapTotal/ {print int($2/1024)}' /proc/meminfo)
[ $((avail_mb + swap_mb)) -ge 350 ] || die "not enough memory (${avail_mb}MB free). Nothing was changed."

# --- Docker and Caddy -----------------------------------------------------
say "Installing Docker and Caddy (if needed)"
export DEBIAN_FRONTEND=noninteractive
need=()
command -v docker >/dev/null || need+=(docker.io)
command -v caddy >/dev/null || need+=(caddy)
command -v curl >/dev/null || need+=(curl)
command -v openssl >/dev/null || need+=(openssl)
if [ ${#need[@]} -gt 0 ]; then
  apt-get update -qq
  apt-get install -y -qq "${need[@]}" >/dev/null
fi
systemctl enable --now docker >/dev/null 2>&1 || true

# --- key and address --------------------------------------------------------
[ -s "$DIR/key" ] || openssl rand -hex 24 > "$DIR/key"
chmod 600 "$DIR/key"
KEY=$(cat "$DIR/key")

IP=$(curl -4 -fsS --max-time 10 https://api.ipify.org 2>/dev/null || true)
[ -n "$IP" ] || IP=$(ip -4 route get 1.1.1.1 | awk '{for (i=1;i<=NF;i++) if ($i=="src") print $(i+1)}')
[[ "$IP" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "couldn't work out this server's public IP."
HOST="${IP//./-}.sslip.io"
say "Address: https://$HOST"

# --- SearXNG ------------------------------------------------------------------
say "Setting up SearXNG"
if [ ! -s "$DIR/settings.yml" ]; then
  cat > "$DIR/settings.yml" <<EOF
use_default_settings: true
general:
  instance_name: "Form and Foliage search"
server:
  secret_key: "$(openssl rand -hex 32)"
  limiter: false
  image_proxy: false
  base_url: "https://$HOST/"
search:
  safe_search: 1
  default_lang: "en-GB"
  formats:
    - html
    - json
EOF
fi
chmod 644 "$DIR/settings.yml"
docker pull -q searxng/searxng:latest >/dev/null
docker rm -f searxng >/dev/null 2>&1 || true
# Only reachable from this server (127.0.0.1); Caddy is the way in.
docker run -d --name searxng --restart unless-stopped \
  --memory 320m --memory-swap 640m \
  -p 127.0.0.1:8888:8080 \
  -v "$DIR/settings.yml:/etc/searxng/settings.yml:ro" \
  searxng/searxng:latest >/dev/null

# --- Caddy: HTTPS, and only with the key -----------------------------------------
say "Setting up HTTPS"
CADDYFILE=/etc/caddy/Caddyfile
SITE=/etc/caddy/formandfoliage-search.caddy
MARK="# formandfoliage-search"
# Search lives in its own file. An existing Caddyfile (another site on this
# server) is kept as it is, with one import line added; the whole config is
# checked before Caddy reloads, and put back if the check fails.
cat > "$SITE" <<EOF
$MARK
$HOST {
	@key header X-Search-Key $KEY
	handle @key {
		reverse_proxy 127.0.0.1:8888
	}
	respond 404
}
EOF
chmod 640 "$SITE"
chown root:caddy "$SITE" 2>/dev/null || true
if [ -s "$CADDYFILE" ] && grep -qv '^\s*\(#.*\)\?$' "$CADDYFILE" && ! grep -q "Caddy's default\|The Caddyfile is an easy way" "$CADDYFILE"; then
  # Someone's own sites: keep them, add ours.
  cp -p "$CADDYFILE" "$CADDYFILE.before-search"
  grep -q "import $SITE" "$CADDYFILE" || printf '\n%s\nimport %s\n' "$MARK" "$SITE" >> "$CADDYFILE"
else
  # Fresh install (or only the example page): ours is the whole config.
  if [ -s "$CADDYFILE" ]; then cp -p "$CADDYFILE" "$CADDYFILE.before-search"; fi
  printf '%s\nimport %s\n' "$MARK" "$SITE" > "$CADDYFILE"
fi
if ! caddy validate --config "$CADDYFILE" --adapter caddyfile >/tmp/caddy-check.log 2>&1; then
  if [ -f "$CADDYFILE.before-search" ]; then cp -p "$CADDYFILE.before-search" "$CADDYFILE"; fi
  tail -5 /tmp/caddy-check.log >&2
  die "the web server settings didn't check out, so they were put back as they were. Send Claude a screenshot."
fi
systemctl enable caddy >/dev/null 2>&1 || true
if systemctl is-active --quiet caddy; then systemctl reload caddy; else systemctl restart caddy; fi

if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
  ufw allow 80/tcp >/dev/null
  ufw allow 443/tcp >/dev/null
fi

# --- check it works ----------------------------------------------------------------
say "Checking (the first HTTPS certificate can take a minute)"
ok=""
for _ in $(seq 1 30); do
  if curl -fsS --max-time 20 -H "X-Search-Key: $KEY" \
      "https://$HOST/search?q=lawn+scarifying&format=json" 2>/dev/null | grep -q '"results"'; then
    ok=1
    break
  fi
  sleep 5
done
[ -n "$ok" ] || die "search didn't answer yet. Check with: docker logs searxng --tail 30 ; journalctl -u caddy -n 30"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 "https://$HOST/search?q=test&format=json")
[ "$code" = 404 ] || die "search answered without the key (HTTP $code). It's running, but tell Claude before using it."

cat <<EOF

✓ Search is working, and locked to the key.

Add these two in Supabase: Project → Edge Functions → Secrets → Add new secret

  SEARCH_URL   https://$HOST
  SEARCH_KEY   $KEY

Then the team can search the web (in Telegram and the app). Nothing else to do.
EOF
