#!/usr/bin/env bash
# Invoice links on your own web address, e.g.
#   https://invoice.jw-gardenservices.co.uk/j0eYsfy7QqojfH2x44zkZ3ZG
# This server answers on that address (Caddy, free HTTPS) and fetches the
# invoice page, its PDF and its preview picture from Supabase. Only
# well-formed invoice links are passed on; anything else on that address goes
# to your website.
#
# First add a DNS record where your domain is managed:
#   type A,  name: invoice,  value: this server's IP address
# Then run:  sudo bash /opt/formandfoliage/telegram-bot/setup-invoice-link.sh
#   (or give a different address: ... setup-invoice-link.sh pay.example.co.uk)
set -euo pipefail

say() { printf '\n== %s\n' "$*"; }
die() { printf '\nStopped: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || die "run it with sudo."
HOST="${1:-invoice.jw-gardenservices.co.uk}"
[[ "$HOST" =~ ^[a-z0-9.-]+\.[a-z]{2,}$ ]] || die "that doesn't look like a web address: $HOST"
SITE_HOME="https://${HOST#*.}"

ENV=/opt/sitelog/secretary.env
SUPA=$(grep -E '^SUPABASE_URL=' "$ENV" 2>/dev/null | head -1 | cut -d= -f2- | tr -d '"'"'"' ' || true)
[[ "$SUPA" =~ ^https://[a-z0-9]+\.supabase\.co/?$ ]] || die "couldn't read SUPABASE_URL from $ENV."
SUPA="${SUPA%/}"
SUPA_HOST="${SUPA#https://}"

command -v caddy >/dev/null || { apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq caddy >/dev/null; }

# --- the DNS record must point here, or HTTPS can't be set up ---------------
say "Checking $HOST points to this server"
IP=$(curl -4 -fsS --max-time 10 https://api.ipify.org 2>/dev/null || true)
SEEN=$(getent ahostsv4 "$HOST" | awk '{print $1; exit}' || true)
[ -n "$SEEN" ] || die "$HOST doesn't exist yet. Add the DNS record (type A, name: ${HOST%%.*}, value: $IP), wait a few minutes, and run this again."
[ "$SEEN" = "$IP" ] || die "$HOST points to $SEEN, not this server ($IP). Change the DNS record's value to $IP, wait a few minutes, and run this again."

# --- Caddy: invoice links through to Supabase, everything else to the website --
say "Setting up https://$HOST"
CADDYFILE=/etc/caddy/Caddyfile
SITE=/etc/caddy/formandfoliage-invoices.caddy
MARK="# formandfoliage-invoices"
CSP="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
cat > "$SITE" <<EOF
$MARK
$HOST {
	# The picture shown above the link in WhatsApp.
	@card path /card.png
	handle @card {
		rewrite * /functions/v1/invoice-view?og=1
		reverse_proxy $SUPA {
			header_up Host $SUPA_HOST
		}
	}
	# The PDF.
	@pdf path_regexp pdf ^/([A-Za-z0-9_-]{20,64})/pdf/?$
	handle @pdf {
		rewrite * /functions/v1/invoice-view?t={re.pdf.1}&pdf=1
		reverse_proxy $SUPA {
			header_up Host $SUPA_HOST
		}
	}
	# The invoice page. Supabase serves pages as plain text, so the type is set here.
	@invoice path_regexp token ^/([A-Za-z0-9_-]{20,64})/?$
	handle @invoice {
		rewrite * /functions/v1/invoice-view?t={re.token.1}
		reverse_proxy $SUPA {
			header_up Host $SUPA_HOST
			header_up X-Invoice-Page 1
			header_down Content-Type "text/html; charset=utf-8"
			header_down Content-Security-Policy "$CSP"
			header_down X-Content-Type-Options nosniff
		}
	}
	handle {
		redir $SITE_HOME 302
	}
}
EOF
chmod 644 "$SITE"
[ -f "$CADDYFILE" ] && cp -p "$CADDYFILE" "$CADDYFILE.before-invoices"
touch "$CADDYFILE"
grep -q "import $SITE" "$CADDYFILE" || printf '\n%s\nimport %s\n' "$MARK" "$SITE" >> "$CADDYFILE"
if ! caddy validate --config "$CADDYFILE" --adapter caddyfile >/tmp/caddy-check.log 2>&1; then
  [ -f "$CADDYFILE.before-invoices" ] && cp -p "$CADDYFILE.before-invoices" "$CADDYFILE"
  tail -5 /tmp/caddy-check.log >&2
  die "the web server settings didn't check out, so they were put back as they were. Send Claude a screenshot."
fi
if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
  ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null
fi
systemctl enable caddy >/dev/null 2>&1 || true
if systemctl is-active --quiet caddy; then systemctl reload caddy; else systemctl restart caddy; fi

# --- check: a made-up link must give the "not working" message from Supabase --
say "Checking (the HTTPS certificate can take a minute the first time)"
ok=""
for _ in $(seq 1 30); do
  body=$(curl -fsS --max-time 20 "https://$HOST/aaaaaaaaaaaaaaaaaaaaaaaa" 2>/dev/null || curl -sS --max-time 20 "https://$HOST/aaaaaaaaaaaaaaaaaaaaaaaa" 2>/dev/null || true)
  if printf '%s' "$body" | grep -q "invoice link isn't working"; then ok=1; break; fi
  sleep 5
done
[ -n "$ok" ] || die "https://$HOST isn't answering yet. Check with: journalctl -u caddy -n 30"
curl -fsS --max-time 20 -o /dev/null -w '%{content_type}' "https://$HOST/card.png" 2>/dev/null | grep -q image/png \
  || echo "(The link preview picture isn't showing yet. It appears once the latest version is released.)"

cat <<EOF

✓ Invoice links work on https://$HOST

Last step, in Supabase: Project → Edge Functions → Secrets → Add new secret

  INVOICE_LINK_BASE   https://$HOST

From then on, invoices you send by WhatsApp (and the chase buttons) use the new
address and open a page with the amount, bank details and the PDF. Links
you've already sent keep working. It's safe to run this again any time.
EOF
