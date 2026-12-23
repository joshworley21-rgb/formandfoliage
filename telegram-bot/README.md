# JWGS Secretary (Telegram)

A Telegram front door to the CRM. It signs in as the owner, so everything it
does lands in the same Supabase project the app uses, under the same row-level
security. It runs on the VPS as a systemd service; nothing here is deployed by
the GitHub workflows.

## What it does

| Say or send                                                     | What happens                                                                                                                             |
| --------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| `log 3 hours at Hazel's - hedge`                                | Adds a visit priced from the client's rate and closes that day's booked job. Undo button.                                                |
| `£42 bark for Hazel`, or a receipt photo with that caption      | Adds materials to today's unbilled visit, or a materials-only visit, as the voice assistant does. Undo button.                           |
| `note for Hazel: wants the laurel cut back`                     | Adds a garden note.                                                                                                                      |
| A photo (client name in the caption, or pick from today's jobs) | Saved to the client's job photos.                                                                                                        |
| `invoice Hazel` / `invoice Hazel for last month`                | Previews, then builds a draft through `create-invoice`. Sending stays in the app.                                                        |
| `Tom paid £120`                                                 | Previews, then records it through `invoice-payments`.                                                                                    |
| `book Hazel Tuesday 9am for 3 hours`                            | Checks for clashes and weather, then adds the job. Undo button.                                                                          |
| `move Hazel to Friday at 10`, `Hazel cancelled`                 | Moves or cancels her next job (just that visit), after a preview. Undo button.                                                           |
| `remind me at 8 tomorrow to call Hazel`                         | Local reminder.                                                                                                                          |
| Voice note                                                      | Transcribed with Gemini's light models (or Groq), then handled as text.                                                                  |
| Anything else                                                   | Sent to the Team room through the `team` function, so the Secretary replies with the app's tools; its cards become messages and buttons. |

On its own it also:

- forwards new unread Team messages
- sends a morning briefing: jobs, weather warnings, unbilled and overdue totals
- sends an evening check: booked jobs with no hours get a Log button, then
  tomorrow with weather, and any wet job gets buttons for the next dry, free days
- sends a Friday summary with an Invoice button per unbilled client
- drafts a polite reminder for invoices a week overdue, with a button that opens
  the client's WhatsApp chat with it filled in (weekly until paid)
- warns if it can no longer sign in to the CRM
- messages you when something breaks in the background (the same error at most every 6 hours)
- lists what it couldn't do for you each Friday; `/misses` shows it any time
- each night re-reads messages it once got wrong (`replay.json`) and tells you if one goes wrong again; `/selftest` runs it now
- warns once a day if the server's disk is over 85% full (`DISK_WARN_PERCENT`), with commands to free space; `/disk` shows it any time

### Assistant features

| Say                                                                                        | What happens                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| ------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `remember I don't work Wednesdays`, `Hazel likes mornings`, `I start at 8`                 | Saved to the CRM (Settings → Working week, and the client's preferred start time), so the app, the team and the bot share them; until the database migration has run they are kept in the bot's memory, and move across by themselves afterwards. Days off are skipped when suggesting days and warned about when booking or moving; a client's time and your start time are used when a booking gives none. Anything else is simply remembered and shared with the team. `/memory` lists it all with Forget buttons; `forget …` removes one. |
| `goal: fill January`, `get 5 new hedge clients`, `take £2k this month`, `chase all unpaid` | Measured goals: days booked, new clients, takings, money overdue. Any other goal is kept as words. Progress comes in Monday's briefing and Friday's summary; `/goals` has Done and Drop.                                                                                                                                                                                                                                                                                                                                                      |
| `what did you do today?` or `/done`                                                        | Everything the bot changed today, each with Undo where it can be undone.                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| `call yourself Mia`                                                                        | The Team room speaks as Mia in Telegram; teammates' own threads keep their names. `use the team names` turns it off.                                                                                                                                                                                                                                                                                                                                                                                                                          |

Each morning it also raises garden notes coming due (Book…, Done, Later), and
on Mondays regular clients who have gone quiet compared with their usual gap
(Book… offers the next free working days at their usual time).

Loose phrasings (`Hazel 3 hours`, `put Hazel down for 2`, `£120 from Tom`,
`bill Hazel`) only act when they clearly name a client; anything else goes to
the team.

Commands: `/today` `/tomorrow` `/week` `/unbilled` `/owed` `/invoice` `/reminders` `/memory` `/goals` `/done` `/disk` `/misses` `/selftest` `/update` `/whoami`.

Only Telegram accounts in `ALLOWED_USER_IDS` are answered, and only in a
private chat.

## Install on the VPS

The bot runs from a checkout of this repo (only this folder), so it can update
itself. Settings and state stay in `/opt/sitelog`.

```sh
git clone --depth 1 --filter=blob:none --sparse https://github.com/joshworley21-rgb/formandfoliage /opt/formandfoliage
git -C /opt/formandfoliage sparse-checkout set telegram-bot
python3 -m venv /opt/sitelog/venv
/opt/sitelog/venv/bin/pip install -r /opt/formandfoliage/telegram-bot/requirements.txt
cp /opt/formandfoliage/telegram-bot/secretary.env.example /opt/sitelog/secretary.env
chmod 600 /opt/sitelog/secretary.env        # then fill it in
bash /opt/formandfoliage/telegram-bot/secure-bot.sh   # makes its user and starts it
journalctl -u sitelog -n 20 --no-pager
```

Sign-in uses `CRM_PASSWORD` if the account has one. Otherwise set
`SUPABASE_SERVICE_ROLE_KEY`: it is used only to mint a session for
`CRM_EMAIL`; every read and write after that is made as that user.

### Already installed and running as root?

Run this once. It moves the bot to its own `sitelog` user, which can only write
to its data folder, and puts everything back if the bot doesn't come up:

```sh
sudo bash /opt/formandfoliage/telegram-bot/secure-bot.sh
```

## Updating

Send `/update` to the bot, or run `bash /opt/formandfoliage/telegram-bot/update.sh`.
Either way it fetches `main`, runs the tests on the new version on its own
(without the bot's keys, and with any new packages in a separate folder), and
only switches and restarts if they pass. After `secure-bot.sh`, a version that
passes but then won't stay running is swapped back for the last one, and isn't
tried again until there's a newer one (`FORCE=1` tries it anyway).

## If the connection drops

Enquiries, reminders and the daily messages are only marked as sent once they
have been, and go when the signal returns. Everything the bot adds to the CRM
has an id made before it's sent, so trying again never saves it twice, and a
button that failed can be tapped again.

## The bot's own backup

Its notes, goals and history (`state.db`) are copied each night to
`secretary_data/backups`, and once a week into the chat in case the server is
lost (`BACKUP_TO_CHAT=off` stops that). To restore one: stop the bot, save it as
`/opt/sitelog/secretary_data/state.db`, `chown sitelog:` it, and start the bot.

## The files

- `jwgs_secretary.py`: the bot itself, its buttons and its daily messages
- `crm.py`: signing in to, reading and saving to the CRM, and the weather
- `wording.py`: what messages mean; new phrasings go here

## Tests

`python test_secretary.py` runs every feature against a stand-in Supabase,
Telegram and weather service. It makes no network calls.

Weather comes from postcodes.io and Open-Meteo (free, no keys), using the
postcode in the client's address, or `HOME_POSTCODE`.
