# JWGS Secretary (Telegram)

A Telegram front door to the CRM. It signs in as the owner, so everything it
does lands in the same Supabase project the app uses, under the same row-level
security. It runs on the VPS as a systemd service; nothing here is deployed by
the GitHub workflows.

## What it does

| Say or send | What happens |
| --- | --- |
| `log 3 hours at Hazel's - hedge` | Adds a visit priced from the client's rate and closes that day's booked job. Undo button. |
| `£42 bark for Hazel`, or a receipt photo with that caption | Adds materials to today's unbilled visit, or a materials-only visit, as the voice assistant does. Undo button. |
| `note for Hazel: wants the laurel cut back` | Adds a garden note. |
| A photo (client name in the caption, or pick from today's jobs) | Saved to the client's job photos. |
| `invoice Hazel` / `invoice Hazel for last month` | Previews, then builds a draft through `create-invoice`. Sending stays in the app. |
| `Tom paid £120` | Previews, then records it through `invoice-payments`. |
| `book Hazel Tuesday 9am for 3 hours` | Checks for clashes and weather, then adds the job. Undo button. |
| `remind me at 8 tomorrow to call Hazel` | Local reminder. |
| Voice note | Transcribed with Gemini's light models (or Groq), then handled as text. |
| Anything else | Sent to the Team room through the `team` function, so the Secretary replies with the app's tools; its cards become messages and buttons. |

On its own it also forwards new unread Team messages, sends a morning briefing
(jobs, weather warnings, unbilled and overdue totals) and an evening check
(booked jobs with no hours get a Log button, plus tomorrow with weather), and
warns if it can no longer sign in to the CRM.

Commands: `/today` `/tomorrow` `/week` `/unbilled` `/owed` `/invoice` `/reminders` `/whoami`.

Only Telegram accounts in `ALLOWED_USER_IDS` are answered, and only in a
private chat.

## Install on the VPS

```sh
mkdir -p /opt/sitelog && cd /opt/sitelog
python3 -m venv venv
venv/bin/pip install -r requirements.txt
cp secretary.env.example secretary.env && chmod 600 secretary.env   # then fill it in
cp sitelog.service /etc/systemd/system/
systemctl daemon-reload && systemctl enable --now sitelog
journalctl -u sitelog -n 20 --no-pager
```

Sign-in uses `CRM_PASSWORD` if the account has one. Otherwise set
`SUPABASE_SERVICE_ROLE_KEY`: it is used only to mint a session for
`CRM_EMAIL`; every read and write after that is made as that user.

## Tests

`python test_secretary.py` runs every feature against a stand-in Supabase,
Telegram and weather service. It makes no network calls.

Weather comes from postcodes.io and Open-Meteo (free, no keys), using the
postcode in the client's address, or `HOME_POSTCODE`.
