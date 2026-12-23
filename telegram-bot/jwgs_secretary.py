"""
JWGS Secretary: a Telegram front door to the JW Garden Services CRM
(Form & Foliage).

Everything lands in the CRM, signed in as you, so the app and Telegram show
the same clients, visits, notes, photos and Team messages.

  - Hours  "log 3 hours at Hazel's" adds a visit to the client (priced from
           their rate), closes that day's booked job, with an Undo button.
  - Notes  "note for Hazel: wants the laurel cut back" adds a garden note.
  - Photos sent here are filed on the client's job for that day.
  - Voice  notes are transcribed (if GROQ_API_KEY is set) and handled as text.
  - Any wording  messages the parsers don't recognise (typos, odd phrasing,
           several jobs at once) are reworded into the commands here by the
           bot-route function (free Gemini), then run with the usual
           confirmations and Undo. Figures questions ("what did I earn in
           November?") are answered from the CRM, not by the AI.
  - Learns when it guessed, it shows what it read with Do it / Not that. Do it
           (or saying it the usual way after Not that) teaches it the wording,
           which then runs straight away next time.
  - Quotes "quote Hazel for 20m2 turf and a day's labour" drafts a quote priced
           from her rate (no prices invented), saved as a draft for the app.
  - Receipts a photo with no caption is read for a total; you pick the client.
  - Monthly on the 1st (MONTHLY_SUMMARY_TIME, default 08:00, "off"): last month's
           money against the month before and a year ago, and the tax to put
           aside (TAX_RESERVE_PERCENT, default 26). Also /month.
  - Send   after a draft is made (or "send Hazel's invoice"): check the PDF,
           email it, or send it on WhatsApp with its link. The server draws the
           PDF as the app does, logo included (the app keeps a copy in storage).
  - Due    regulars past their usual gap with nothing booked, each morning.
  - Quotes a week with no answer: a WhatsApp nudge and Yes/No; a yes with
           nothing booked offers free days. Also /quotes.
  - Rates  in January (and /rates): clients below your newest clients' rate,
           with a gentle rise, a message to send and a button to set it.
  - Checks invoice previews flag double logging, cheap days and booked jobs with
           no visit; logging a second visit the same day is flagged too.
  - Chat   anything else goes to your Secretary team (the app's Team room), so
           it uses the same tools, notes and free Gemini key as the app.
  - Cards  the team's drafts (replies, quote nudges, posts) arrive as messages
           to copy; "log work" cards get a Log it button.
  - Push   new updates from the team (enquiries, emails, urgent things) are
           forwarded, and a morning briefing of the day's jobs is sent.
  - Reminders  "remind me at 8 tomorrow to call Hazel".
  - Money    "Tom paid £120" records a payment on his invoice, after you confirm.
           "£42 bark for Hazel" (typed, or as a receipt photo's caption) adds
           materials to her visit today.
  - Diary    "book Hazel Tuesday 9am for 3 hours" checks for clashes and books it;
           "move Hazel to Friday" and "Hazel cancelled" change it, with Undo.
  - Friday   a summary of the week, with an Invoice button per unbilled client.
  - Chasers  invoices a week overdue get a polite reminder drafted, with a
           WhatsApp button that opens the client's chat with it filled in.
  - /update  pulls the latest version from GitHub, tests it, then restarts.
  - Evening  at 6pm, jobs with no hours logged get a Log it button, and
           tomorrow's jobs come with rain, frost and wind warnings.
  - Health   if the CRM can't be reached you get told, rather than silence.
  - Invoices "invoice Hazel" builds a draft from her unbilled visits, after you
           confirm, to check and send from the app. Nothing is emailed.

Environment (put these in /opt/sitelog/secretary.env, chmod 600):
  TELEGRAM_BOT_TOKEN      from @BotFather
  ALLOWED_USER_IDS        your Telegram id (send /whoami); required
  SUPABASE_URL            https://<project>.supabase.co
  SUPABASE_ANON_KEY       the publishable key from the app's .env
  CRM_EMAIL               the email you sign in to the app with
  and one way to sign in:
  CRM_PASSWORD            if your account has a password, or
  SUPABASE_SERVICE_ROLE_KEY  to sign in as CRM_EMAIL without a password
                          (Google sign-in accounts). Keep this file private.
  GEMINI_API_KEY          optional: transcribe voice notes (the same key the app uses)
  GROQ_API_KEY            optional: use Groq for voice notes instead
  BRIEFING_TIME           optional: morning briefing time, default 07:00 ("off" to disable)
  END_OF_DAY_TIME         optional: evening check time, default 18:00 ("off" to disable)
  WEEKLY_SUMMARY_TIME     optional: Friday summary time, default 17:00 ("off" to disable)
  CHASE_AFTER_DAYS        optional: draft a reminder once an invoice is this late, default 7 ("off")
  HOME_POSTCODE           optional: weather for clients with no postcode in their address
  DATA_DIR                optional: where the bot keeps its small state, default ./secretary_data
"""

import asyncio
import base64
import contextvars
import functools
import html
import difflib
import json
import logging
import math
import os
import re
import secrets
import shutil
import sqlite3
import subprocess
import time
import uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import quote
from zoneinfo import ZoneInfo

import httpx
from telegram import InlineKeyboardButton, InlineKeyboardMarkup, Update
from telegram.constants import ChatAction, ChatType
from telegram.ext import (
    Application,
    CallbackQueryHandler,
    CommandHandler,
    MessageHandler,
    filters,
)
from telegram.error import BadRequest, NetworkError, RetryAfter, TelegramError

TZ = ZoneInfo("Europe/London")
log = logging.getLogger("jwgs")


def env(name, default=None, required=False):
    value = os.environ.get(name, default)
    if required and not value:
        raise SystemExit(f"Missing setting: {name}")
    return value


# ======================================================================
# Supabase, signed in as the owner
# ======================================================================

class CrmError(Exception):
    """A problem worth showing to the owner in plain words."""


# ---- dropped connections ----
#
# A connection can drop after the CRM has saved something but before it says so.
# Everything the bot creates therefore carries an id made here, and is saved with
# "ignore it if that id is already there", so asking twice never saves twice.

RETRY_WAITS = (1, 3)  # seconds before each further try


class Press:
    """One tap of a button: the ids it makes, and whether it has changed anything yet.
    A second tap of the same button makes the same ids, so it can't double up."""

    def __init__(self, key):
        self.key, self.made, self.changed = key, 0, False


PRESS = contextvars.ContextVar("press", default=None)


def new_id():
    press = PRESS.get()
    if not press:
        return str(uuid.uuid4())
    press.made += 1
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"jwgs:{press.key}:{press.made}"))


def note_change():
    press = PRESS.get()
    if press:
        press.changed = True


def is_blip(e):
    """A dropped connection or a busy server: worth another try, unlike a refusal."""
    return (isinstance(e, (httpx.TransportError, RetryAfter))
            or isinstance(e, NetworkError) and not isinstance(e, BadRequest))


def plain_error(e):
    if isinstance(e, CrmError):
        return str(e)
    if is_blip(e):
        return "the connection dropped"
    return f"something went wrong ({type(e).__name__})"


class SteadyBot:
    """The bot, for messages it sends on its own: tries again through a short drop,
    and counts what got through, so a job that sent nothing can be run again."""

    def __init__(self, bot):
        self._bot, self.sent = bot, 0

    def __getattr__(self, name):
        return getattr(self._bot, name)

    async def send_message(self, *args, **kwargs):
        for wait in (*RETRY_WAITS, None):
            try:
                result = await self._bot.send_message(*args, **kwargs)
                self.sent += 1
                return result
            except TelegramError as e:
                if wait is None or not is_blip(e):
                    raise
                await asyncio.sleep(wait)


class SteadyContext:
    def __init__(self, context):
        self._context, self.bot = context, SteadyBot(context.bot)

    def __getattr__(self, name):
        return getattr(self._context, name)


def scheduled(mark, what):
    """For the once-a-day (or week, or month) messages. Each marks itself done before
    it starts; if the connection is down and nothing got through, the mark comes off
    so the next minute tries again. If its time passes first, he's told it was missed."""
    def wrap(tick):
        @functools.wraps(tick)
        async def run(self, context):
            before = self.state.kv(mark) or ""
            late = f"late:{mark}"
            steady = SteadyContext(context)
            try:
                await tick(self, steady)
            except Exception as e:
                if is_blip(e) and not steady.bot.sent:
                    log.warning("%s didn't go, will try again: %r", what, e)
                    self.state.kv(mark, before)
                    self.state.kv(late, datetime.now(TZ).date().isoformat())
                elif is_blip(e):  # no exc_info: a plain blip isn't passed on to him, and this should be
                    log.error("%s stopped part-way when the connection dropped (%s)", what, type(e).__name__)
                else:
                    log.exception("%s failed", what)
                return
            if (self.state.kv(mark) or "") == before or not self.state.kv(late):
                return
            missed_on, chat = self.state.kv(late), self.owner_chat()
            if not steady.bot.sent and chat and missed_on == datetime.now(TZ).date().isoformat():
                await steady.bot.send_message(
                    chat, f"⚠️ {what} didn't go out today: I couldn't get a connection in time.")
            self.state.kv(late, "")
        return run
    return wrap


class Supabase:
    def __init__(self, url, anon_key, email, password=None, service_key=None, state_dir=Path(".")):
        self.url = url.rstrip("/")
        self.anon = anon_key
        self.email = email
        self.password = password
        self.service_key = service_key
        self.session_file = state_dir / "session.json"
        self.session = None
        self.http = httpx.AsyncClient(timeout=httpx.Timeout(60, connect=15))
        self._lock = asyncio.Lock()
        if self.session_file.exists():
            try:
                self.session = json.loads(self.session_file.read_text())
            except ValueError:
                self.session = None

    # ---- auth ----

    def _save(self, data):
        self.session = {
            "access_token": data["access_token"],
            "refresh_token": data["refresh_token"],
            "expires_at": data.get("expires_at") or int(time.time()) + int(data.get("expires_in", 3600)),
            "user_id": data["user"]["id"],
        }
        self.session_file.write_text(json.dumps(self.session))
        os.chmod(self.session_file, 0o600)

    async def _auth_post(self, path, body, key=None):
        key = key or self.anon
        r = await self.http.post(
            f"{self.url}/auth/v1/{path}", json=body,
            headers={"apikey": key, "Authorization": f"Bearer {key}"},
        )
        if r.status_code >= 400:
            raise CrmError(f"Sign-in failed ({r.status_code}): {r.text[:200]}")
        return r.json()

    async def _sign_in(self):
        if self.session and self.session.get("refresh_token"):
            try:
                self._save(await self._auth_post("token?grant_type=refresh_token",
                                                 {"refresh_token": self.session["refresh_token"]}))
                return
            except CrmError as e:
                log.info("Refresh failed, signing in again: %s", e)
        if self.password:
            self._save(await self._auth_post("token?grant_type=password",
                                             {"email": self.email, "password": self.password}))
            return
        if self.service_key:
            # Mint a sign-in link for the owner without sending any email, then use it.
            link = await self._auth_post("admin/generate_link",
                                         {"type": "magiclink", "email": self.email}, key=self.service_key)
            hashed = link.get("hashed_token") or (link.get("properties") or {}).get("hashed_token")
            if not hashed:
                raise CrmError("Couldn't create a sign-in link for CRM_EMAIL.")
            last = None
            for kind in ("magiclink", "email"):
                try:
                    self._save(await self._auth_post("verify", {"type": kind, "token_hash": hashed}))
                    return
                except CrmError as e:
                    last = e
            raise last
        raise CrmError("Set CRM_PASSWORD or SUPABASE_SERVICE_ROLE_KEY so I can sign in.")

    async def token(self):
        async with self._lock:
            if not self.session or self.session["expires_at"] - time.time() < 120:
                await self._sign_in()
            return self.session["access_token"]

    @property
    def user_id(self):
        return self.session["user_id"] if self.session else None

    async def _headers(self, extra=None):
        h = {"apikey": self.anon, "Authorization": f"Bearer {await self.token()}"}
        h.update(extra or {})
        return h

    # ---- data ----

    async def rest(self, method, table, params=None, body=None, prefer=None, again=None):
        """again: safe to repeat if the connection drops. Reading, changing a row to given
        values and deleting all are; adding is only through create()."""
        waits = RETRY_WAITS if (method != "POST" if again is None else again) else ()
        for wait in (*waits, None):
            try:
                r = await self._rest_once(method, table, params, body, prefer)
                if r.status_code == 401:
                    self.session["expires_at"] = 0  # force a fresh sign-in, then retry once
                    r = await self._rest_once(method, table, params, body, prefer)
                break
            except httpx.TransportError:
                if wait is None:
                    raise
                await asyncio.sleep(wait)
        if r.status_code >= 400:
            raise CrmError(f"The CRM said no ({r.status_code}): {r.text[:300]}")
        if method != "GET":
            note_change()
        return r.json() if r.content else None

    async def _rest_once(self, method, table, params, body, prefer):
        r = await self.http.request(method, f"{self.url}/rest/v1/{table}", params=params, json=body,
                                    headers=await self._headers({"Prefer": prefer} if prefer else None))
        if r.status_code in (502, 503, 504):  # busy, not a refusal
            raise httpx.RemoteProtocolError(f"The CRM is busy ({r.status_code})", request=r.request)
        return r

    async def create(self, table, body):
        """Add a row (or rows) that carry their own id. Safe to repeat."""
        assert all(row.get("id") for row in (body if isinstance(body, list) else [body]))
        await self.rest("POST", table, body=body, prefer="resolution=ignore-duplicates,return=minimal", again=True)

    async def select(self, table, params):
        return await self.rest("GET", table, params=params) or []

    async def fn(self, name, body, again=False):
        """again: the function knows a repeated requestId, so asking twice is safe."""
        for wait in (*(RETRY_WAITS[:1] if again else ()), None):
            try:
                r = await self.http.post(f"{self.url}/functions/v1/{name}", json=body,
                                         headers=await self._headers(), timeout=120)
                break
            except httpx.TransportError:
                if wait is None:
                    raise
                await asyncio.sleep(wait)
        try:
            data = r.json()
        except ValueError:
            data = {}
        if r.status_code >= 400 or (isinstance(data, dict) and data.get("error")):
            raise CrmError((data or {}).get("error") or f"{name} failed ({r.status_code})")
        if name in ("create-invoice", "invoice-payments", "send-invoice-email", "team"):
            note_change()
        return data

    async def upload(self, bucket, path, content, content_type):
        r = await self.http.post(f"{self.url}/storage/v1/object/{bucket}/{path}", content=content,
                                 headers=await self._headers({"Content-Type": content_type}))
        if r.status_code >= 400:
            raise CrmError(f"Upload failed ({r.status_code}): {r.text[:200]}")


# ======================================================================
# CRM helpers
# ======================================================================

def utc(dt):
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def day_bounds(d: date):
    start = datetime(d.year, d.month, d.day, tzinfo=TZ)
    return utc(start), utc(start + timedelta(days=1))


def nice_day(value):
    try:
        d = date.fromisoformat(value)
    except (TypeError, ValueError):
        return "today"
    t = datetime.now(TZ).date()
    return "today" if d == t else "yesterday" if d == t - timedelta(days=1) else f"{d:%a %d %b}"


def _jsonable(d):
    return {k: (v.isoformat() if isinstance(v, (date, datetime)) else v) for k, v in d.items()}


def _unjson(d, dates=(), datetimes=()):
    d = dict(d)
    for k in dates:
        if d.get(k):
            d[k] = date.fromisoformat(d[k])
    for k in datetimes:
        if d.get(k):
            d[k] = datetime.fromisoformat(d[k])
    return d


def round_js(x):
    """JavaScript's Math.round(x * 100) / 100, which the app's server uses."""
    return math.floor(x * 100 + 0.5) / 100


def money(x):
    x = float(x or 0)
    return f"-£{-x:,.2f}" if x < -0.004 else f"£{abs(x):,.2f}"


def hours_label(h):
    h = float(h)
    whole = int(h)
    mins = round((h - whole) * 60)
    if mins == 60:
        whole, mins = whole + 1, 0
    if not mins:
        return f"{whole}h"
    return f"{whole}h {mins}m" if whole else f"{mins}m"


def period_label(start, end, today):
    """'this month', 'in November', 'from 3 Nov to 9 Nov' for a reply."""
    if start == today.replace(day=1) and end == today:
        return "this month so far"
    if start.day == 1 and (end + timedelta(days=1)).day == 1 and start.month == end.month:
        return f"in {start:%B %Y}" if start.year != today.year else f"in {start:%B}"
    if start == end:
        return f"on {start:%a %-d %b}"
    if start.year < 2001:
        return f"up to {end:%-d %b %Y}"
    return f"from {start:%-d %b} to {end:%-d %b %Y}"


def poss(name):
    """Hazel Brooks -> Hazel Brooks' ; Tom Hale -> Tom Hale's"""
    return f"{name}'" if name.endswith("s") else f"{name}'s"


def esc(text):
    """Escape text for Telegram's HTML formatting."""
    return html.escape(str(text or ""), quote=False)


PLATFORMS = {"instagram": "Instagram", "facebook": "Facebook", "google": "Google Business",
             "google_business": "Google Business", "nextdoor": "Nextdoor", "tiktok": "TikTok", "x": "X"}


def social_post_html(platform, p, n=1, total=1):
    """One post idea, tidy: what it is, the photo to take, the caption, then the hashtags folded away."""
    count = f" {n} of {total}" if total > 1 else ""
    title = f" · {esc(p.get('title'))}" if p.get("title") else ""
    lines = [f"📣 <b>{esc(platform)} post{count}</b>{title}"]
    if p.get("photoIdea"):
        lines.append(f"📷 <i>{esc(p['photoIdea'])}</i>")
    lines.append("")
    lines.append(esc((p.get("caption") or "").strip()))
    tags = [t if str(t).startswith("#") else f"#{t}" for t in (p.get("hashtags") or []) if str(t).strip()]
    if tags:
        lines.append("")
        lines.append(f"<blockquote expandable>{esc(' '.join(tags))}</blockquote>")
    return "\n".join(lines)


def posts_summary_html(platform, posts):
    """The folded-up version: how many, for where, and their titles."""
    n = len(posts)
    titles = " · ".join(esc(p.get("title") or "Untitled") for p in posts)
    return f"📣 <b>{n} {esc(platform)} post{'s' if n != 1 else ''} ready</b>\n{titles}"


def whatsapp_number(phone):
    """Same as the app: digits, with a UK leading 0 turned into 44."""
    cleaned = "".join(ch for ch in (phone or "") if ch.isdigit() or ch == "+")
    digits = "".join(ch for ch in cleaned if ch.isdigit())
    if len(digits) < 6:
        return None
    if digits.startswith("44"):
        return digits
    if digits.startswith("0") and len(digits) >= 10:
        return "44" + digits[1:]
    return digits


def whatsapp_button(phone, text, label="Open in WhatsApp"):
    num = whatsapp_number(phone)
    if not num:
        return None
    return InlineKeyboardButton(label, url=f"https://wa.me/{num}?text={quote(text)}")


def job_start(job):
    return datetime.fromisoformat(job["starts_at"].replace("Z", "+00:00")).astimezone(TZ)


def ago(delta):
    """'just now', '20 min ago', '3h ago', 'yesterday', '4 days ago'."""
    mins = max(0, int(delta.total_seconds() // 60))
    if mins < 5:
        return "just now"
    if mins < 60:
        return f"{mins} min ago"
    if mins < 24 * 60:
        return f"{mins // 60}h ago"
    days = mins // (24 * 60)
    return "yesterday" if days == 1 else f"{days} days ago"


SEEN_FIELDS = "link_created,link_opened_at,link_last_opened_at,link_open_count,link_pdf_at"


def seen_label(inv, now=None):
    """How far the client got with the invoice link: '👀 seen 2h ago', '📭 not opened yet', or ''."""
    if not inv.get("link_created"):
        return ""
    last = inv.get("link_last_opened_at")
    if not last:
        return "📭 not opened yet"
    when = datetime.fromisoformat(str(last).replace("Z", "+00:00"))
    label = "👀 seen " + ago((now or datetime.now(timezone.utc)) - when)
    if int(inv.get("link_open_count") or 0) > 1:
        label += f", opened {inv['link_open_count']} times"
    return label


def first_name(client):
    return (client.get("greeting_name") or client["name"]).split()[0]


def norm(s):
    s = (s or "").lower().replace("’", "'")
    s = re.sub(r"'s\b", "", s)
    return re.sub(r"[^a-z0-9 ]", "", s).strip()


def _remembered(fn):
    """Keeps the answer as the CRM's last list, so "raise them all" next can
    see who "them" is."""
    async def wrapper(self, *args, **kwargs):
        text = await fn(self, *args, **kwargs)
        if isinstance(text, str):
            self.last_list = (time.time(), text)
        return text
    wrapper.__name__ = fn.__name__
    wrapper.__doc__ = fn.__doc__
    return wrapper


class Crm:
    last_list = (0.0, "")

    def __init__(self, sb: Supabase, state=None):
        self.sb = sb
        self.state = state
        self._clients = []
        self._clients_at = 0

    async def clients(self, fresh=False):
        if fresh or time.time() - self._clients_at > 300:
            self._clients = await self.sb.select("clients", {
                "select": "*",
                "order": "name",
            })
            self._clients_at = time.time()
        return self._clients

    async def client(self, client_id):
        for c in await self.clients():
            if c["id"] == client_id:
                return c
        for c in await self.clients(fresh=True):
            if c["id"] == client_id:
                return c
        return None

    async def find_clients(self, text, strict=False):
        """Best matches for what was typed: 'Hazel's', 'hazel smith', 'Oakwood Rd'.
        strict: only clear name matches, for loose phrasings where a near-miss is more likely chat."""
        want = norm(text)
        if not want:
            return []
        scored = []
        for c in await self.clients():
            name = norm(c["name"])
            addr = norm(c.get("address"))
            words = name.split()
            score = 0
            if name == want:
                score = 100
            elif want in words or (words and words[0] == want):
                score = 80
            elif name.startswith(want) or want in name:
                score = 70
            elif addr and want in addr:
                score = 60
            else:
                close = max([difflib.SequenceMatcher(None, want, w).ratio() for w in words + [name]] or [0])
                if close >= 0.8:
                    score = int(close * 60)
            if score:
                scored.append((score + (5 if c.get("active", True) else 0), c))
        if strict:
            scored = [(sc, c) for sc, c in scored if sc >= 70]
        scored.sort(key=lambda x: -x[0])
        if not scored:
            return []
        top = scored[0][0]
        return [c for s, c in scored if s >= top - 5][:6]

    async def jobs_on(self, d: date):
        a, b = day_bounds(d)
        return await self.sb.select("scheduled_jobs", {
            "select": "id,client_id,starts_at,duration_minutes,status,notes,visit_id",
            "and": f"(starts_at.gte.{a},starts_at.lt.{b})",
            "order": "starts_at",
        })

    @staticmethod
    def amount_for(client, hours):
        rate = float(client.get("hourly_rate") or 0)
        fixed = float(client.get("fixed_price") or 0)
        if client.get("billing_mode") == "hourly":
            return round(rate * hours, 2)
        if fixed > 0:
            return fixed
        return round(rate * hours, 2)

    async def log_visit(self, client, hours, d: date, description=None, amount=None, materials=0.0, materials_note=None):
        """Same as the app's Log it card: a visit priced from the client (or at the price given), closing that day's job."""
        # amount is the work alone; the visit stores work PLUS materials, which is what
        # the app and invoice-lines.ts expect (they take materials back off for the work line).
        amount = self.amount_for(client, hours) if amount is None else round_js(amount)
        materials = round_js(materials or 0)
        visit_id = new_id()
        # Found first: if this can't be read, nothing has been saved yet.
        job = next((j for j in await self.jobs_on(d)
                    if j["client_id"] == client["id"]
                    and (j["status"] == "scheduled" and not j["visit_id"] or j["visit_id"] == visit_id)), None)
        await self.sb.create("visits", {
            "id": visit_id,
            "user_id": self.sb.user_id,
            "client_id": client["id"],
            "visit_date": d.isoformat(),
            "hours": hours,
            "description": (description or "").strip() or None,
            "materials_cost": materials,
            "materials_note": (materials_note or "").strip() or None,
            "amount": round_js(amount + materials),
            "billed": False,
            "missed": False,
        })
        if job:
            try:
                await self.close_job(job["id"], visit_id)
            except (CrmError, httpx.TransportError):
                # The hours are saved, so this mustn't look like a failure: he'd log them again.
                log.warning("Hours saved, but couldn't close the job yet", exc_info=True)
                self.save_to_close(self.to_close() + [[job["id"], visit_id]])
        return visit_id, amount, job["id"] if job else None

    async def close_job(self, job_id, visit_id):
        await self.sb.rest("PATCH", "scheduled_jobs", params={"id": f"eq.{job_id}"},
                           body={"status": "done", "visit_id": visit_id}, prefer="return=minimal")

    # Jobs whose hours are logged but that couldn't be marked done at the time.

    def to_close(self):
        return json.loads(self.state.kv("jobs_to_close") or "[]") if self.state else []

    def save_to_close(self, pairs):
        if self.state:
            self.state.kv("jobs_to_close", json.dumps(pairs))

    async def close_waiting_jobs(self):
        for pair in self.to_close():
            job_id, visit_id = pair
            visits = await self.sb.select("visits", {"select": "id", "id": f"eq.{visit_id}"})
            jobs = await self.sb.select("scheduled_jobs", {"select": "id,status,visit_id", "id": f"eq.{job_id}"})
            if visits and jobs and jobs[0]["status"] == "scheduled" and not jobs[0]["visit_id"]:
                await self.close_job(job_id, visit_id)
            self.save_to_close([p for p in self.to_close() if p != pair])

    async def undo_visit(self, visit_id, job_id=None, materials=None):
        """materials: what was logged with the hours. Anything bought since stays, on a
        materials-only visit."""
        rows = await self.sb.select("visits", {
            "select": "id,billed,invoice_id,materials_cost,materials_note", "id": f"eq.{visit_id}"})
        if not rows:
            return "That visit has already gone."
        if rows[0].get("billed") or rows[0].get("invoice_id"):
            return "That visit is on an invoice now, so change it in the app."
        if job_id:
            await self.sb.rest("PATCH", "scheduled_jobs", params={"id": f"eq.{job_id}", "visit_id": f"eq.{visit_id}"},
                               body={"status": "scheduled", "visit_id": None}, prefer="return=minimal")
        added = 0 if materials is None else round_js(float(rows[0].get("materials_cost") or 0) - materials)
        if added > 0:
            await self.sb.rest("PATCH", "visits", params={"id": f"eq.{visit_id}"}, body={
                "hours": 0, "description": "Materials", "materials_cost": added, "amount": added,
            }, prefer="return=minimal")
            return f"Hours undone. I've kept the {money(added)} of materials you added."
        await self.sb.rest("DELETE", "visits", params={"id": f"eq.{visit_id}"}, prefer="return=minimal")
        return "Undone."

    async def add_garden_note(self, client, note, due_on=None):
        await self.sb.create("garden_notes", {
            "id": new_id(),
            "user_id": self.sb.user_id,
            "client_id": client["id"],
            "note": note[:600],
            "noted_on": datetime.now(TZ).date().isoformat(),
            "due_on": due_on,
            "done": False,
        })

    async def job_for_photo(self, client_id, d: date):
        """The client's job that day, or failing that their most recent job up to then."""
        for j in await self.jobs_on(d):
            if j["client_id"] == client_id:
                return j["id"]
        _, end = day_bounds(d)
        rows = await self.sb.select("scheduled_jobs", {
            "select": "id", "client_id": f"eq.{client_id}", "starts_at": f"lt.{end}",
            "order": "starts_at.desc", "limit": "1",
        })
        return rows[0]["id"] if rows else None

    async def save_photo(self, job_id, content, caption=None, ext="jpg", mime="image/jpeg"):
        path = f"{self.sb.user_id}/{job_id}/{new_id()}.{ext}"
        await self.sb.upload("job-photos", path, content, mime)
        await self.sb.create("job_photos", {
            "id": new_id(),
            "user_id": self.sb.user_id, "job_id": job_id,
            "storage_path": path, "caption": (caption or "").strip() or None,
        })

    # -- materials (same rules as the app's voice assistant) --

    async def add_materials(self, client, amount, note):
        """Add to today's unbilled visit for the client, or make a materials-only visit."""
        today = datetime.now(TZ).date().isoformat()
        rows = await self.sb.select("visits", {
            "select": "id,amount,materials_cost,materials_note,created_at",
            "client_id": f"eq.{client['id']}", "visit_date": f"eq.{today}",
            "billed": "eq.false", "missed": "eq.false", "invoice_id": "is.null",
            "order": "created_at.desc", "limit": "1",
        })
        if rows:
            v = rows[0]
            joined = ", ".join(x for x in ((v.get("materials_note") or "").strip(), note) if x)
            await self.sb.rest("PATCH", "visits", params={"id": f"eq.{v['id']}"}, body={
                "materials_cost": round_js(float(v["materials_cost"] or 0) + amount),
                "materials_note": joined,
                "amount": round_js(float(v["amount"] or 0) + amount),
            }, prefer="return=minimal")
            return {"visit": v["id"], "amount": round_js(amount), "note": note, "op": secrets.token_urlsafe(6)}
        visit_id = new_id()
        await self.sb.create("visits", {
            "id": visit_id, "user_id": self.sb.user_id, "client_id": client["id"], "visit_date": today,
            "hours": 0, "description": note[:1].upper() + note[1:], "materials_cost": round_js(amount),
            "amount": round_js(amount), "billed": False, "missed": False,
        })
        return {"visit": visit_id, "amount": round_js(amount), "note": note, "op": secrets.token_urlsafe(6)}

    async def undo_materials(self, undo):
        """Take off just what was added, leaving anything added to the visit since."""
        done = f"mat_undone:{undo.get('op')}"
        if undo.get("op") and self.state and self.state.kv(done):
            return "That's already undone."
        rows = await self.sb.select("visits", {
            "select": "id,hours,amount,materials_cost,materials_note,description,billed,invoice_id",
            "id": f"eq.{undo['visit']}"})
        if not rows:
            return "That's already gone."
        v = rows[0]
        if v.get("billed") or v.get("invoice_id"):
            return "That's on an invoice now, so change it in the app."
        if "amount" not in undo:  # a button from before this version
            if undo["created"]:
                await self.sb.rest("DELETE", "visits", params={"id": f"eq.{v['id']}"}, prefer="return=minimal")
            else:
                await self.sb.rest("PATCH", "visits", params={"id": f"eq.{v['id']}"}, body=undo["before"],
                                   prefer="return=minimal")
            return "Undone."
        cost = max(0.0, round_js(float(v.get("materials_cost") or 0) - undo["amount"]))
        amount = max(0.0, round_js(float(v.get("amount") or 0) - undo["amount"]))
        if not float(v.get("hours") or 0) and amount <= 0:
            await self.sb.rest("DELETE", "visits", params={"id": f"eq.{v['id']}"}, prefer="return=minimal")
        else:
            body = {"materials_cost": cost, "amount": amount}
            notes = f", {v.get('materials_note') or ''}, "
            if f", {undo['note']}, " in notes:
                left = notes[::-1].replace(f", {undo['note']}, "[::-1], " ,", 1)[::-1]
                body["materials_note"] = left.strip(", ") or None
            elif (v.get("description") or "").lower() == undo["note"].lower():
                # It was a materials-only visit named after this; name it after what's left.
                body["description"] = v.get("materials_note") or "Materials"
            await self.sb.rest("PATCH", "visits", params={"id": f"eq.{v['id']}"}, body=body, prefer="return=minimal")
        if undo.get("op") and self.state:
            self.state.kv(done, "1")
        return "Undone."

    # -- payments --

    async def open_invoices(self, client_id):
        return await self.sb.select("invoices", {
            "select": "id,number,total,received,issue_date,due_date",
            "client_id": f"eq.{client_id}", "status": "eq.sent", "order": "issue_date",
        })

    async def record_payment(self, invoice_id, pence, expected_pence, request_id):
        return await self.sb.fn("invoice-payments", {
            "action": "record", "invoiceId": invoice_id, "requestId": request_id,
            "pence": pence, "expectedPence": expected_pence,
        }, again=True)

    # -- bookings --

    async def clashes(self, start, minutes, ignore=None):
        end = start + timedelta(minutes=minutes)
        out = []
        for j in await self.jobs_on(start.date()):
            if j["status"] == "cancelled" or j["id"] == ignore:
                continue
            js = datetime.fromisoformat(j["starts_at"].replace("Z", "+00:00")).astimezone(TZ)
            je = js + timedelta(minutes=j["duration_minutes"])
            if js < end and start < je:
                out.append((j, js))
        return out

    async def book_job(self, client, start, minutes, note=None):
        job_id = new_id()
        await self.sb.create("scheduled_jobs", {
            "id": job_id, "user_id": self.sb.user_id, "client_id": client["id"],
            "starts_at": utc(start), "duration_minutes": minutes, "status": "scheduled",
            "notes": (note or "").strip() or None,
        })
        return job_id

    async def unbook_job(self, job_id):
        rows = await self.sb.select("scheduled_jobs", {"select": "id,status,visit_id", "id": f"eq.{job_id}"})
        if not rows:
            return "That booking has already gone."
        if rows[0].get("status") != "scheduled" or rows[0].get("visit_id"):
            return "Work has been logged against that job, so change it in the app."
        await self.sb.rest("DELETE", "scheduled_jobs", params={"id": f"eq.{job_id}"}, prefer="return=minimal")
        return "Booking removed."

    async def next_job(self, client_id, day=None):
        """The client's job on [day], or their next scheduled one from today."""
        if day:
            a, b = day_bounds(day)
            rng = f"(starts_at.gte.{a},starts_at.lt.{b})"
        else:
            rng = f"(starts_at.gte.{day_bounds(datetime.now(TZ).date())[0]})"
        rows = await self.sb.select("scheduled_jobs", {
            "select": "id,client_id,starts_at,duration_minutes,status,notes,visit_id,series_id",
            "client_id": f"eq.{client_id}", "status": "eq.scheduled", "and": rng,
            "order": "starts_at", "limit": "1",
        })
        return rows[0] if rows else None

    async def patch_job(self, job_id, body):
        await self.sb.rest("PATCH", "scheduled_jobs", params={"id": f"eq.{job_id}"}, body=body,
                           prefer="return=minimal")

    async def business_name(self):
        rows = await self.sb.select("settings", {"select": "business_name", "user_id": f"eq.{self.sb.user_id}"})
        return (rows[0].get("business_name") if rows else None) or "JW Garden Services"

    async def overdue_invoices(self, days_late=7):
        cutoff = (datetime.now(TZ).date() - timedelta(days=days_late)).isoformat()
        rows = await self.sb.select("invoices", {
            "select": f"id,client_id,number,total,received,due_date,{SEEN_FIELDS}",
            "status": "eq.sent", "due_date": f"lte.{cutoff}", "order": "due_date",
        })
        return [r for r in rows if round_js(float(r["total"]) - float(r.get("received") or 0)) > 0]

    async def unopened_invoices(self, days=3):
        """Unpaid invoices sent as a link at least `days` ago that the client hasn't opened."""
        cutoff = (datetime.now(timezone.utc) - timedelta(days=days)).isoformat()
        rows = await self.sb.select("invoices", {
            "select": f"id,client_id,number,total,received,due_date,sent_at,{SEEN_FIELDS}",
            "status": "eq.sent", "link_created": "eq.true", "link_opened_at": "is.null",
            "sent_at": f"lte.{cutoff}", "order": "sent_at",
        })
        return [r for r in rows if round_js(float(r["total"]) - float(r.get("received") or 0)) > 0]

    async def invoice_url(self, invoice_id):
        """A link to the invoice's PDF, if the app has saved one (it does when it emails or WhatsApps it)."""
        try:
            return (await self.sb.fn("invoice-link", {"invoiceId": invoice_id})).get("url")
        except Exception:
            return None

    def chase_text(self, client, inv, business, url=None):
        balance = round_js(float(inv["total"]) - float(inv.get("received") or 0))
        due = date.fromisoformat(inv["due_date"])
        link = f" You can see it here: {url}" if url else ""
        return (f"Hi {first_name(client)}, I hope you're well. Just a gentle reminder that invoice {inv['number']} "
                f"for {money(balance)} was due on {due:%-d %B}.{link} If you've already paid, thank you, and please "
                f"ignore this. Many thanks, {business}")

    async def usual_minutes(self, client_id):
        rows = await self.sb.select("scheduled_jobs", {
            "select": "duration_minutes", "client_id": f"eq.{client_id}",
            "order": "starts_at.desc", "limit": "1",
        })
        return int(rows[0]["duration_minutes"]) if rows else 60

    async def unbilled_visits(self, client_id, since=None, until=None):
        params = {
            "select": "id,visit_date,hours,amount,description,materials_cost",
            "client_id": f"eq.{client_id}", "billed": "eq.false", "missed": "eq.false",
            "invoice_id": "is.null", "order": "visit_date",
        }
        if since and until:
            params["and"] = f"(visit_date.gte.{since},visit_date.lt.{until})"
        return await self.sb.select("visits", params)

    async def vat_rate(self):
        rows = await self.sb.select("settings", {"select": "vat_registered,vat_rate",
                                                 "user_id": f"eq.{self.sb.user_id}"})
        if rows and rows[0].get("vat_registered"):
            return float(rows[0].get("vat_rate") or 0)
        return 0.0

    @staticmethod
    def invoice_totals(visits, vat_rate):
        """The same sums as the app's create-invoice function, so its total check agrees."""
        subtotal = round_js(sum(float(v["amount"]) for v in visits))
        vat = round_js(subtotal * (vat_rate / 100))
        return subtotal, vat, round_js(subtotal + vat)

    async def create_draft_invoice(self, client_id, visit_ids, expected_total, request_id):
        return await self.sb.fn("create-invoice", {
            "clientId": client_id, "visitIds": visit_ids,
            "expectedTotal": expected_total, "requestId": request_id,
        }, again=True)

    async def day_text(self, d: date, title, weather=None):
        jobs = [j for j in await self.jobs_on(d) if j["status"] != "cancelled"]
        if not jobs:
            return f"🗓️ {title}: nothing booked."
        lines = [f"🗓️ {title} · {len(jobs)} job{'s' if len(jobs) != 1 else ''}"]
        for j in jobs:
            c = await self.client(j["client_id"]) or {"name": "?", "address": ""}
            t = datetime.fromisoformat(j["starts_at"].replace("Z", "+00:00")).astimezone(TZ)
            done = " ✓" if j["status"] == "done" else (" (missed)" if j["status"] == "missed" else "")
            # One block per job: time and name first, then the details under it.
            lines.append("")
            lines.append(f"{t:%H:%M}  {c['name']} · {hours_label(j['duration_minutes'] / 60)}{done}")
            if c.get("address"):
                lines.append(f"        {c['address'].splitlines()[0]}")
            if weather:
                warn = await weather.for_job(c.get("address"), t, j["duration_minutes"])
                if warn:
                    lines.append(f"        {warn}")
            if j.get("notes"):
                lines.append(f"        📝 {j['notes'][:120]}")
        return "\n".join(lines)

    async def week_text(self, weeks_back=0):
        today = datetime.now(TZ).date()
        monday = today - timedelta(days=today.weekday() + 7 * weeks_back)
        rows = await self.sb.select("visits", {
            "select": "client_id,hours,amount,missed",
            "and": f"(visit_date.gte.{monday},visit_date.lt.{monday + timedelta(days=7)})",
            "missed": "eq.false",
        })
        if not rows:
            return f"Week of {monday:%a %d %b}: no work logged."
        by = {}
        for r in rows:
            h, a = by.get(r["client_id"], (0, 0))
            by[r["client_id"]] = (h + float(r["hours"]), a + float(r["amount"]))
        th = sum(h for h, _ in by.values())
        ta = sum(a for _, a in by.values())
        lines = [f"📊 Week of {monday:%a %d %b}", f"{hours_label(th)} · {money(ta)}", ""]
        for cid, (h, a) in sorted(by.items(), key=lambda x: -x[1][1]):
            c = await self.client(cid)
            lines.append(f"• {c['name'] if c else '?'}: {hours_label(h)} · {money(a)}")
        return "\n".join(lines)

    @_remembered
    async def unbilled_text(self):
        rows = await self.sb.select("visits", {
            "select": "client_id,amount", "billed": "eq.false", "missed": "eq.false",
            "invoice_id": "is.null",
        })
        if not rows:
            return "Nothing waiting to be invoiced."
        by = {}
        for r in rows:
            by[r["client_id"]] = by.get(r["client_id"], 0) + float(r["amount"])
        lines = [f"Not invoiced yet: {money(sum(by.values()))}", ""]
        for cid, a in sorted(by.items(), key=lambda x: -x[1]):
            c = await self.client(cid)
            lines.append(f"• {c['name'] if c else '?'}: {money(a)}")
        return "\n".join(lines)

    @_remembered
    async def owed_text(self):
        rows = await self.sb.select("invoices", {
            "select": f"client_id,number,total,due_date,issue_date,{SEEN_FIELDS}", "status": "eq.sent",
            "order": "issue_date",
        })
        if not rows:
            return "Nobody owes you anything. 🎉"
        today = datetime.now(TZ).date().isoformat()
        overdue = [r for r in rows if r["due_date"] and r["due_date"] < today]
        lines = [f"Owed: {money(sum(float(r['total']) for r in rows))} on {len(rows)} invoice{'s' if len(rows) != 1 else ''}"]
        if overdue:
            lines.append(f"Overdue: {money(sum(float(r['total']) for r in overdue))}")
        lines.append("")
        for r in rows:
            c = await self.client(r["client_id"])
            late = " ⚠️ overdue" if r in overdue else ""
            seen = seen_label(r)
            lines.append(f"• {c['name'] if c else '?'} · {r['number']}: {money(r['total'])}{late}"
                         + (f"\n   {seen}" if seen else ""))
        return "\n".join(lines)


    # -- figures, for questions like "what did I earn in November?" --

    COST_PER_YEAR = {"weekly": 52, "fortnightly": 26, "monthly": 12, "quarterly": 4, "annual": 1, "one_off": 0}

    @_remembered
    async def stats_text(self, metric, frm=None, to=None, client_name=None):
        """One figures question answered from the CRM. Plain sums, no AI."""
        today = datetime.now(TZ).date()
        if metric == "owed":
            return await self.owed_text()
        if metric == "unbilled":
            return await self.unbilled_text()
        client = None
        if client_name:
            found = await self.find_clients(client_name)
            if not found:
                return f"I can't find a client called “{client_name}”."
            client = found[0]
        start = date.fromisoformat(frm) if frm else None
        end = date.fromisoformat(to) if to else None
        if not start and not end:
            start, end = today.replace(day=1), today
        start = start or date(2000, 1, 1)
        end = min(end or today, today) if metric != "costs" else (end or today)
        if end < start:
            start, end = end, start
        span = period_label(start, end, today)
        who = f" at {client['name']}" if client else ""

        if metric in ("earned", "hours", "visits", "materials", "top_clients", "profit"):
            params = {"select": "client_id,amount,hours,materials_cost", "missed": "eq.false",
                      "and": f"(visit_date.gte.{start},visit_date.lte.{end})"}
            if client:
                params["client_id"] = f"eq.{client['id']}"
            rows = await self.sb.select("visits", params)
            earned = round_js(sum(float(r["amount"]) for r in rows))
            hours = sum(float(r["hours"]) for r in rows)
            if metric == "earned":
                mats = sum(float(r["materials_cost"] or 0) for r in rows)
                extra = f", including {money(mats)} of materials" if mats else ""
                rate = f" · {money((earned - mats) / hours)}/h on average" if hours and earned > mats else ""
                return (f"💷 Work done{who} {span}: {money(earned)}{extra}\n"
                        f"{len(rows)} visit{'s' if len(rows) != 1 else ''} · {hours_label(hours)}{rate}")
            if metric == "hours":
                return f"⏱ {hours_label(hours)} worked{who} {span}, over {len(rows)} visit{'s' if len(rows) != 1 else ''}."
            if metric == "visits":
                return f"🗓 {len(rows)} visit{'s' if len(rows) != 1 else ''}{who} {span} · {hours_label(hours)} · {money(earned)}"
            if metric == "materials":
                mats = sum(float(r["materials_cost"] or 0) for r in rows)
                return f"🧾 Materials charged{who} {span}: {money(mats)}"
            if metric == "top_clients":
                by = {}
                for r in rows:
                    h, a = by.get(r["client_id"], (0.0, 0.0))
                    by[r["client_id"]] = (h + float(r["hours"]), a + float(r["amount"]))
                if not by:
                    return f"No work logged {span}."
                lines = [f"🏆 Clients by work done {span}:"]
                for cid, (h, a) in sorted(by.items(), key=lambda x: -x[1][1])[:8]:
                    c = await self.client(cid)
                    lines.append(f"• {c['name'] if c else '?'}: {money(a)} · {hours_label(h)}")
                return "\n".join(lines)
            costs = await self.costs_between(start, end)
            mats = sum(float(r["materials_cost"] or 0) for r in rows)
            return (f"📈 {span.capitalize()}: work done {money(earned)}, running costs about {money(costs)}"
                    f" → {money(earned - costs)} before tax"
                    + (f" (materials you charged, {money(mats)}, are in the work done)" if mats else "") + ".")
        if metric == "costs":
            costs = await self.costs_between(start, end)
            return f"🔧 Running costs {span}: about {money(costs)}, from what's in the app's Business page."
        if metric == "invoiced":
            params = {"select": "total", "status": "neq.draft",
                      "and": f"(issue_date.gte.{start},issue_date.lte.{end})"}
            if client:
                params["client_id"] = f"eq.{client['id']}"
            rows = await self.sb.select("invoices", params)
            total = sum(float(r["total"]) for r in rows)
            return f"📄 Invoiced{who} {span}: {money(total)} on {len(rows)} invoice{'s' if len(rows) != 1 else ''}."
        if metric == "received":
            params = {"select": "received,total,status,paid_at",
                      "and": f"(paid_at.gte.{start}T00:00:00Z,paid_at.lt.{end + timedelta(days=1)}T00:00:00Z)"}
            if client:
                params["client_id"] = f"eq.{client['id']}"
            rows = await self.sb.select("invoices", params)
            got = sum(float(r.get("received") or r["total"]) for r in rows)
            return f"✅ Paid to you{who} {span}: {money(got)} on {len(rows)} invoice{'s' if len(rows) != 1 else ''}."
        return "I can't work that one out yet."

    async def costs_between(self, start, end):
        rows = await self.sb.select("running_costs", {"select": "amount,frequency"})
        days = (end - start).days + 1
        per_year = sum(float(r["amount"]) * self.COST_PER_YEAR.get((r.get("frequency") or "monthly").lower(), 12)
                       for r in rows)
        return round_js(per_year * days / 365)

    # -- sending invoices without the app: the server draws the PDF --

    async def invoice_for_send(self, invoice_id):
        rows = await self.sb.select("invoices", {
            "select": "id,client_id,number,total,status", "id": f"eq.{invoice_id}"})
        return rows[0] if rows else None

    async def invoice_pdf(self, invoice_id):
        """The invoice drawn as the app would, saved for its link, with that link."""
        return await self.sb.fn("invoice-link", {"invoiceId": invoice_id, "render": True, "returnPdf": True})

    async def email_invoice(self, invoice_id, request_id):
        return await self.sb.fn("send-invoice-email", {
            "invoiceId": invoice_id, "render": True, "requestId": request_id})

    async def mark_invoice_sent(self, invoice_id):
        await self.sb.rest("PATCH", "invoices", params={"id": f"eq.{invoice_id}", "status": "eq.draft"},
                           body={"status": "sent", "sent_at": datetime.now(timezone.utc).isoformat()},
                           prefer="return=minimal")

    # -- quotes waiting on an answer --

    async def quotes_waiting(self, days=7):
        today = datetime.now(TZ).date()
        rows = await self.sb.select("quotes", {
            "select": "id,client_id,number,contact_name,contact_phone,total,sent_at,issue_date,valid_until",
            "status": "eq.sent", "order": "sent_at"})
        out = []
        for q in rows:
            sent = (q.get("sent_at") or q["issue_date"])[:10]
            age = (today - date.fromisoformat(sent)).days
            if age >= days and (not q.get("valid_until") or q["valid_until"] >= today.isoformat()):
                out.append({**q, "age": age, "sent_on": sent})
        return out

    async def quotes_accepted_unbooked(self, days=21):
        since = (datetime.now(TZ) - timedelta(days=days)).astimezone(timezone.utc).isoformat()
        rows = await self.sb.select("quotes", {
            "select": "id,client_id,number,contact_name,total,decided_at", "status": "eq.accepted",
            "decided_at": f"gte.{since}"})
        out = []
        for q in rows:
            if not q.get("client_id"):
                continue
            booked = await self.sb.select("scheduled_jobs", {
                "select": "id", "client_id": f"eq.{q['client_id']}", "status": "eq.scheduled",
                "starts_at": f"gte.{q['decided_at']}", "limit": "1"})
            if not booked:
                out.append(q)
        return out

    async def set_quote_status(self, quote_id, status):
        await self.sb.rest("PATCH", "quotes", params={"id": f"eq.{quote_id}", "status": "eq.sent"},
                           body={"status": status, "decided_at": datetime.now(timezone.utc).isoformat()},
                           prefer="return=minimal")

    # -- rates check --

    async def rates_check(self):
        """Hourly clients paying less than the newest clients do, with a gentle
        new rate for each: up to 8% more, never past the going rate."""
        today = datetime.now(TZ).date()
        clients = [c for c in await self.clients(fresh=True)
                   if c.get("active", True) and c.get("billing_mode") == "hourly" and float(c.get("hourly_rate") or 0) > 0]
        if not clients:
            return None, []
        recent = [float(c["hourly_rate"]) for c in clients
                  if (c.get("created_at") or "")[:10] >= (today - timedelta(days=365)).isoformat()]
        going = max(recent or [float(c["hourly_rate"]) for c in clients])
        year_ago = (today - timedelta(days=365)).isoformat()
        visits = await self.sb.select("visits", {
            "select": "client_id,hours", "missed": "eq.false", "visit_date": f"gte.{year_ago}"})
        hours = {}
        for v in visits:
            hours[v["client_id"]] = hours.get(v["client_id"], 0.0) + float(v["hours"] or 0)
        out = []
        for c in clients:
            rate = float(c["hourly_rate"])
            if rate >= going or hours.get(c["id"], 0) <= 0:
                continue
            new = min(going, math.ceil(rate * 1.08))
            if new <= rate:
                continue
            out.append({"client": c, "rate": rate, "new": float(new), "hours_year": hours[c["id"]]})
        return going, sorted(out, key=lambda x: -(x["new"] - x["rate"]) * x["hours_year"])

    # -- quotes --

    async def save_quote(self, d):
        """A draft quote in the app, numbered like the app's own. Items with no
        price go in at £0 for him to fill in before sending."""
        quote_id = new_id()
        saved = await self.sb.select("quotes", {"select": "number", "id": f"eq.{quote_id}"})  # a second tap
        number = saved[0]["number"] if saved else await self.sb.rest(
            "POST", "rpc/next_quote_number", body={"_user_id": self.sb.user_id})
        settings = (await self.sb.select("settings", {
            "select": "quote_validity_days,quote_terms", "user_id": f"eq.{self.sb.user_id}"}) or [{}])[0]
        client = await self.client(d["client"]) if d.get("client") else None
        items = d["items"]
        subtotal = round_js(sum(i["quantity"] * (i["unit_price"] or 0) for i in items))
        vat = round_js(subtotal * float(d.get("vat_rate") or 0) / 100)
        today = datetime.now(TZ).date()
        await self.sb.create("quotes", {
            "id": quote_id, "user_id": self.sb.user_id, "client_id": client["id"] if client else None,
            "number": number, "contact_name": client["name"] if client else d["name"],
            "contact_email": (client or {}).get("email"), "contact_phone": (client or {}).get("phone"),
            "contact_address": (client or {}).get("address"),
            "issue_date": today.isoformat(),
            "valid_until": (today + timedelta(days=int(settings.get("quote_validity_days") or 30))).isoformat(),
            "subtotal": subtotal, "vat_amount": vat, "total": round_js(subtotal + vat), "status": "draft",
            "notes": d.get("notes") or None, "terms": settings.get("quote_terms"),
        })
        await self.sb.create("quote_items", [{
            "id": new_id(), "user_id": self.sb.user_id, "quote_id": quote_id,
            "description": i["description"], "quantity": i["quantity"], "unit_price": i["unit_price"] or 0,
            "amount": round_js(i["quantity"] * (i["unit_price"] or 0)), "sort_order": n,
        } for n, i in enumerate(items)])
        return {"number": number, "total": round_js(subtotal + vat)}

    # -- the monthly money check-in --

    async def month_figures(self, start, end):
        visits = await self.sb.select("visits", {
            "select": "amount,hours,materials_cost", "missed": "eq.false",
            "and": f"(visit_date.gte.{start},visit_date.lte.{end})"})
        invoiced = await self.sb.select("invoices", {
            "select": "subtotal,total", "status": "neq.draft",
            "and": f"(issue_date.gte.{start},issue_date.lte.{end})"})
        paid = await self.sb.select("invoices", {
            "select": "received,total",
            "and": f"(paid_at.gte.{start}T00:00:00Z,paid_at.lt.{end + timedelta(days=1)}T00:00:00Z)"})
        return {
            "work": round_js(sum(float(v["amount"]) for v in visits)),
            "hours": sum(float(v["hours"]) for v in visits),
            "visits": len(visits),
            "net_invoiced": round_js(sum(float(i.get("subtotal") or i["total"]) for i in invoiced)),
            "paid": round_js(sum(float(i.get("received") or i["total"]) for i in paid)),
            "costs": await self.costs_between(start, end),
        }

    async def month_text(self, today, tax_percent):
        """Last month's money, against the month before and a year before."""
        end = today.replace(day=1) - timedelta(days=1)
        start = end.replace(day=1)
        prev_end = start - timedelta(days=1)
        prev_start = prev_end.replace(day=1)
        try:
            ly_start = start.replace(year=start.year - 1)
        except ValueError:
            ly_start = start.replace(year=start.year - 1, day=28)
        ly_end = (ly_start + timedelta(days=32)).replace(day=1) - timedelta(days=1)
        now, prev, ly = (await self.month_figures(start, end), await self.month_figures(prev_start, prev_end),
                         await self.month_figures(ly_start, ly_end))

        def vs(a, b, label):
            if not b:
                return ""
            change = (a - b) / b * 100
            return f" ({'+' if change >= 0 else ''}{change:.0f}% on {label})"

        lines = [f"📅 {start:%B %Y} in money",
                 f"💷 Work done: {money(now['work'])}{vs(now['work'], prev['work'], f'{prev_start:%B}')}"
                 + (vs(now['work'], ly['work'], f'{ly_start:%b %Y}') if ly["work"] else ""),
                 f"⏱ {hours_label(now['hours'])} over {now['visits']} visit{'s' if now['visits'] != 1 else ''}"
                 + (f" · {money(now['work'] / now['hours'])}/h" if now["hours"] else ""),
                 f"✅ Paid to you: {money(now['paid'])}",
                 f"🔧 Running costs: about {money(now['costs'])} → {money(now['work'] - now['costs'])} before tax"]
        if tax_percent > 0 and now["net_invoiced"] > 0:
            lines.append(f"🏦 Put aside for tax: about {money(now['net_invoiced'] * tax_percent / 100)} "
                         f"({tax_percent:g}% of the {money(now['net_invoiced'])} invoiced, before VAT)")
        unbilled = await self.sb.select("visits", {
            "select": "amount", "billed": "eq.false", "missed": "eq.false", "invoice_id": "is.null"})
        owed = await self.sb.select("invoices", {"select": "total,received", "status": "eq.sent"})
        lines.append("")
        lines.append(f"Still to invoice: {money(sum(float(v['amount']) for v in unbilled))} · "
                     f"Owed to you: {money(sum(float(i['total']) - float(i.get('received') or 0) for i in owed))}")
        return "\n".join(lines)

    # -- checks, so mistakes are caught before a client sees them --

    async def same_day_visits(self, client_id, day, exclude=None):
        rows = await self.sb.select("visits", {
            "select": "id,amount,hours", "client_id": f"eq.{client_id}",
            "visit_date": f"eq.{day.isoformat()}", "missed": "eq.false",
        })
        # A materials-only visit (no hours) sits beside the work legitimately.
        return [r for r in rows if r["id"] != exclude and float(r.get("hours") or 0) > 0]

    async def invoice_checks(self, client, visits):
        """Warnings for a draft invoice: double logging, unpriced work, cheap
        days, and booked jobs that never got a visit."""
        notes = []
        by_day = {}
        for v in visits:
            if float(v.get("hours") or 0) > 0:
                by_day.setdefault(v["visit_date"], []).append(v)
        for day, vs in sorted(by_day.items()):
            if len(vs) > 1:
                notes.append(f"⚠️ {len(vs)} visits on {date.fromisoformat(day):%-d %b}: double logged?")
        rate = float(client.get("hourly_rate") or 0) if client.get("billing_mode") == "hourly" else 0
        for v in visits:
            d = f"{date.fromisoformat(v['visit_date']):%-d %b}"
            hours = float(v.get("hours") or 0)
            work = round_js(float(v["amount"]) - float(v.get("materials_cost") or 0))
            if hours > 0 and work <= 0:
                notes.append(f"⚠️ {d}: {hours_label(hours)} logged but nothing charged for the work.")
            elif rate and hours > 0 and work < rate * hours * 0.75:
                notes.append(f"ℹ️ {d}: {money(work)} for {hours_label(hours)}. At {money(rate)}/h that's "
                             f"{money(rate * hours)}.")
        if visits:
            first = min(v["visit_date"] for v in visits)
            since = (date.fromisoformat(first) - timedelta(days=28)).isoformat()
            today = datetime.now(TZ).date()
            jobs = await self.sb.select("scheduled_jobs", {
                "select": "starts_at,status,visit_id", "client_id": f"eq.{client['id']}",
                "status": "eq.scheduled", "visit_id": "is.null",
                "and": f"(starts_at.gte.{since}T00:00:00Z,starts_at.lt.{today.isoformat()}T00:00:00Z)",
            })
            logged = {v["visit_date"] for v in visits}
            for j in jobs:
                day = datetime.fromisoformat(j["starts_at"].replace("Z", "+00:00")).astimezone(TZ).date()
                if day.isoformat() not in logged:
                    notes.append(f"⚠️ Booked on {day:%a %-d %b} but no visit logged. Not on this invoice.")
        return notes[:6]

# ======================================================================
# Weather for job addresses (free: postcodes.io and Open-Meteo, no keys)
# ======================================================================

POSTCODE_RE = re.compile(r"\b([A-Z]{1,2}\d[A-Z\d]?)\s*(\d[A-Z]{2})\b", re.IGNORECASE)


class Weather:
    def __init__(self, http, state, home_postcode=None):
        self.http = http
        self.state = state
        self.home = home_postcode
        self._forecasts = {}

    async def _where(self, address):
        m = POSTCODE_RE.search(address or "") or POSTCODE_RE.search(self.home or "")
        if not m:
            return None
        pc = f"{m.group(1)} {m.group(2)}".upper()
        cached = self.state.kv(f"pc:{pc}")
        if cached:
            return tuple(json.loads(cached)) if cached != "none" else None
        r = await self.http.get(f"https://api.postcodes.io/postcodes/{pc.replace(' ', '')}")
        if r.status_code == 404:
            self.state.kv(f"pc:{pc}", "none")
            return None
        r.raise_for_status()
        res = r.json()["result"]
        where = (round(res["latitude"], 2), round(res["longitude"], 2))
        self.state.kv(f"pc:{pc}", json.dumps(where))
        return where

    async def _forecast(self, where):
        hit = self._forecasts.get(where)
        if hit and time.time() - hit[0] < 3600:
            return hit[1]
        r = await self.http.get("https://api.open-meteo.com/v1/forecast", params={
            "latitude": where[0], "longitude": where[1], "timezone": "Europe/London", "forecast_days": 7,
            "hourly": "precipitation_probability,precipitation,temperature_2m,wind_gusts_10m",
            "wind_speed_unit": "mph",
        })
        r.raise_for_status()
        h = r.json()["hourly"]
        self._forecasts[where] = (time.time(), h)
        return h

    async def for_job(self, address, start, minutes):
        """A short warning for the job's hours, or '' when the weather's fine (or unknown)."""
        try:
            where = await self._where(address)
            if not where:
                return ""
            h = await self._forecast(where)
        except Exception:
            log.warning("Weather lookup failed", exc_info=True)
            return ""
        end = start + timedelta(minutes=max(minutes, 60))
        idx = [i for i, t in enumerate(h["time"])
               if start.replace(minute=0, tzinfo=None) <= datetime.fromisoformat(t) < end.replace(tzinfo=None)]
        if not idx:
            return ""
        pick = lambda k: [h[k][i] for i in idx if h[k][i] is not None]
        prob, rain, temp, gust = pick("precipitation_probability"), pick("precipitation"), pick("temperature_2m"), pick("wind_gusts_10m")
        warn = []
        if prob and rain and max(prob) >= 60 and sum(rain) >= 1:
            warn.append(f"🌧 rain likely ({sum(rain):.0f}mm)")
        if temp and min(temp) <= 0:
            warn.append(f"❄️ frost ({min(temp):.0f}°C)")
        if gust and max(gust) >= 40:
            warn.append(f"💨 gusts {max(gust):.0f}mph")
        return ", ".join(warn)


# ======================================================================
# Plain-English parsing (no AI, so it costs nothing and never guesses)
# ======================================================================

_HNUM = (r"(?P<num>\d+(?:[.,]\d+)?|an?|one|two|three|four|five|six|seven|eight|nine|ten|half an?)"
         r"(?P<and_half>\s+and\s+a\s+half)?")
_HTAIL = r"(?:\s+(?P<day>today|yesterday))?(?:\s*[-,:–]\s*(?P<note>.+))?\s*[.!]?\s*$"

_NUM_WORDS = {"a": 1, "an": 1, "one": 1, "two": 2, "three": 3, "four": 4, "five": 5,
              "six": 6, "seven": 7, "eight": 8, "nine": 9, "ten": 10}
HOURS_RE = re.compile(
    r"^\s*(?:please\s+)?(?:i\s+|i'?ve\s+|i\s+have\s+)?(?:log|logged|add|added|put|book|did|done|worked|spent)?\s*"
    r"(?:(?P<half_only>half an? hour)|"
    r"(?P<num>\d+(?:[.,]\d+)?|an?|one|two|three|four|five|six|seven|eight|nine|ten)"
    r"(?P<and_half>\s+and\s+a\s+half)?\s*"
    r"(?P<unit>hours?|hrs?|h|minutes?|mins?|m)\b)"
    r"(?:\s+(?:at|on|for|to)\s+(?P<who>.+?))?"
    r"(?:\s+(?P<day>today|yesterday))?"
    r"(?:\s*[-,:–]\s*(?P<note>.+))?\s*[.!]?\s*$",
    re.IGNORECASE,
)


HOURS_LOOSE_RE = [
    # "put Hazel down for 3 (hours)", "put 3 hours down for Hazel"
    re.compile(r"^\s*put\s+(?P<who>.+?)\s+down\s+for\s+" + _HNUM + r"(?:\s*(?P<unit>hours?|hrs?|h)\b)?" + _HTAIL, re.IGNORECASE),
    # "Hazel 3 hours", "Hazel's 2.5h yesterday", "did Hazel's, 3 hours"
    re.compile(r"^\s*(?:did|done|spent|worked)?\s*(?:at\s+)?(?P<who>[^\d,:\-–]+?)(?:'s)?\s*,?\s+" + _HNUM
               + r"\s*(?P<unit>hours?|hrs?|h)\b" + _HTAIL, re.IGNORECASE),
    # "3 hours Hazel", "3h hazels"
    re.compile(r"^\s*(?:log|did|done|spent|worked)?\s*" + _HNUM + r"\s*(?P<unit>hours?|hrs?|h)\s+(?P<who>[^\d,:\-–]+?)" + _HTAIL,
               re.IGNORECASE),
]


def _hours_from(m):
    raw = m.group("num").lower()
    n = 0.5 if raw.startswith("half") else _NUM_WORDS[raw] if raw in _NUM_WORDS else float(raw.replace(",", "."))
    if m.groupdict().get("and_half"):
        n += 0.5
    unit = (m.groupdict().get("unit") or "h").lower()
    h = n / 60 if unit.startswith("m") else n
    d = datetime.now(TZ).date() - timedelta(days=1 if (m.group("day") or "").lower() == "yesterday" else 0)
    who = re.sub(r"^(?:at|for|on)\s+", "", (m.group("who") or "").strip(), flags=re.IGNORECASE)
    who = re.sub(r"\s+(?:today|yesterday)$", "", who, flags=re.IGNORECASE).strip()
    return {"hours": round(h, 2), "who": who or None, "day": d, "note": (m.group("note") or "").strip() or None}


def parse_hours(text):
    h = _parse_hours(text)
    if h and h.get("who"):
        h["who"] = re.sub(r"(?:'s|’s|s')$", "", h["who"].strip()).strip() or h["who"]  # "Tom's" -> "Tom"
    return h


def _parse_hours(text):
    m = HOURS_RE.match(text or "")
    if not m:
        for rx in HOURS_LOOSE_RE:
            lm = rx.match(text or "")
            if lm:
                return {**_hours_from(lm), "loose": True}
        return None
    if m.group("half_only"):
        h = 0.5
    else:
        raw = m.group("num").lower()
        n = _NUM_WORDS[raw] if raw in _NUM_WORDS else float(raw.replace(",", "."))
        if m.group("and_half"):
            n += 0.5
        h = n / 60 if m.group("unit").lower().startswith("m") else n
    d = datetime.now(TZ).date() - timedelta(days=1 if (m.group("day") or "").lower() == "yesterday" else 0)
    return {"hours": round(h, 2), "who": (m.group("who") or "").strip() or None, "day": d,
            "note": (m.group("note") or "").strip() or None}


NOTE_ALT_RE = re.compile(r"^\s*(?P<who>[^:\-–]+?)(?:'s)?\s+(?:garden\s+)?note\s*[:\-–]\s*(?P<note>.+)$", re.IGNORECASE | re.DOTALL)
NOTE_RE = re.compile(
    r"^\s*(?:add\s+(?:a\s+)?)?(?:garden\s+)?note\s+(?:for|on|about|to)?\s*(?P<who>[^:\-–]+?)\s*[:\-–]\s*(?P<note>.+)$",
    re.IGNORECASE | re.DOTALL,
)

INVOICE_RE = re.compile(
    r"^\s*(?:please\s+)?(?:(?:can you\s+)?(?:make|create|draft|do|raise|send|prepare)\s+)?(?:an?\s+|the\s+)?"
    r"(?:invoice|bill)\s+"
    r"(?:(?:all|everything)(?:\s+(?:of\s+)?the)?(?:\s+(?:unbilled|outstanding|uninvoiced))?(?:\s+(?:visits?|work|jobs?))?\s+)?"
    r"(?:for\s+|to\s+)?(?P<who>.+?)"
    r"(?:\s+(?:for\s+)?(?P<period>this month|last month|everything|all))?\s*[.!?]?\s*$",
    re.IGNORECASE,
)


# "log 3 hours at Hazel and invoice Sunny", "Tom paid. Also chase Peter": two or
# more jobs in one message, which the interpreter splits before the parsers run.
_VERBS = r"(?:log|logged|invoice|bill|book|move|cancel|remind|note|chase|mark|add|record|paid|change|put)"
MULTI_RE = re.compile(
    rf"(?:\b(?:and(?:\s+then)?|then|also|plus)\s+(?:can you\s+|please\s+)?{_VERBS}\b|[.;\n]\s*(?:and\s+|also\s+|then\s+)?{_VERBS}\b)",
    re.IGNORECASE,
)


def looks_multi(text):
    t = text.strip().rstrip(".!?")
    # A note or a reminder carries its own "and add mulch": that's one job.
    if NOTE_RE.match(t) or NOTE_ALT_RE.match(t) or re.match(r"^\s*(?:please\s+)?remind\b", t, re.IGNORECASE):
        return False
    return bool(MULTI_RE.search(t))


SEND_INV_RE = re.compile(
    r"^\s*(?:please\s+|can you\s+)?send\s+(?:the\s+|an?\s+)?(?:invoice\s+(?:to|for)\s+(?P<a>.+?)|(?P<b>.+?)(?:'s|’s|s')?\s+invoice)\s*[.!?]?\s*$",
    re.IGNORECASE,
)
RATES_Q = re.compile(r"^\s*(?:/rates|rates? check|check (?:my )?rates|(?:who|anyone) (?:is |'s )?(?:due a|on old|cheap) (?:price |rate )?(?:rise|increase|rates?)|price (?:rise|increase) check)\s*\??\s*$", re.IGNORECASE)
QUOTES_Q = re.compile(r"^\s*(?:/quotes|(?:any )?quotes? (?:waiting|to chase|outstanding)|chase (?:my )?quotes|which quotes (?:are )?(?:waiting|open))\s*\??\s*$", re.IGNORECASE)


# Commands that confirm themselves (an invoice preview, a payment check), only
# read, or undo: these run straight away even when the interpreter guessed.
# Anything else that would change the CRM waits for a Do it tap.
_SAFE_RE = re.compile(
    r"^\s*(?:what|who|when|where|which|how|am i|is|are|any|show|list|invoice|bill|chase|undo|send|check|rates?|quotes?)\b"
    r"|\bpaid\b|\?\s*$|\b(?:phone|number|address)\s*$",
    re.IGNORECASE,
)


def gap_words(days):
    """'every 2 weeks', 'every 10 days', 'every month': as the app's describeGap."""
    if 27 <= days <= 33:
        return "every month"
    if days % 7 == 0:
        return "every week" if days == 7 else f"every {days // 7} weeks"
    return f"every {days} days"


def needs_ok(command):
    return not _SAFE_RE.search(command)


# Only looks something up: harmless however many there are.
_READS_RE = re.compile(
    r"^\s*(?:what|who|when|where|which|how|am i|is|are|any|show|list|rates?|quotes?)\b|\?\s*$"
    r"|\b(?:phone|number|address)\s*$", re.IGNORECASE)


def steps_need_ok(commands):
    """A guess waits for Do it if it would change something, or act more than once."""
    return any(needs_ok(c) for c in commands) or sum(not _READS_RE.search(c) for c in commands) > 1


# "Raise them all" means someone different every time, so it's never remembered.
_POINTS_RE = re.compile(r"\b(?:them|those|these|they|her|him|it|both|same|the lot|all)\b", re.IGNORECASE)


def points_elsewhere(text, commands):
    """True when the wording leans on what was said before: it points at something,
    and a client the commands name isn't in it."""
    if not _POINTS_RE.search(text):
        return False
    said = set(re.findall(r"[a-z]{3,}", text.lower()))
    def named(command):
        names = re.findall(r"\b[A-Z][a-z]{2,}", command)
        return not names or any(n.lower() in said or n.lower() + "s" in said for n in names)
    return not all(named(c) for c in commands)


# "Raise them all", "invoice those", "chase them both": worked out from the list
# the bot showed, never by the AI.
THEM_RE = re.compile(
    r"^\s*(?:(?:ok(?:ay)?|yes|yeah|right|please|can you|could you|go ahead and)[\s,]+)*"
    r"(?:(?P<inv>raise|invoice|bill)|(?P<chase>chase(?: up)?|nudge))\s+(?:up\s+)?"
    r"(?:(?:all\s+(?:of\s+)?)?(?:them|those|these)(?:\s+(?P<both>both)|\s+all)?|(?P<both2>both)(?:\s+of\s+(?:them|those))?|all|the lot)"
    r"(?:\s+(?:up|please|pls|now|invoices|for me))*\s*[.!]*\s*$", re.IGNORECASE)
_PLURAL_RE = re.compile(r"\b(?:them|those|these|both|all|the lot)\b", re.IGNORECASE)


def listed_names(text):
    """The clients in a "• Name: £x" or "• Name · JW-0022: £x" list, in order, once each."""
    names = [re.split(r" · |: £", line[2:])[0].strip() for line in (text or "").splitlines()
             if line.startswith("• ") and ": £" in line]
    return [n for n in dict.fromkeys(names) if n and n != "?"]


def them_commands(text, last_answer):
    """The commands "raise them all" stands for, given the list he was just shown.
    None when it isn't that kind of message, or the list isn't the right one."""
    m = THEM_RE.match(text)
    if not m or not (last_answer or "").startswith("Not invoiced yet" if m.group("inv") else "Owed"):
        return None
    names = listed_names(last_answer)
    if not names or ((m.group("both") or m.group("both2")) and len(names) != 2):
        return None
    return [f"{'invoice' if m.group('inv') else 'chase'} {n}" for n in names]


def keep_to_list(text, steps, last_answer, clients):
    """For other "them / those / all" wordings the AI read: drop steps for clients who
    are neither in the list he was shown nor named in his message. If that leaves
    nobody to invoice or chase, he meant everyone on the list."""
    listed = listed_names(last_answer)
    if not listed or not _PLURAL_RE.search(text):
        return steps
    def stray(st):
        command = norm(st.get("command") if isinstance(st.get("command"), str) else "")
        who = re.match(r"(?:invoice|chase) (.+)", command)
        if who:  # any name at all, known client or not, must be on the list or in his words
            first = who.group(1).split()[0]
            return first not in norm(text).split() and not any(norm(n).split()[:1] == [first] for n in listed)
        named = [c for c in clients if norm(c) and norm(c) in command]
        return bool(named) and not any(c in listed or norm(c).split()[0] in norm(text) for c in named)
    kept = [st for st in steps if not stray(st)]
    if kept or not steps:
        return kept
    verbs = {(st.get("command") or "").split(" ")[0].lower() for st in steps}
    if len(verbs) == 1 and verbs <= {"invoice", "chase"}:
        verb = verbs.pop()
        return [{"command": f"{verb} {n}"} for n in listed]
    return []


def recent_for(text, recent, last_answer):
    """His earlier messages, for "her too". Left out when "them" is the list he was
    just shown: old names there only lead the AI astray."""
    return [] if _PLURAL_RE.search(text) and listed_names(last_answer) else recent


# A reply that says it can't (not "I can't see any jobs", which is an answer).
CANT_RE = re.compile(
    r"\b(?:i|we)(?:'m| am|'re| are)? (?:can'?t|cannot|couldn'?t|could not|unable to|not able to|don'?t have (?:a way|access|the tools?))\b"
    r"(?! (?:see|find) any)", re.IGNORECASE)


def says_cant(text):
    return bool(CANT_RE.search((text or "").replace("’", "'")))


def month_range(which, today):
    first = today.replace(day=1)
    if which == "last month":
        first = (first - timedelta(days=1)).replace(day=1)
    nxt = (first + timedelta(days=32)).replace(day=1)
    return first.isoformat(), nxt.isoformat()


WEEKDAYS = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]


MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]


def extract_when(text, now, default_hm=(8, 0)):
    """Pull a date/time out of text. Returns (when or None, the text left over, had_day, had_time)."""
    rest = " " + text.strip().rstrip(".!") + " "
    day = None
    hm = None

    def cut(pattern):
        nonlocal rest
        found = re.search(pattern, rest, re.IGNORECASE)
        if found:
            rest = rest[:found.start()] + " " + rest[found.end():]
        return found

    rel = cut(r"\sin\s+(an?|\d+(?:\.\d+)?)\s+(minutes?|mins?|hours?|hrs?|days?)\b")
    if rel:
        n = 1 if rel.group(1).lower() in ("a", "an") else float(rel.group(1))
        unit = rel.group(2).lower()
        delta = timedelta(minutes=n) if unit.startswith("m") else (
            timedelta(hours=n) if unit.startswith("h") else timedelta(days=n))
        return now + delta, re.sub(r"\s+", " ", rest).strip(), True, True

    if cut(r"\s(?:the\s+)?day\s+after\s+tomorrow\b"):
        day = now.date() + timedelta(days=2)
    elif cut(r"\stomorrow\b"):
        day = now.date() + timedelta(days=1)
    elif cut(r"\stoday\b"):
        day = now.date()
    else:
        dm = cut(r"\s(?:on\s+)?(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?(?:\s+of)?\s+(" + "|".join(MONTHS) + r")[a-z]*\b")
        if dm:
            month = MONTHS.index(dm.group(2).lower()[:3]) + 1
            try:
                day = date(now.year, month, int(dm.group(1)))
                if day < now.date():
                    day = date(now.year + 1, month, int(dm.group(1)))
            except ValueError:
                day = None
        else:
            wd = cut(r"\s(?:on\s+)?(?:next\s+)?(" + "|".join(WEEKDAYS) + r")\b")
            if wd:
                target = WEEKDAYS.index(wd.group(1).lower())
                ahead = (target - now.weekday()) % 7 or 7
                day = now.date() + timedelta(days=ahead)
    t = cut(r"\s(?:at\s+)?(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)\b") or \
        cut(r"\sat\s+(\d{1,2})(?:[:.](\d{2}))?\b") or \
        cut(r"\s(\d{1,2})[:.](\d{2})\b")
    if t:
        h = int(t.group(1))
        mi = int(t.group(2) or 0)
        ampm = (t.group(3) if t.lastindex and t.lastindex >= 3 else None) or ""
        if ampm.lower() == "pm" and h < 12:
            h += 12
        elif ampm.lower() == "am" and h == 12:
            h = 0
        elif not ampm and 1 <= h <= 6:
            h += 12  # "at 5" on a garden round means 5pm
        if h < 24 and mi < 60:
            hm = (h, mi)
    elif cut(r"\s(?:tonight|this evening)\b"):
        hm = (19, 0)
        day = day or now.date()
    elif cut(r"\s(?:in the morning|first thing)\b"):
        hm = (8, 0)
        day = day or now.date() + timedelta(days=1)
    elif cut(r"\sthis afternoon\b"):
        hm = (14, 0)
        day = day or now.date()
    left = re.sub(r"\s+", " ", rest).strip()
    if not day and not hm:
        return None, left, False, False
    h, mi = hm or default_hm
    when = datetime.combine(day or now.date(), datetime.min.time(), tzinfo=TZ).replace(hour=h, minute=mi)
    if when <= now and not day:
        when += timedelta(days=1)
    return when, left, day is not None, hm is not None


MOVE_RE = re.compile(r"^\s*(?:please\s+)?(?:move|reschedule|shift|push|put back|bring forward)\s+(?P<rest>.+)$", re.IGNORECASE | re.DOTALL)
CANCEL_RE = [
    re.compile(r"^\s*(?:please\s+)?(?:cancel|scrap|call off)\s+(?P<rest>.+)$", re.IGNORECASE | re.DOTALL),
    re.compile(r"^\s*(?P<rest>.+?)\s+(?:has\s+|have\s+)?(?:cancelled|canceled|called off)(?P<tail>.*)$", re.IGNORECASE | re.DOTALL),
]


def _strip_job_words(who):
    who = re.sub(r"(?:'s)?\s+(?:job|visit|booking|appointment)\b", "", who.strip(), flags=re.IGNORECASE)
    who = re.sub(r"^(?:the\s+)?", "", who, flags=re.IGNORECASE)
    return re.sub(r"(?:'s)$", "", who.strip()).strip(" ,.")


def parse_move(text, now):
    """'move Hazel to Friday at 10', 'move Hazel from Tuesday to Friday'."""
    m = MOVE_RE.match(text or "")
    if not m:
        return None
    parts = re.split(r"\s+(?:to|till|until|until|for)\s+", m.group("rest"), maxsplit=1)
    if len(parts) != 2:
        return {"who": _strip_job_words(m.group("rest")), "from_day": None, "when": None, "had_time": False}
    head, target = parts
    from_day = None
    fm = re.search(r"\s+(?:from|on)\s+(.+)$", head, re.IGNORECASE)
    if fm:
        fw, _, had_day, _ = extract_when(fm.group(1), now)
        if had_day:
            from_day = fw.date()
            head = head[:fm.start()]
    when, _, had_day, had_time = extract_when(target, now, default_hm=(0, 0))
    return {"who": _strip_job_words(head), "from_day": from_day, "when": when if (had_day or had_time) else None,
            "had_day": had_day, "had_time": had_time}


def parse_cancel(text, now):
    for rx in CANCEL_RE:
        m = rx.match(text or "")
        if not m:
            continue
        rest = m.group("rest") + " " + (m.groupdict().get("tail") or "")
        when, left, had_day, _ = extract_when(rest, now)
        who = _strip_job_words(re.sub(r"\s+(?:on|for)$", "", left.strip(), flags=re.IGNORECASE))
        return {"who": who, "day": when.date() if had_day else None}
    return None


REPEAT_RE = re.compile(r"\s(?:every|each)\s+(?P<what>week\s*days?|days?|mornings?|evenings?|nights?|weeks?|months?|"
                       + "|".join(WEEKDAYS) + r")\b", re.IGNORECASE)
REPEAT_TIMES = {"morning": (8, 0), "evening": (18, 0), "night": (20, 0)}


def parse_reminder(text, now):
    """'remind me every evening at 6 to charge the batteries' -> (when, 'charge the batteries', 'daily').

    when is None when no time was given ('remind me to order bark'): that's a
    list item. repeat is none, daily, weekdays, weekly or monthly.
    """
    m = re.match(r"^\s*(?:please\s+)?remind\s+me\s+(?P<rest>.+)$", text or "", re.IGNORECASE | re.DOTALL)
    if not m:
        return None
    rest = " " + m.group("rest") + " "
    repeat, default_hm = "none", (8, 0)
    rm = REPEAT_RE.search(rest)
    if rm:
        what = re.sub(r"\s+", "", rm.group("what").lower()).rstrip("s")
        rest = rest[:rm.start()] + " " + rest[rm.end():]
        if what in ("day", "morning", "evening", "night"):
            repeat = "daily"
            default_hm = REPEAT_TIMES.get(what, (8, 0))
        elif what == "weekday":
            repeat = "weekdays"
        elif what == "week":
            repeat = "weekly"
        elif what == "month":
            repeat = "monthly"
        else:  # "every friday": weekly, starting the next Friday
            repeat = "weekly"
            rest += f" on {what}"
    when, task, _, _ = extract_when(rest, now, default_hm)
    task = re.sub(r"^(?:to|that|about)\s+", "", task, flags=re.IGNORECASE)
    if repeat != "none" and when is None:
        when = datetime.combine(now.date(), datetime.min.time(), tzinfo=TZ).replace(hour=default_hm[0], minute=default_hm[1])
        if when <= now:
            when += timedelta(days=1)
    return when, task or "your reminder", repeat


REPEAT_WORDS = {"daily": "every day", "weekdays": "every weekday", "weekly": "every week", "monthly": "every month"}


BOOK_RE = re.compile(r"^\s*(?:please\s+)?(?:(?:book|schedule|pencil)\s+(?:in\s+)?(?P<rest>.+)|put\s+(?P<rest2>.+?)\s+in(?:\s+(?:for|on))?\s+(?P<when2>.+))$",
                     re.IGNORECASE | re.DOTALL)


def parse_booking(text, now):
    """'book Hazel Tuesday 9am for 3 hours - hedge' -> dict, or None if it isn't a booking."""
    m = BOOK_RE.match(text or "")
    if not m:
        return None
    rest = m.group("rest") or f"{m.group('rest2')} {m.group('when2')}"
    note = None
    split = re.split(r"\s+[-–:]\s+", rest, maxsplit=1)
    if len(split) == 2:
        rest, note = split[0], split[1].strip()
    minutes = None
    dur = re.search(r"\s(?:for\s+)?(\d+(?:[.,]\d+)?|an?|half an?)\s*(hours?|hrs?|h|minutes?|mins?)\b", " " + rest, re.IGNORECASE)
    if dur:
        raw = dur.group(1).lower()
        n = 1 if raw in ("a", "an") else 0.5 if raw.startswith("half") else float(raw.replace(",", "."))
        minutes = round(n if dur.group(2).lower().startswith("m") else n * 60)
        rest = (" " + rest)[:dur.start()] + (" " + rest)[dur.end():]
    when, who, had_day, had_time = extract_when(rest, now, default_hm=(9, 0))
    who = re.sub(r"^(?:for|with|at)\s+|\s+(?:on|at|for|from)$", "", who.strip(), flags=re.IGNORECASE).strip()
    return {"who": who, "when": when, "had_time": had_time, "minutes": minutes, "note": note}


_AMOUNT = r"£\s?(?P<amt>\d{1,6}(?:[.,]\d{1,2})?)"
PAID_RE = [
    re.compile(r"^\s*(?P<who>.+?)\s+(?:has\s+|have\s+|just\s+)?paid(?:\s+(?:me|us|up))?(?:\s+" + _AMOUNT + r")?"
               r"(?:\s+(?:in full|today|cash|in cash|by card|by bank transfer|by transfer|bank transfer|by bacs))*\s*[.!]?\s*$",
               re.IGNORECASE),
    re.compile(r"^\s*(?:got|received|had)\s+" + _AMOUNT + r"\s+(?:from|off)\s+(?P<who>.+?)\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*(?P<who>.+?)'s\s+paid(?:\s+" + _AMOUNT + r")?\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*(?P<who>.+?)\s+(?:has\s+)?(?:transferred|sent|bacs'?d|settled up|settled)(?:\s+(?:me|us))?(?:\s+" + _AMOUNT
               + r")?\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*" + _AMOUNT + r"\s+(?:in\s+)?(?:from|off)\s+(?P<who>.+?)\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*money\s+(?:in\s+)?from\s+(?P<who>.+?)(?:\s*[,:-]?\s*" + _AMOUNT + r")?\s*[.!]?\s*$", re.IGNORECASE),
]


def parse_payment(text):
    for rx in PAID_RE:
        m = rx.match(text or "")
        if m:
            amt = m.groupdict().get("amt")
            return {"who": m.group("who").strip(), "amount": float(amt.replace(",", ".")) if amt else None}
    return None


def parse_materials(text):
    """'£42 bark for Hazel', 'spent £42 on bark for Hazel', 'Hazel: £42 bark'. Returns dict or None."""
    t = (text or "").strip()
    am = re.search(_AMOUNT, t)
    if not am:
        return None
    amount = float(am.group("amt").replace(",", "."))
    rest = (t[:am.start()] + " " + t[am.end():]).strip()
    rest = re.sub(r"^(?:receipt|spent|paid|bought|got|add|added)\b\s*", "", rest, flags=re.IGNORECASE)
    rest = re.sub(r"^(?:on|of|for)\s+", "", rest, flags=re.IGNORECASE).strip(" ,.")
    who = note = None
    m = re.match(r"^(?P<note>.+?)\s+(?:for|at|to|on)\s+(?P<who>[^,.]+?)(?:'s)?(?:\s+(?:bill|invoice|visit))?\s*[.!]?$",
                 rest, re.IGNORECASE)
    if m:
        note, who = m.group("note"), m.group("who")
    else:
        m = re.match(r"^(?P<who>[^:\-–,]+?)\s*[:\-–,]\s*(?P<note>.*)$", rest)
        if m:
            who, note = m.group("who"), m.group("note")
        else:
            note = rest
    note = re.sub(r"^(?:on|of|for)\s+", "", (note or "").strip(), flags=re.IGNORECASE) or "materials"
    return {"amount": amount, "note": note, "who": (who or "").strip() or None}


# ======================================================================
# Local state: reminders, buttons, forwarded updates
# ======================================================================

class State:
    def __init__(self, path):
        self.path = path
        with self.db() as c:
            c.executescript("""
                CREATE TABLE IF NOT EXISTS reminders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, chat_id INTEGER NOT NULL,
                    due_at TEXT NOT NULL, text TEXT NOT NULL, sent INTEGER NOT NULL DEFAULT 0);
                CREATE TABLE IF NOT EXISTS pending (
                    key TEXT PRIMARY KEY, data TEXT NOT NULL, created REAL NOT NULL);
                CREATE TABLE IF NOT EXISTS seen (id TEXT PRIMARY KEY);
                CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT);
                CREATE TABLE IF NOT EXISTS memory (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, kind TEXT NOT NULL,
                    data TEXT, note_id TEXT, created TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS activity (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, at TEXT NOT NULL, text TEXT NOT NULL, undo TEXT);
                CREATE TABLE IF NOT EXISTS goals (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, kind TEXT NOT NULL,
                    data TEXT, created TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'open', note_id TEXT);
                CREATE TABLE IF NOT EXISTS misses (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, at TEXT NOT NULL, asked TEXT NOT NULL, why TEXT NOT NULL);
            """)

    def db(self):
        c = sqlite3.connect(self.path)
        c.row_factory = sqlite3.Row
        return c

    def put(self, data):
        key = secrets.token_urlsafe(6)
        with self.db() as c:
            c.execute("DELETE FROM pending WHERE created < ?", (time.time() - 7 * 86400,))
            c.execute("INSERT INTO pending VALUES(?,?,?)", (key, json.dumps(data), time.time()))
        return key

    def restore(self, key, data):
        """Put back a button that was used but didn't work."""
        with self.db() as c:
            c.execute("INSERT OR REPLACE INTO pending VALUES(?,?,?)", (key, json.dumps(data), time.time()))

    def get(self, key, pop=False):
        with self.db() as c:
            row = c.execute("SELECT data FROM pending WHERE key=?", (key,)).fetchone()
            if row and pop:
                c.execute("DELETE FROM pending WHERE key=?", (key,))
        return json.loads(row["data"]) if row else None

    def kv(self, k, v=None):
        with self.db() as c:
            if v is None:
                row = c.execute("SELECT v FROM kv WHERE k=?", (k,)).fetchone()
                return row["v"] if row else None
            c.execute("INSERT INTO kv VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v", (k, v))


# ======================================================================
# The bot
# ======================================================================

HELP = (
    "I'm your secretary, linked to the CRM. Just talk to me, or send a voice note or photo.\n"
    "Say it however you like, typos and all, and put several jobs in one message if you want.\n\n"
    "Things you can say:\n"
    "• log 3 hours at Hazel's\n"
    "• book Hazel Tuesday 9am for 3 hours\n"
    "• move Hazel to Friday / Hazel cancelled\n"
    "• invoice Hazel\n"
    "• Tom paid £120\n"
    "• remind me at 8 tomorrow to call Hazel\n"
    "• remind me every evening at 6 to charge the batteries\n"
    "• remind me to order bark (no time: it goes on your list)\n"
    "• what did you do today?\n"
    "• what's on tomorrow / this week? · am I free Thursday? · next free day?\n"
    "• when am I next at Hazel's? · when did I last see Hazel?\n"
    "• Hazel's phone number / address\n"
    "• chase Dan and Amy · I didn't get to Sunny today · undo that\n"
    "• book Hazel every 2 weeks on Tuesdays at 9 for 3 hours\n"
    "• add a new client Jane Smith, 12 High St, HP5 1AA, 07700 900123, £35 an hour\n"
    "• change Hazel's rate to £38 an hour\n"
    "• I'm off until 11 Jan\n"
    "• how much did I earn in November? · hours at Hazel's this month? · best clients this year?\n"
    "• log 3 hours at Hazel's and invoice Sunny\n"
    "• quote Hazel for 20m² turf and a day's labour\n"
    "• invoice Jo Smith, 4 hours at £30, general maintenance (a one-off)\n"
    "• a photo of a receipt, no caption: I'll read it\n\n"
    "• send Hazel's invoice · which quotes are waiting? · rates check\n\n"
    "Menu: /today  /tomorrow  /owed  /reminders  /done  /month  /quotes  /rates\n\n"
    "Anything else goes to the team. Start with a name (Ivy, Rowan, Fern, Basil, Sage) to ask one of them.\n"
    "Team updates arrive with the morning and evening messages; urgent ones, new enquiries and missed calls straight away.\n\n"
    "Also: /week  /unbilled  /memory  /goals  /disk  /update"
)

# Light models, so voice notes don't use the app's main chat allowance. Override with GEMINI_VOICE_MODELS.
GEMINI_VOICE_MODELS = [m.strip() for m in os.environ.get(
    "GEMINI_VOICE_MODELS", "gemini-3.5-flash-lite,gemini-3.1-flash-lite").split(",") if m.strip()]

TEAMMATE_RE = re.compile(r"^\s*(?:hey\s+|hi\s+|@)?(?P<name>ivy|rowan|fern|basil|sage)\b\s*[,:\-–!]?\s+(?P<rest>.+)$",
                         re.IGNORECASE | re.DOTALL)

SPEAKERS = {"ivy": "Ivy", "rowan": "Rowan", "fern": "Fern", "basil": "Basil", "sage": "Sage",
            "room": "Team", "assistant": "Assistant"}
ROLES = {"ivy": "Office", "rowan": "Sales", "fern": "Social", "basil": "Books", "sage": "Rota & jobs"}


BRIEFING_REPEATS = re.compile(r"^(?:Morning\.?|Evening\.?|Today: .*|Tomorrow: .*|.*\boverdue on \d+ invoices?\b.*|"
                              r".*\bstill to invoice\b.*)$", re.IGNORECASE)


def drop_briefing_repeats(text):
    """A summary posted after the briefing, without the sentences the briefing already said."""
    sentences = re.split(r"(?<=[.!?])\s+", text.strip())
    kept = [x for x in sentences if not BRIEFING_REPEATS.match(x.strip())]
    return " ".join(kept).strip()


_ACK = (r"(?:thanks?(?: you)?(?: (?:very|so) much)?|thank you|ta|cheers|ok(?:ay)?|k|nice(?: one)?|great|perfect|"
        r"lovely|brilliant|cool|got it|will do|no worries|sound|sorted|legend|good stuff|"
        r"\U0001F44D|\U0001F64F|\U0001F44C|\u2705)")
ACK_RE = re.compile(
    r"^\s*" + _ACK + r"(?:[,!.\s]+" + _ACK + r")?"
    r"(?:,?\s+(?:mate|pal|ivy|rowan|fern|basil|sage|team|all|again))?"
    r"[\s!.,\U0001F44D\U0001F64F\U0001F642\U0001F60A\U0001F44C\u2705]*$",
    re.IGNORECASE)


def is_acknowledgement(text):
    """Short thanks or OK with nothing asked: no reply needed."""
    return bool(text) and len(text) <= 40 and "?" not in text and bool(ACK_RE.match(text))


UNLOGGED_RE = re.compile(
    r"\b(?:un\s?-?logged|not\s+(?:been\s+|yet\s+)?logged|haven'?t\s+(?:been\s+)?logged|missed\s+logging|"
    r"(?:visits|jobs|hours)\s+(?:still\s+)?(?:to|left to)\s+log)\b", re.IGNORECASE)


MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]
AWAY_RE = re.compile(
    r"^\s*(?:i'?m|i am|we'?re|we are)\s+(?:now\s+|going\s+)?(?:off|away|on holiday|on leave|not working|closed|shut)"
    r"(?:\s+(?:work|for christmas|for the holidays))?\s+(?:until|till|til|to|through|up to|back on|back)\s+(?P<when>.+?)[.!]*\s*$",
    re.IGNORECASE)
# "Book me off till the 4th", "I'm off now, not working till the 4th, can you clear the rota"
AWAY2_RE = re.compile(
    r"^\s*(?:(?:please\s+|can you\s+|could you\s+)?(?:book|put|mark)\s+me\s+(?:down\s+)?(?:as\s+)?(?:off|away|on holiday)(?:\s+work)?"
    r"|(?:(?:i'?m|i am)\s+(?:off|away|on holiday)(?:\s+now)?[\s,.]+(?:and\s+)?)?(?:i'?m\s+|i am\s+)?not\s+(?:working|back|in))"
    r"\s+(?:until|till|til)\s+(?P<when>[^,.?!]+?)"
    r"(?:[\s,.]+(?:(?:and|so|please|can you|could you|then)\s+)*(?:clear|remove|cancel|empty|take)\b[^?!.]*"
    r"\b(?:rota|diary|schedule|calendar|jobs|everything)\b[^?!.]*)?[\s.!?]*$", re.IGNORECASE)
TIME_OFF_Q = re.compile(
    r"^\s*(?:what|which|how much)\s+(?:time off|holidays?|days? off|leave)\b(?=.*\b(?:i|i'?ve|me|my)\b)[^?]*\??\s*$"
    r"|^\s*(?:have i got|do i have|have you booked(?: me)?)\s+(?:any\s+)?(?:time off|holidays?|days? off)\b[^?]*\??\s*$"
    r"|^\s*(?:when am i back(?: at work| to work)?|(?:until |till )?when am i off(?: until| till)?|how long am i off(?: for)?"
    r"|am i (?:booked )?off(?: now| work)?)\s*\??\s*$", re.IGNORECASE)
BACK_RE = re.compile(r"^\s*(?:i'?m|i am|we'?re)\s+back(?:\s+(?:at work|to work|now))?[.!]*\s*$", re.IGNORECASE)


def parse_day(words, today):
    """'11th Jan 2027', 'January 11', 'the 11th', 'Monday' -> the date (never in the past)."""
    t = words.lower().replace(",", " ")
    m = re.search(r"(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?([a-z]{3})[a-z]*(?:\s+(\d{4}))?", t) or \
        re.search(r"([a-z]{3})[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s+(\d{4}))?", t)
    if m:
        a, b, year = m.groups()
        day, mon = (a, b) if a.isdigit() else (b, a)
        if mon in MONTHS:
            month = MONTHS.index(mon) + 1
            try:
                d = date(int(year) if year else today.year, month, int(day))
            except ValueError:
                return None
            if not year and d < today:
                d = d.replace(year=d.year + 1)
            return d if d >= today else None
    m = re.search(r"\b(" + "|".join(WEEKDAYS) + r")\b", t)
    if m:
        ahead = (WEEKDAYS.index(m.group(1)) - today.weekday()) % 7 or 7
        return today + timedelta(days=ahead)
    m = re.search(r"\bthe\s+(\d{1,2})(?:st|nd|rd|th)\b", t)
    if m:
        n = int(m.group(1))
        for k in range(0, 3):
            y, mo = today.year + (today.month + k - 1) // 12, (today.month + k - 1) % 12 + 1
            try:
                d = date(y, mo, n)
            except ValueError:
                continue
            if d > today:
                return d
    return None


_DAYWORD = r"(?P<day>today|tonight|tomorrow|this week|next week|" + "|".join(WEEKDAYS) + r")"
Q = lambda rx: re.compile(rx, re.IGNORECASE)
HELP_Q = Q(r"^\s*(?:help|what can you do|what do you do|what can i (?:ask|say)|how do i use (?:you|this)|commands|menu)\s*\??\s*$")
ON_Q = Q(r"^\s*(?:what'?s|what is|whats|what have i got|what'?ve i got|what am i doing|anything|any jobs|jobs|who'?s|who am i (?:seeing|at)|where am i)"
         r"(?:\s+(?:on|booked|in|going on|happening|planned))?(?:\s+(?:for|on))?\s+" + _DAYWORD + r"\s*\??\s*$")
TODAY_Q = Q(r"^\s*(?:what'?s on|whats on|what did i do today|what have i done today|today'?s jobs|my day)\s*\??\s*$")
NEXT_Q = [Q(r"^\s*when(?:'s| is| am i| do i| are we)?\s+(?:i\s+)?(?:next\s+)?(?:at|seeing|going to|visiting|due at|booked (?:in )?(?:at|with|for))\s+"
            r"(?P<who>[^?]+?)(?:'s|s')?(?:\s+next)?\s*\??\s*$"),
          Q(r"^\s*when(?:'s| is)\s+(?P<who>[^?]+?)(?:'s)?\s+next(?:\s+(?:visit|job|booked|due|in))?\s*\??\s*$"),
          Q(r"^\s*next (?:visit|job) (?:at|for|with)\s+(?P<who>[^?]+?)\s*\??\s*$")]
LAST_Q = Q(r"^\s*when did (?:i|we) (?:last )?(?:see|go to|visit|do|work (?:at|for)|cut|go round)\s+(?P<who>[^?]+?)(?:'s|s')?(?:\s+last)?\s*\??\s*$")
FREE_Q = Q(r"^\s*(?:(?:when'?s|when is|what'?s)\s+)?(?:my\s+)?next (?:free|empty) day\s*\??\s*$|^\s*any (?:gaps|free days|space|room|spare days)"
           r"(?:\s+(?:this|next) week)?\s*\??\s*$|^\s*when am i (?:next )?free\s*\??\s*$")
FREE_ON_Q = Q(r"^\s*(?:am i|are we) (?:free|busy|working|booked)\s+(?:on\s+)?(?P<day>tomorrow|" + "|".join(WEEKDAYS) + r")\s*\??\s*$")
OWED_Q = Q(r"^\s*(?:who owes(?: me)?(?: money)?|what am i owed|what'?s owed(?: to me)?|outstanding(?: invoices| money)?|"
           r"any(?:one)? (?:overdue|late payers?|unpaid invoices)|unpaid invoices)\s*\??\s*$")
UNBILLED_Q = Q(r"^\s*(?:what'?s |what is |anything )?(?:not (?:yet )?invoiced|unbilled|ready to (?:invoice|bill)|left to invoice|to invoice|"
               r"still to (?:invoice|bill))(?: yet)?\s*\??\s*$")
REMINDERS_Q = Q(r"^\s*(?:what are |show |list |any )?(?:my )?reminders\s*\??\s*$")
CONTACT_Q = [Q(r"^\s*(?:what'?s|whats|what is|give me|send me|get|find)?\s*(?P<who>[^?]+?)(?:'s|’s|s')\s+"
               r"(?P<what>phone(?: number)?|number|mobile|email(?: address)?|address|postcode)\s*\??\s*$"),
             Q(r"^\s*(?:what'?s |whats |what is )?(?:the )?(?P<what>phone(?: number)?|number|mobile|email(?: address)?|address|postcode)"
               r"\s+(?:for|of)\s+(?P<who>[^?]+?)\s*\??\s*$")]
CHASE_Q = [Q(r"^\s*(?:chase(?: up)?|nudge)\s+(?P<who>[^?]+?)(?:\s+(?:up|about|for|over)(?:\s+(?:payment|paying|the invoice|their invoice|money|the money))?)?\s*[.!]?\s*$"),
           Q(r"^\s*send\s+(?P<who>[^?]+?)\s+a\s+(?:payment\s+)?reminder\s*[.!]?\s*$"),
           Q(r"^\s*(?:send|write)\s+(?:a\s+)?(?:payment\s+)?reminder\s+to\s+(?P<who>[^?]+?)\s*[.!]?\s*$")]
MISSED_Q = [Q(r"^\s*(?:i\s+)?(?:didn'?t|did not|couldn'?t|could not|can'?t|cannot)\s+(?:go to|get to|make it to|do|get round to)\s+"
              r"(?P<who>.+?)(?:'s|s')?(?:\s+(?P<day>today|yesterday))?\s*[.!]?\s*$"),
            Q(r"^\s*(?P<who>.+?)(?:'s|s')?\s+(?:was\s+|got\s+)?(?:missed|rained off|called off|didn'?t happen)(?:\s+(?P<day>today|yesterday))?\s*[.!]?\s*$")]
UNDO_Q = Q(r"^\s*(?:undo|scrap|reverse|take back)(?:\s+(?:that|it|the last(?: one)?|last))?\s*[.!]?\s*$")


_PHONE = r"(?:\+44\s?7\d{3}|07\d{3}|0\d{3,4})\s?\d{3}\s?\d{3,4}"
_EMAIL = r"[\w.+-]+@[\w-]+(?:\.[\w-]+)+"
_POSTCODE = r"\b[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}\b"
_RATE = r"£\s?(?P<amt>\d+(?:\.\d{1,2})?)\s*(?P<per>an? hour|per hour|/\s?h(?:ou)?r?|ph|p/h|hourly|an? visit|per visit|each visit|/\s?visit|a cut|per cut|a time|per time|fixed)?"


def _rate_of(m):
    per = (m.group("per") or "").lower()
    visit = any(w in per for w in ("visit", "cut", "time", "fixed"))
    return {"mode": "fixed" if visit else "hourly", "amount": float(m.group("amt"))}


def past_day(words, today):
    """'4th December', 'Dec 4', 'yesterday', 'Monday', 'the 4th' -> that day, the latest one not after today."""
    t = (words or "").lower().replace(",", " ")
    if re.search(r"\byesterday\b", t):
        return today - timedelta(days=1)
    m = re.search(r"(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?([a-z]{3})[a-z]*(?:\s+(\d{4}))?", t) or \
        re.search(r"\b([a-z]{3})[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?\b(?:\s+(\d{4}))?", t)
    if m:
        a, b, year = m.groups()
        day, mon = (a, b) if a.isdigit() else (b, a)
        if mon in MONTHS:
            try:
                d = date(int(year) if year else today.year, MONTHS.index(mon) + 1, int(day))
            except ValueError:
                return None
            if not year and d > today:
                d = d.replace(year=d.year - 1)
            return d
    m = re.search(r"\b(?:last\s+)?(" + "|".join(WEEKDAYS) + r")\b", t)
    if m:
        return today - timedelta(days=(today.weekday() - WEEKDAYS.index(m.group(1))) % 7 or 7)
    m = re.search(r"\bthe\s+(\d{1,2})(?:st|nd|rd|th)\b", t)
    if m:
        n = int(m.group(1))
        for k in range(0, 3):
            y, mo = today.year + (today.month - k - 1) // 12, (today.month - k - 1) % 12 + 1
            try:
                d = date(y, mo, n)
            except ValueError:
                continue
            if d <= today:
                return d
    return today


_EXTRA_RE = re.compile(
    r"(?:\bplus\b|\+|\band\b|\balso\b|\bwith\b)\s+(?:£\s?(?P<amt2>\d+(?:\.\d{1,2})?)\s*(?:for\s+|of\s+)?(?P<note2>[^£.,;]*)"
    r"|(?P<note1>[^£.,;]*?)\s*(?:\bat\b|\bfor\b|\bof\b|@|=|-|:)?\s*£\s?(?P<amt1>\d+(?:\.\d{1,2})?))",
    re.IGNORECASE)
PRICED_VISIT_RE = re.compile(
    r"^\s*(?:please\s+)?(?:(?:can|could|will) you\s+)?(?:please\s+)?(?:add|log|record|put in|put)\s+(?:in\s+)?(?:an?\s+|the\s+)?"
    r"(?P<what>[a-z][a-z ,&/'-]*?\s+)?(?:visit|job|day)\s+(?:for|at|to|with)\s+(?P<rest>.+?)\s*[.!]?\s*$",
    re.IGNORECASE | re.DOTALL)


def parse_priced_visit(text, today):
    """'add a hedge cutting visit for Sunny, full day £350, plus waste removed at £60, 4th December' -> fields.

    Work already done at a price given in the message (so not a booking). None unless there's a £ amount."""
    m = PRICED_VISIT_RE.match(text or "")
    if not m or "£" not in m.group("rest"):
        return None
    rest = m.group("rest")
    who = re.split(r"[,.;:]|\s+(?:full|half|whole)\s+day\b|\s+£|\s+(?:on|for|at|last|yesterday|today)\b|\s+\d", rest, 1)[0].strip()
    who = re.sub(r"(?:'s|’s|s')$", "", who).strip()
    extras, spans = [], []
    for e in _EXTRA_RE.finditer(rest):
        amt = e.group("amt1") or e.group("amt2")
        note = (e.group("note1") if e.group("amt1") else e.group("note2")) or ""
        note = re.sub(r"\b(?:at|for|of)\s*$", "", note.strip(), flags=re.IGNORECASE).strip()
        note = re.sub(r"\s+(?:on\s+)?(?:the\s+)?(?:\d{1,2}(?:st|nd|rd|th)?(?:\s+(?:of\s+)?[a-z]+)?|yesterday|today|(?:last\s+)?(?:"
                      + "|".join(WEEKDAYS) + r"))$", "", note, flags=re.IGNORECASE).strip()
        extras.append((note[:1].upper() + note[1:] if note else "Extras", float(amt)))
        spans.append(e.span())
    main = next((a for a in re.finditer(r"£\s?(\d+(?:\.\d{1,2})?)", rest)
                 if not any(x <= a.start() < y for x, y in spans)), None)
    if not main or not who:
        return None
    low = rest.lower()
    hm = re.search(r"(\d+(?:\.\d+)?)\s*(?:h|hrs?|hours?)\b", low)
    hours = float(hm.group(1)) if hm else 8.0 if re.search(r"\b(?:full|whole)\s+day\b", low) else \
        4.0 if re.search(r"\bhalf\s+(?:a\s+)?day\b", low) else 0.0
    what = (m.group("what") or "").strip(" ,")
    if what.lower() in ("a", "an", "the", "new"):
        what = ""
    span = "full day" if re.search(r"\b(?:full|whole)\s+day\b", low) else "half day" if "half" in low and "day" in low else ""
    description = ", ".join(x for x in (what[:1].upper() + what[1:] if what else "", span) if x) or None
    return {"who": who, "amount": float(main.group(1)), "hours": hours, "day": past_day(rest, today),
            "extras": extras, "description": description}


def parse_new_client(text):
    """'add a new client Jane Smith, 12 High St, HP5 1AA, 07700 900123, £35/h' -> fields, or None."""
    m = re.match(r"^\s*(?:please\s+)?(?:add|new|create|set up)\s+(?:a\s+)?(?:new\s+)?client\s*[:,-]?\s+(?P<rest>.+?)\s*[.!]?\s*$",
                 text or "", re.IGNORECASE | re.DOTALL)
    if not m:
        return None
    rest = m.group("rest")
    out = {"name": None, "address": None, "phone": None, "email": None, "rate": None}
    e = re.search(_EMAIL, rest)
    if e:
        out["email"] = e.group(0)
        rest = rest.replace(e.group(0), " ")
    ph = re.search(_PHONE, rest)
    if ph:
        out["phone"] = re.sub(r"\s+", " ", ph.group(0)).strip()
        rest = rest.replace(ph.group(0), " ")
    r = re.search(_RATE, rest, re.IGNORECASE)
    if r:
        out["rate"] = _rate_of(r)
        rest = rest.replace(r.group(0), " ")
    parts = [x.strip(" .;") for x in re.split(r"[,\n]|\s+-\s+", rest)]
    parts = [x for x in parts if x and not re.fullmatch(r"(?:phone|mobile|tel|email|rate|at|of|on)\s*:?", x, re.IGNORECASE)]
    parts = [re.sub(r"^(?:called|named|name|at|lives at|address)\s*:?\s+", "", x, flags=re.IGNORECASE) for x in parts]
    if not parts:
        return None
    out["name"] = parts[0][:80]
    if len(parts) > 1:
        out["address"] = ", ".join(parts[1:])[:300]
    if out["address"]:
        out["address"] = re.sub(_POSTCODE, lambda x: x.group(0).upper(), out["address"], flags=re.IGNORECASE)
    return out


RATE_RES = [
    re.compile(r"^\s*(?:change|set|update|make|put)\s+(?P<who>.+?)(?:'s|s')?\s+(?:hourly\s+)?(?:rate|price|charge)\s+(?:to|at|as)\s+" + _RATE + r"\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*(?P<who>.+?)(?:'s|s')?\s+(?:hourly\s+)?(?:rate|price)\s+(?:is\s+)?(?:now\s+|going up to\s+|goes up to\s+)?" + _RATE + r"\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*(?:put|move|bump|take)\s+(?P<who>.+?)\s+(?:up|down)\s+to\s+" + _RATE + r"\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*charge\s+(?P<who>.+?)\s+" + _RATE + r"\s*(?:from now on)?\s*[.!]?\s*$", re.IGNORECASE),
    re.compile(r"^\s*(?P<who>.+?)\s+(?:is|are)\s+(?:now\s+|going to be\s+)" + _RATE + r"\s*[.!]?\s*$", re.IGNORECASE),
]


def parse_rate_change(text):
    for rx in RATE_RES:
        m = rx.match(text or "")
        if m:
            return {"who": m.group("who").strip(), **_rate_of(m)}
    return None


REPEAT_BOOK_RE = re.compile(
    r"\b(?:every|each)\s+(?P<n>other|2|two|3|three|4|four)?\s*(?P<unit>weeks?|fortnight|months?|quarter)\b|\b(?P<adj>weekly|fortnightly|monthly|quarterly)\b",
    re.IGNORECASE)
SERIES_COUNT = 12


def parse_series(text, now):
    """'book Hazel every Tuesday 9am for 3 hours', 'put Tom in every 2 weeks on Mondays' -> booking + repeat."""
    if not re.match(r"^\s*(?:please\s+)?(?:book|put|add|schedule|pencil)\b", text or "", re.IGNORECASE):
        return None
    freq, t = None, text
    m = REPEAT_BOOK_RE.search(t)
    wd_every = re.search(r"\b(?:every|each)\s+(" + "|".join(WEEKDAYS) + r")s?\b", t, re.IGNORECASE)
    if m:
        n = (m.group("n") or "").lower()
        unit = (m.group("unit") or m.group("adj") or "").lower()
        if unit.startswith("fortnight"):
            freq = "fortnightly"
        elif unit.startswith("quarter"):
            freq = "quarterly"
        elif unit.startswith("week"):
            freq = {"": "weekly", "other": "fortnightly", "2": "fortnightly", "two": "fortnightly",
                    "4": "four_weekly", "four": "four_weekly"}.get(n)
        elif unit.startswith("month"):
            freq = {"": "monthly", "3": "quarterly", "three": "quarterly"}.get(n)
        t = t[:m.start()] + " " + t[m.end():]
    elif wd_every:
        freq = "weekly"
        t = t[:wd_every.start()] + " " + wd_every.group(1) + " " + t[wd_every.end():]
    if not freq:
        return None
    t = re.sub(r"\b(" + "|".join(WEEKDAYS) + r")s\b", r"\1", t, flags=re.IGNORECASE)
    # "every month on the 5th": the next 5th, as a date the booking reader knows
    nth = re.search(r"\b(?:on\s+)?the\s+(\d{1,2})(?:st|nd|rd|th)\b", t, re.IGNORECASE)
    if nth:
        d = parse_day(nth.group(0), now.date())
        if d:
            t = t[:nth.start()] + f" on {d.day} {MONTHS[d.month - 1].title()} " + t[nth.end():]
    t = re.sub(r"^\s*(?:please\s+)?(?:put|add|schedule|pencil)\b", "book", t, flags=re.IGNORECASE)
    t = re.sub(r"\s+in\s+(?=on\b|(?:" + "|".join(WEEKDAYS) + r")\b)", " ", t, flags=re.IGNORECASE)
    b = parse_booking(re.sub(r"\s+", " ", t).strip(), now)
    if not b or not b.get("who"):
        return None
    b["who"] = re.sub(r"\s+in$", "", b["who"].strip(), flags=re.IGNORECASE)
    return {**b, "repeat": freq}


FREQ_WORDS = {"weekly": "every week", "fortnightly": "every 2 weeks", "four_weekly": "every 4 weeks",
              "monthly": "every month", "quarterly": "every 3 months"}


def series_dates(first, freq, count=SERIES_COUNT):
    """The run's start times: [first] then every week, fortnight, 4 weeks, month or quarter."""
    out = []
    for i in range(count):
        if freq in ("weekly", "fortnightly", "four_weekly"):
            out.append(first + timedelta(days={"weekly": 7, "fortnightly": 14, "four_weekly": 28}[freq] * i))
        else:
            months = i * (3 if freq == "quarterly" else 1)
            y, mo = first.year + (first.month - 1 + months) // 12, (first.month - 1 + months) % 12 + 1
            nxt = date(y + (mo // 12), mo % 12 + 1, 1)
            last = (nxt - timedelta(days=1)).day
            out.append(first.replace(year=y, month=mo, day=min(first.day, last)))
    return out


def bold_html(text):
    """A helper's message as Telegram HTML: escaped, with **bold** shown bold, never as asterisks."""
    out = esc(text)
    return re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", out)


def needs_you_now(row):
    """Urgent posts, new enquiries and missed calls go straight to Telegram."""
    if row.get("urgent"):
        return True
    return any((a or {}).get("type") in ("enquiry", "enquiry_reply", "text_back")
               and not (a or {}).get("done") for a in row.get("actions") or [])


class Secretary:
    @property
    def updates_mode(self):
        mode = env("TEAM_UPDATES", "bundle").strip().lower()
        off = lambda v: not v or v == "off"
        if mode != "instant" and off(getattr(self, "briefing", None)) and off(getattr(self, "eod", None)):
            return "instant"
        return "instant" if mode == "instant" else "bundle"

    def __init__(self):
        self.allowed = {int(x) for x in env("ALLOWED_USER_IDS", "").split(",") if x.strip()}
        data_dir = Path(env("DATA_DIR", "secretary_data"))
        data_dir.mkdir(parents=True, exist_ok=True)
        os.chmod(data_dir, 0o700)
        self.state = State(data_dir / "state.db")
        self.sb = Supabase(
            env("SUPABASE_URL", required=True), env("SUPABASE_ANON_KEY", required=True),
            env("CRM_EMAIL", required=True), env("CRM_PASSWORD"), env("SUPABASE_SERVICE_ROLE_KEY"),
            data_dir,
        )
        self.crm = Crm(self.sb, self.state)
        self.groq = env("GROQ_API_KEY")
        self.gemini = env("GEMINI_API_KEY")
        self.briefing = env("BRIEFING_TIME", "07:00")
        self.eod = env("END_OF_DAY_TIME", "18:00")
        self.weekly = env("WEEKLY_SUMMARY_TIME", "17:00")
        self.monthly = env("MONTHLY_SUMMARY_TIME", "08:00")
        # As the app's tax pot: 20% income tax + 6% Class 4, always enough.
        try:
            self.tax_percent = float(env("TAX_RESERVE_PERCENT", "26") or 0)
        except ValueError:
            self.tax_percent = 26.0
        self.chase_after = env("CHASE_AFTER_DAYS", "7")
        self.weather = Weather(self.sb.http, self.state, env("HOME_POSTCODE"))
        self.crm_failures = 0
        self._crm_prefs = None

    # ---- plumbing ----

    def ok(self, update: Update):
        u = update.effective_user
        return (u and u.id in self.allowed
                and update.effective_chat and update.effective_chat.type == ChatType.PRIVATE)

    @staticmethod
    async def send(target, text, buttons=None, html=False):
        """Reply in chunks Telegram accepts. html: text is already escaped Telegram HTML (kept whole)."""
        markup = InlineKeyboardMarkup(buttons) if buttons else None
        if html:
            await target(text, reply_markup=markup, parse_mode="HTML")
            return
        chunks = [text[i:i + 3900] for i in range(0, len(text), 3900)] or [""]
        for i, chunk in enumerate(chunks):
            await target(chunk, reply_markup=markup if i == len(chunks) - 1 else None)

    async def fail(self, update, e):
        log.exception("Failed")
        msg = plain_error(e)
        self.missed(update.effective_message.text or "", msg)
        msg = msg[:1].lower() + msg[1:]
        if is_blip(e):
            msg += ". Check /done before asking again, in case it went through"
        await self.say(update.effective_message, f"Sorry, {msg.rstrip('.')}.")

    def missed(self, asked, why):
        """Something he asked for that didn't happen: kept for Friday's list."""
        try:
            with self.state.db() as c:
                c.execute("INSERT INTO misses(at,asked,why) VALUES(?,?,?)",
                          (datetime.now(TZ).isoformat(timespec="minutes"), " ".join((asked or "").split())[:160],
                           " ".join((why or "").split())[:200]))
                c.execute("DELETE FROM misses WHERE id NOT IN (SELECT id FROM misses ORDER BY id DESC LIMIT 200)")
        except sqlite3.Error:
            log.warning("Couldn't note a miss", exc_info=True)

    def note_cant(self, asked, row):
        content = row.get("content") or ""
        if says_cant(content):
            self.missed(asked, content)

    def misses_text(self, since_id=0):
        """(text, last id) for what couldn't be done since then; text is '' when nothing."""
        with self.state.db() as c:
            rows = c.execute("SELECT * FROM misses WHERE id>? ORDER BY id", (since_id,)).fetchall()
        if not rows:
            return "", since_id
        seen = {}
        for r in rows:
            n, _ = seen.get(norm(r["asked"]), (0, None))
            seen[norm(r["asked"])] = (n + 1, r)
        lines = [f"• “{r['asked'] or '?'}”" + (f" (×{n})" if n > 1 else "") + f"\n   {r['why'][:110]}"
                 for n, r in list(seen.values())[-12:]]
        more = f"\n…and {len(seen) - 12} more" if len(seen) > 12 else ""
        return "🧩 Things I couldn't do for you:\n" + "\n".join(lines) + more, rows[-1]["id"]

    def owner_chat(self):
        v = self.state.kv("owner_chat")
        return int(v) if v else (min(self.allowed) if self.allowed else None)

    # ---- commands ----

    async def cmd_start(self, update, context):
        if not self.ok(update):
            await update.effective_message.reply_text(
                "This is a private assistant. If it's yours, add your id to ALLOWED_USER_IDS (send /whoami).")
            return
        self.state.kv("owner_chat", str(update.effective_chat.id))
        await update.message.reply_text(HELP)

    async def cmd_whoami(self, update, context):
        u = update.effective_user
        await update.message.reply_text(f"{u.full_name}: {u.id}")

    async def cmd_simple(self, update, context, make):
        if not self.ok(update):
            return
        try:
            await update.message.reply_text(await make())
        except Exception as e:
            await self.fail(update, e)

    async def cmd_today(self, update, context):
        await self.cmd_simple(update, context, lambda: self.crm.day_text(datetime.now(TZ).date(), "Today"))

    async def cmd_tomorrow(self, update, context):
        await self.cmd_simple(update, context,
                              lambda: self.crm.day_text(datetime.now(TZ).date() + timedelta(days=1), "Tomorrow"))

    async def cmd_week(self, update, context):
        back = 1 if context.args and context.args[0].lower().startswith("last") else 0
        await self.cmd_simple(update, context, lambda: self.crm.week_text(back))

    async def cmd_unbilled(self, update, context):
        await self.cmd_simple(update, context, self.crm.unbilled_text)

    async def cmd_owed(self, update, context):
        await self.cmd_simple(update, context, self.crm.owed_text)
        if not self.ok(update):
            return
        try:
            late = await self.crm.overdue_invoices(0)
            business = await self.crm.business_name() if late else ""
            buttons = []
            for inv in late[:8]:
                c = await self.crm.client(inv["client_id"])
                if not c:
                    continue
                draft = self.crm.chase_text(c, inv, business, await self.crm.invoice_url(inv["id"]))
                wa = whatsapp_button(c.get("phone"), draft, f"💬 Chase {c['name']}")
                if wa:
                    buttons.append([wa])
            if buttons:
                await update.message.reply_text("Chase on WhatsApp (opens their chat with a polite reminder):",
                                                reply_markup=InlineKeyboardMarkup(buttons))
        except Exception:
            log.warning("Couldn't build chase buttons", exc_info=True)

    async def cmd_invoice(self, update, context):
        if not self.ok(update):
            return
        who = " ".join(context.args).strip()
        if not who:
            await update.message.reply_text("Who for? e.g. /invoice Louisa, or say: invoice Louisa for last month")
            return
        try:
            m = re.match(r"^(?P<who>.+?)(?:\s+(?:for\s+)?(?P<period>this month|last month))?$", who, re.IGNORECASE)
            if not await self.start_invoice(update.message, m.group("who"), (m.group("period") or "").lower()):
                await update.message.reply_text(f"I can't find a client called “{who}”.")
        except Exception as e:
            await self.fail(update, e)

    async def add_reminder(self, msg, chat_id, task, when, repeat="none"):
        """Into the shared list (app, widget and here). Only if the CRM can't be reached
        does a timed one fall back to this server's own list."""
        try:
            await self.sb.fn("team", {"action": "reminders", "op": "save", "text": task, "source": "telegram",
                                      "due_at": when.isoformat() if when else "", "repeat": repeat})
        except Exception:
            log.warning("Couldn't save the reminder to the CRM", exc_info=True)
            if not when:
                await msg.reply_text("Sorry, I couldn't reach the CRM to add that. Try again in a minute.")
                return
            with self.state.db() as c:
                c.execute("INSERT INTO reminders(chat_id, due_at, text) VALUES(?,?,?)",
                          (chat_id, when.isoformat(timespec="minutes"), task))
        if not when:
            self.did(f"Added to reminders: {task}")
            await msg.reply_text(f"📝 Added to your reminders: {task}\nIt's on the app's widget too. Tick it off there or with /reminders.")
            return
        every = f", {REPEAT_WORDS[repeat]}" if repeat in REPEAT_WORDS else ""
        self.did(f"Reminder set for {when:%a %d %b %H:%M}{every}: {task}")
        await msg.reply_text(f"⏰ I'll remind you {when:%a %d %b at %H:%M}{every}: {task}")

    async def cmd_reminders(self, update, context):
        if not self.ok(update):
            return
        try:
            data = await self.sb.fn("team", {"action": "reminders"})
            shared = data.get("reminders") or []
        except Exception:
            log.warning("Couldn't load reminders", exc_info=True)
            shared = []
        with self.state.db() as c:
            local = c.execute("SELECT * FROM reminders WHERE sent=0 ORDER BY due_at").fetchall()
        if not shared and not local:
            await update.message.reply_text("No reminders. Say \"remind me to…\" to add one.")
            return
        for r in shared:
            due = ""
            if r.get("due_at"):
                at = datetime.fromisoformat(r["due_at"].replace("Z", "+00:00")).astimezone(TZ)
                due = f"{at:%a %d %b %H:%M}" + (f", {REPEAT_WORDS[r['repeat']]}" if r.get("repeat") in REPEAT_WORDS else "") + ": "
            done = self.state.put({"t": "rem_done", "id": r["id"], "text": r["text"]})
            await update.message.reply_text(f"⏰ {due}{r['text']}" if due else f"📝 {r['text']}",
                                            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("✓ Done", callback_data=done)]]))
        for r in local:
            when = datetime.fromisoformat(r["due_at"])
            key = self.state.put({"t": "rm_cancel", "id": r["id"]})
            await update.message.reply_text(f"⏰ {when:%a %d %b %H:%M}: {r['text']}",
                                            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Cancel", callback_data=key)]]))

    async def tick_shared_reminders(self, context):
        """Send each reminder from the shared list once when it's due, with Done and Tomorrow."""
        chat = self.owner_chat()
        if not chat:
            return
        await self._move_local_reminders()
        now = datetime.now(timezone.utc)
        try:
            rows = await self.sb.select("owner_reminders", {
                "select": "id,text,due_at,repeat,notified_at", "done_at": "is.null",
                "due_at": f"lte.{now.isoformat()}", "order": "due_at.asc", "limit": "20"})
        except Exception:
            log.debug("Couldn't check reminders", exc_info=True)
            return
        for r in rows:
            due = datetime.fromisoformat(r["due_at"].replace("Z", "+00:00"))
            sent = r.get("notified_at")
            if sent and datetime.fromisoformat(sent.replace("Z", "+00:00")) >= due:
                continue
            # Send first, then tell the CRM. What's gone is also noted here, so if the CRM
            # can't be told straight away he still only gets it once.
            told = f"rem_told:{r['id']}"
            if self.state.kv(told) != r["due_at"]:
                done = self.state.put({"t": "rem_done", "id": r["id"], "text": r["text"]})
                later = self.state.put({"t": "rem_later", "id": r["id"], "text": r["text"],
                                        "due_at": r["due_at"], "repeat": r.get("repeat") or "none"})
                every = f"\n({REPEAT_WORDS[r['repeat']]})" if r.get("repeat") in REPEAT_WORDS else ""
                try:
                    await context.bot.send_message(chat, f"⏰ {r['text']}{every}", reply_markup=InlineKeyboardMarkup([[
                        InlineKeyboardButton("✓ Done", callback_data=done),
                        InlineKeyboardButton("Tomorrow", callback_data=later)]]))
                except TelegramError as e:
                    if is_blip(e):
                        log.warning("Couldn't send a reminder, will try again: %r", e)
                    else:
                        log.exception("Reminder failed")
                    continue
                self.state.kv(told, r["due_at"])
            try:
                await self.sb.rest("PATCH", "owner_reminders", params={"id": f"eq.{r['id']}"},
                                   body={"notified_at": now.isoformat()}, prefer="return=minimal")
            except Exception:
                log.warning("Couldn't mark reminder sent", exc_info=True)

    async def _move_local_reminders(self):
        """Once: reminders set before the shared list existed move into it."""
        if self.state.kv("reminders_moved"):
            return
        with self.state.db() as c:
            rows = c.execute("SELECT * FROM reminders WHERE sent=0").fetchall()
        for r in rows:
            try:
                when = datetime.fromisoformat(r["due_at"])
                if when.tzinfo is None:
                    when = when.replace(tzinfo=TZ)
                await self.sb.fn("team", {"action": "reminders", "op": "save", "text": r["text"],
                                          "source": "telegram", "due_at": when.isoformat(), "repeat": "none"})
                with self.state.db() as c:
                    c.execute("DELETE FROM reminders WHERE id=?", (r["id"],))
            except Exception:
                log.warning("Couldn't move a reminder yet", exc_info=True)
                return
        self.state.kv("reminders_moved", "1")

    # ---- messages ----

    async def on_text(self, update, context):
        if not self.ok(update):
            return
        await self.handle_text(update, context, update.message.text)

    async def handle_text(self, update, context, text):
        msg = update.effective_message
        self.state.kv("owner_chat", str(update.effective_chat.id))
        # "I'm off until 11 Jan": holiday mode, handled here, not by the team.
        if await self.handle_away(msg, text):
            return
        # "Thanks", "cheers", "ok": a 👍 on the message, not a chat with the team.
        if is_acknowledgement(text):
            try:
                await msg.set_reaction("👍")
            except Exception:
                log.debug("Couldn't react", exc_info=True)
            return
        try:
            # A photo waiting for a client name?
            waiting = self.state.kv("photo_waiting")
            if waiting:
                self.state.kv("photo_waiting", "")
                if await self.photo_for_name(msg, waiting, text):
                    return

            # "Ivy, any emails?" goes straight to Ivy's own thread.
            mate = TEAMMATE_RE.match(text)
            if mate and mate.group("rest").strip():
                await self.ask_team(update, context, mate.group("rest").strip(), helper=mate.group("name").lower())
                return

            # After "Not that": what he says next, if it's a known wording, is what he meant.
            correcting = self.state.kv("correcting")
            if correcting:
                self.state.kv("correcting", "")
                if await self.try_known(update, context, msg, text):
                    self.learn(correcting, [text])
                    await msg.reply_text(f"🧠 Got it. Next time “{correcting}” means that.")
                    return

            recent = self.recent_said(text)
            if await self.do_them(msg, text):
                return
            # Several jobs in one message: the interpreter splits them first, as the
            # parsers below would read "log 3h at Hazel and invoice Sunny" as one.
            if looks_multi(text) and await self.route_with_ai(update, context, msg, text, recent):
                return
            if await self.try_known(update, context, msg, text):
                return
            # Not a phrasing the parsers know: have it reworded into one, or answered
            # from the figures, before handing it to the team.
            if await self.route_with_ai(update, context, msg, text, recent):
                return
            await self.ask_team(update, context, text)
        except Exception as e:
            await self.fail(update, e)

    def recent_said(self, text):
        """The owner's last few messages before this one (for "and her too"), and this one saved."""
        try:
            recent = json.loads(self.state.kv("recent_said") or "[]")
        except ValueError:
            recent = []
        self.state.kv("recent_said", json.dumps((recent + [text[:300]])[-4:]))
        return recent

    async def do_them(self, msg, text):
        """"Raise them all": everyone on the list he was shown, after a Do it. With no
        such list lately, show the current one first, so "them" is never a guess."""
        m = THEM_RE.match(text)
        if not m:
            return False
        commands = them_commands(text, self.last_answer())
        if not commands:
            now_list = await (self.crm.unbilled_text() if m.group("inv") else self.crm.owed_text())
            await self.send(msg.reply_text, now_list)
            commands = them_commands(text, now_list)
            if not commands:
                if listed_names(now_list):
                    await msg.reply_text("Which ones? Say their names, or \"all of them\".")
                return True
        await self.ask_do_it(msg, text, commands)
        return True

    async def ask_do_it(self, msg, text, commands):
        go = self.state.put({"t": "route_do", "text": text, "commands": commands})
        nope = self.state.put({"t": "route_no", "text": text})
        await msg.reply_text("🧠 Reading that as:\n" + "\n".join(f"• {c}" for c in commands),
                             reply_markup=InlineKeyboardMarkup([[
                                 InlineKeyboardButton("✓ Do it", callback_data=go),
                                 InlineKeyboardButton("✗ Not that", callback_data=nope)]]))

    def last_answer(self):
        """The bot's last list of clients or figures, if under half an hour old."""
        at, text = self.crm.last_list
        return text if time.time() - at < 1800 else ""

    # -- learning his wordings --

    def learned(self):
        try:
            saved = json.loads(self.state.kv("route_examples") or "[]")
        except ValueError:
            return []
        return [e for e in saved if not points_elsewhere(e["text"], e["commands"])]

    def learn(self, text, commands):
        """Remember that this wording meant these commands (he confirmed it)."""
        key = norm(text)
        if not key or not commands or points_elsewhere(text, commands):
            return
        kept = [e for e in self.learned() if norm(e["text"]) != key]
        kept.append({"text": text.strip()[:300], "commands": [c[:300] for c in commands][:6]})
        self.state.kv("route_examples", json.dumps(kept[-60:]))

    def learned_for(self, text):
        key = norm(text)
        return next((e["commands"] for e in reversed(self.learned()) if norm(e["text"]) == key), None)

    async def route_with_ai(self, update, context, msg, text, recent):
        """The interpreter (the bot-route function): any wording into this bot's own
        commands, run one by one through the same parsers, confirmations and Undo.
        Anything that would change the CRM waits for a Do it tap, unless he's
        confirmed that wording before. False when it has nothing for the bot, so
        the team gets the message."""
        if len(text.strip()) < 4:
            return False
        known = self.learned_for(text)
        if known:
            route = {"steps": [{"command": c} for c in known]}
        else:
            try:
                names = [c["name"] for c in await self.crm.clients() if c.get("active", True)]
                route = await asyncio.wait_for(self.sb.fn("bot-route", {
                    "text": text, "today": datetime.now(TZ).date().isoformat(),
                    "clients": names, "recent": recent_for(text, recent, self.last_answer()), "examples": self.learned()[-25:],
                    "last_answer": self.last_answer()[:1200],
                }), timeout=25)
            except Exception:
                log.warning("Interpreter unavailable", exc_info=True)
                return False
        question = (route.get("question") or "").strip()
        if question:
            await msg.reply_text(question)
            return True
        steps = [st for st in route.get("steps") or [] if isinstance(st, dict)][:6]
        if not known:
            steps = keep_to_list(text, steps, self.last_answer(), names)
        commands = [st["command"].strip() for st in steps if isinstance(st.get("command"), str) and st["command"].strip()]
        # Rewording a message into itself would only fail the same way again.
        if not steps or (len(steps) == 1 and commands and norm(commands[0]) == norm(text)):
            return False

        done = 0
        for st in steps:
            if isinstance(st.get("stats"), dict):
                q = st["stats"]
                await msg.reply_text(await self.crm.stats_text(
                    q.get("metric"), q.get("from"), q.get("to"), q.get("client")))
                done += 1
            elif isinstance(st.get("quote"), dict):
                await self.start_quote(msg, st["quote"])
                done += 1
            elif isinstance(st.get("one_off"), dict):
                await self.start_one_off(msg, st["one_off"])
                done += 1
        if not commands:
            return done > 0

        listing = "\n".join(f"• {c}" for c in commands)
        if known or not steps_need_ok(commands):
            await msg.reply_text(("🧠 Like last time:\n" if known else "🧠 Reading that as:\n") + listing)
            for c in commands:
                if await self.try_known(update, context, msg, c):
                    done += 1
                else:
                    self.missed(text, f"couldn't do “{c}”")
                    await msg.reply_text(f"I couldn't do “{c}”. Try it in other words?")
            return True
        await self.ask_do_it(msg, text, commands)
        return True

    async def cmd_month(self, update, context):
        if not self.ok(update):
            return
        try:
            await update.message.reply_text(await self.crm.month_text(datetime.now(TZ).date(), self.tax_percent))
        except Exception as e:
            await self.fail(update, e)

    async def run_routed(self, update, context, msg, data):
        """Do it: run what the interpreter read, and remember the wording."""
        await msg.edit_text(f"{msg.text}\n✓ Doing it")
        ran = data.setdefault("ran", [])
        press = PRESS.get()
        first = data.get("next", 0)
        for n, c in enumerate(data["commands"][first:], first):
            data["next"] = n  # if this one fails, trying again starts here
            if press:
                press.key, press.made, press.changed = f"{press.key.split('#')[0]}#{n}", 0, False
            if await self.try_known(update, context, msg, c):
                ran.append(c)
            else:
                self.missed(data["text"], f"couldn't do “{c}”")
                await msg.reply_text(f"I couldn't do “{c}”. Try it in other words?")
        if ran and len(ran) == len(data["commands"]):
            self.learn(data["text"], ran)

    # -- rates check and quote follow-ups --

    async def rates_text(self, send):
        going, low = await self.crm.rates_check()
        if not low:
            await send("💷 Rates check: every regular hourly client is on your going rate"
                       + (f" ({money(going)}/h)." if going else ".") + " Nothing to change.")
            return
        start = (datetime.now(TZ).date().replace(day=1) + timedelta(days=62)).replace(day=1)
        await send(f"💷 Rates check. Your newest clients pay {money(going)}/h, so these are worth a look. "
                   f"A rise of up to 8% at a time, from {start:%-d %B} (a month's notice):")
        for row in low[:8]:
            c = row["client"]
            extra = (row["new"] - row["rate"]) * row["hours_year"]
            text = (f"• {c['name']}: {money(row['rate'])}/h → {money(row['new'])}/h"
                    f" (about {money(extra)} a year at their usual hours)")
            await send(text, reply_markup=InlineKeyboardMarkup([[
                InlineKeyboardButton("Message them", callback_data=self.state.put(
                    {"t": "rate_msg", "client": c["id"], "new": row["new"], "from": f"{start:%-d %B}"})),
                InlineKeyboardButton(f"Set {money(row['new'])}", callback_data=self.state.put(
                    {"t": "rate_set", "client": c["id"], "new": row["new"]}))]]))

    async def quote_followups(self, bot, chat, force=False):
        """Quotes a week old with no answer: a nudge ready for WhatsApp, and Yes/No to
        record what they said. Accepted quotes with nothing booked: offer to book."""
        today = datetime.now(TZ).date()
        business = await self.crm.business_name()
        sent = 0
        for q in await self.crm.quotes_waiting(days=0 if force else 7):
            snooze = self.state.kv(f"qn:{q['id']}")
            if not force and snooze and date.fromisoformat(snooze) > today:
                continue
            first = (q.get("contact_name") or "there").split()[0]
            nudge = (f"Hi {first}, just checking you got the quote I sent on "
                     f"{date.fromisoformat(q['sent_on']):%-d %b} ({q['number']}, {money(q['total'])}). Happy to answer "
                     f"any questions or adjust anything. Just let me know if you'd like to go ahead.\nThanks, {business}")
            rows = []
            wa = whatsapp_button(q.get("contact_phone"), nudge, "💬 Nudge on WhatsApp")
            if wa:
                rows.append([wa])
            rows.append([InlineKeyboardButton("✓ They said yes", callback_data=self.state.put(
                             {"t": "qt_yes", "quote": q["id"], "number": q["number"], "client": q.get("client_id")})),
                         InlineKeyboardButton("✗ They said no", callback_data=self.state.put(
                             {"t": "qt_no", "quote": q["id"], "number": q["number"]}))])
            rows.append([InlineKeyboardButton("Ask me in a week", callback_data=self.state.put(
                {"t": "qt_later", "quote": q["id"]}))])
            await bot.send_message(chat, f"💷 Quote {q['number']} for {q['contact_name']} · {money(q['total'])}\n"
                                         f"Sent {q['age']} day{'s' if q['age'] != 1 else ''} ago, no answer yet."
                                         + ("" if wa else f"\n\n{nudge}"),
                                   reply_markup=InlineKeyboardMarkup(rows))
            self.state.kv(f"qn:{q['id']}", (today + timedelta(days=7)).isoformat())
            sent += 1
            if sent >= 5:
                break
        for q in await self.crm.quotes_accepted_unbooked():
            if not force and self.state.kv(f"qb:{q['id']}"):
                continue
            await bot.send_message(chat, f"🎉 {q['contact_name']} said yes to {q['number']} ({money(q['total'])}), "
                                         "and nothing's booked yet.",
                                   reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton(
                                       "Find a day", callback_data=self.state.put(
                                           {"t": "qt_book", "client": q["client_id"], "number": q["number"]}))]]))
            self.state.kv(f"qb:{q['id']}", today.isoformat())
            sent += 1
        if force and not sent:
            await bot.send_message(chat, "No quotes waiting on an answer. 👍")

    @scheduled("followups", "The quote follow-ups")
    async def tick_followups(self, context):
        """Once a day, a little after the briefing: quotes to chase or book."""
        now = datetime.now(TZ)
        h, m = (int(x) for x in (self.briefing if self.briefing and self.briefing != "off" else "07:00").split(":"))
        if (now.hour * 60 + now.minute) < (h * 60 + m + 10) or self.state.kv("followups") == now.date().isoformat():
            return
        self.state.kv("followups", now.date().isoformat())
        chat = self.owner_chat()
        if not chat or now.hour > h + 6 or self.away_until():
            return
        await self.quote_followups(context.bot, chat)

    async def cmd_rates(self, update, context):
        if self.ok(update):
            await self.rates_text(update.message.reply_text)

    async def cmd_quotes(self, update, context):
        if self.ok(update):
            await self.quote_followups(context.bot, update.effective_chat.id, force=True)

    # -- sending invoices from here --

    async def send_panel(self, msg, invoice_id, client_id):
        """Check the PDF, then email it or send it on WhatsApp, without the app."""
        if not invoice_id:
            return
        client = await self.crm.client(client_id) if client_id else None
        rows = [[InlineKeyboardButton("📄 Check the PDF", callback_data=self.state.put(
            {"t": "inv_pdf", "invoice": invoice_id}))]]
        if client and client.get("email"):
            rows.append([InlineKeyboardButton(f"📧 Email it to {client['email']}", callback_data=self.state.put(
                {"t": "inv_email", "invoice": invoice_id, "to": client["email"]}))])
        if client and whatsapp_number(client.get("phone")):
            rows.append([InlineKeyboardButton("💬 Send on WhatsApp", callback_data=self.state.put(
                {"t": "inv_wa", "invoice": invoice_id}))])
        else:
            rows.append([InlineKeyboardButton("🔗 Get a link to send", callback_data=self.state.put(
                {"t": "inv_wa", "invoice": invoice_id}))])
        await msg.reply_text("Send it now, or check it and send it from Billing in the app later:",
                             reply_markup=InlineKeyboardMarkup(rows))

    async def send_invoice_for(self, msg, who):
        """'send Hazel's invoice': her newest draft (or unpaid one), ready to send."""
        found = await self.crm.find_clients(who)
        if not found:
            return False
        client = found[0]
        rows = await self.sb.select("invoices", {
            "select": "id,number,total,status", "client_id": f"eq.{client['id']}",
            "status": "in.(draft,sent)", "order": "created_at.desc", "limit": "1"})
        if not rows:
            await msg.reply_text(f"{client['name']} has no invoice waiting to go. Say “invoice {first_name(client)}” to make one.")
            return True
        inv = rows[0]
        state = "draft" if inv["status"] == "draft" else "already sent, not paid yet"
        await msg.reply_text(f"📄 {inv['number']} for {client['name']} · {money(inv['total'])} ({state})")
        await self.send_panel(msg, inv["id"], client["id"])
        return True

    async def invoice_button(self, msg, data):
        t = data["t"]
        inv = await self.crm.invoice_for_send(data["invoice"])
        if not inv:
            await msg.reply_text("That invoice has gone. It may have been deleted in the app.")
            return
        client = await self.crm.client(inv["client_id"])
        if t == "inv_pdf":
            r = await self.crm.invoice_pdf(inv["id"])
            if not r.get("pdf"):
                await msg.reply_text("I couldn't draw that one. Open it in the app instead.")
                return
            name = re.sub(r"[^A-Za-z0-9_-]", "", inv["number"]) or "invoice"
            await msg.get_bot().send_document(msg.chat_id, document=base64.b64decode(r["pdf"]),
                                              filename=f"{name}.pdf",
                                              caption=f"{inv['number']} · {money(inv['total'])}. Happy with it?")
            await self.send_panel(msg, inv["id"], inv["client_id"])
        elif t == "inv_email":
            await msg.edit_text(f"{msg.text}\n📧 Emailing {data['to']}…")
            r = await self.crm.email_invoice(inv["id"], data.get("request") or new_id())
            if r.get("sent"):
                self.did(f"Emailed {inv['number']} to {r.get('to', data['to'])}")
                await msg.reply_text(f"✓ {inv['number']} emailed to {r.get('to', data['to'])} and marked as sent.")
            else:
                await msg.reply_text(f"Not sent: {r.get('reason') or 'email isn’t set up'}.")
        elif t == "inv_wa":
            r = await self.crm.invoice_pdf(inv["id"])
            url = r.get("url")
            if not url:
                await msg.reply_text(r.get("reason") or "I couldn't make a link for that one.")
                return
            business = await self.crm.business_name()
            hello = f"Hi {first_name(client)}" if client else "Hi"
            text = (f"{hello}, here's your invoice {inv['number']} for {money(inv['total'])}: {url}\n"
                    f"Thanks very much,\n{business}")
            wa = whatsapp_button((client or {}).get("phone"), text, "💬 Open WhatsApp")
            rows = [[wa]] if wa else []
            rows.append([InlineKeyboardButton("✓ I've sent it", callback_data=self.state.put(
                {"t": "inv_sent", "invoice": inv["id"]}))])
            await msg.reply_text(("The message is ready, link and all:" if wa else "Here's the message to send:")
                                 + f"\n\n{text}", reply_markup=InlineKeyboardMarkup(rows))
        elif t == "inv_sent":
            await self.crm.mark_invoice_sent(inv["id"])
            self.did(f"Marked {inv['number']} as sent")
            await msg.edit_text(f"{msg.text}\n✓ Marked as sent. I'll chase it if it goes overdue.")

    # -- one-off invoices: work spelled out in the message, not logged visits --

    async def start_one_off(self, msg, o):
        found = await self.crm.find_clients(o.get("client") or "", strict=True)
        client = found[0] if found else None
        name = client["name"] if client else (o.get("client") or "").strip()
        lines = [{"description": ln["description"], "quantity": float(ln["quantity"]),
                  "unitPrice": float(ln["unit_price"]), "date": ln.get("date")} for ln in o.get("lines") or []]
        if not name or not lines:
            await msg.reply_text("Who's it for, and what's the work and price?")
            return
        vat_rate = await self.crm.vat_rate()
        subtotal = round_js(sum(round_js(ln["quantity"] * ln["unitPrice"]) for ln in lines))
        vat = round_js(subtotal * (vat_rate / 100))
        total = round_js(subtotal + vat)
        head = f"📄 One-off invoice for {name}"
        if not client:
            where = f": {o['address']}" if o.get("address") else ""
            head += f"\n🆕 Not a client yet, so I'll add them{where}"
        body = [head]
        for ln in lines:
            qty = f"{ln['quantity']:g}"
            body.append(f"• {ln['description']}: {qty} × {money(ln['unitPrice'])} = "
                        f"{money(ln['quantity'] * ln['unitPrice'])}"
                        + (f" ({date.fromisoformat(ln['date']):%-d %b})" if ln.get("date") else ""))
        body.append(f"Total {money(total)}" + (f" incl. VAT {money(vat)}" if vat else ""))
        hourly = next((ln["unitPrice"] for ln in lines if ln["quantity"] > 1), 0)
        key = self.state.put({"t": "oneoff_make", "client": client["id"] if client else None, "name": name,
                              "address": o.get("address"), "rate": hourly, "lines": lines, "total": total,
                              "request": new_id()})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text("\n".join(body), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Create draft", callback_data=key),
            InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    async def make_one_off(self, msg, data):
        cid = data.get("client")
        if not cid:
            cid = new_id()
            await self.sb.create("clients", {
                "id": cid, "user_id": self.sb.user_id, "name": data["name"], "address": data.get("address"),
                "billing_mode": "hourly", "hourly_rate": data.get("rate") or 0, "fixed_price": 0,
            })
            self.crm._clients_at = 0
        r = await self.sb.fn("create-invoice", {
            "clientId": cid, "visitIds": [], "lines": data["lines"],
            "expectedTotal": data["total"], "requestId": data["request"],
        }, again=True)
        self.did(f"Draft invoice {r.get('number', '')} for {data['name']} · {money(r.get('total'))}")
        added = "" if data.get("client") else f" {data['name']} is in Clients now."
        await msg.edit_text(f"{msg.text}\n✓ Draft invoice {r.get('number', '')} made.{added}")
        await self.send_panel(msg, r.get("invoiceId"), cid)

    # -- quotes --

    async def start_quote(self, msg, q):
        """A quote read from a message, priced from his rates, to save as a draft."""
        found = await self.crm.find_clients(q.get("client") or "")
        client = found[0] if found else None
        name = client["name"] if client else (q.get("client") or "").strip().title()
        rate = float(client.get("hourly_rate") or 0) if client else 0.0
        items, missing = [], []
        for it in q.get("items") or []:
            price = it.get("unit_price")
            how = ""
            if price is None and it.get("unit") == "hour" and rate:
                price = rate
            elif price is None and it.get("unit") == "day" and rate:
                price, how = round_js(rate * 8), f" (8 h at {money(rate)})"
            desc = it["description"]
            if it.get("unit") in ("hour", "day") and not re.search(r"\b(hour|day)s?\b", desc, re.IGNORECASE):
                desc = f"{desc} ({it['unit']}s)"
            items.append({"description": desc, "quantity": float(it["quantity"]),
                          "unit_price": None if price is None else float(price), "how": how})
            if price is None:
                missing.append(desc)
        if not items:
            await msg.reply_text("What should the quote include?")
            return
        vat_rate = await self.crm.vat_rate()
        subtotal = round_js(sum(i["quantity"] * (i["unit_price"] or 0) for i in items))
        vat = round_js(subtotal * vat_rate / 100)
        lines = [f"📝 Draft quote for {name}" + ("" if client else " (not a client yet)")]
        for i in items:
            qty = f"{i['quantity']:g}"
            if i["unit_price"] is None:
                lines.append(f"• {i['description']} × {qty}: price?")
            else:
                lines.append(f"• {i['description']} × {qty} at {money(i['unit_price'])}{i['how']} = "
                             f"{money(i['quantity'] * i['unit_price'])}")
        lines.append(f"Total {money(subtotal + vat)}" + (f" incl. VAT {money(vat)}" if vat else ""))
        if missing:
            lines.append("⚠️ No price yet for: " + ", ".join(missing) + ". Add it in the app before sending.")
        if q.get("notes"):
            lines.append(f"Notes: {q['notes']}")
        key = self.state.put({"t": "quote_save", "client": client["id"] if client else None, "name": name,
                              "items": [{k: v for k, v in i.items() if k != "how"} for i in items],
                              "notes": q.get("notes"), "vat_rate": vat_rate})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Save draft", callback_data=key),
            InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    async def try_known(self, update, context, msg, text):
        """The phrasings this bot knows, each with its own confirmations and Undo.
        True when one of them took the message."""
        now = datetime.now(TZ)
        if UNLOGGED_RE.search(text):
            await self.show_unlogged(msg, now)
            return True

        if NAME_OFF_RE.match(text):
            self.state.kv("persona", "")
            await msg.reply_text("Back to the team's own names.")
            return True
        nm = NAME_RE.match(text)
        if nm:
            await self.set_persona(msg, nm.group("name"))
            return True
        dn = DONE_RE.match(text)
        if dn:
            await self.show_done(msg.reply_text, (dn.group("day") or "today").lower())
            return True
        gl = GOAL_RE.match(text)
        if gl and (gl.group("g") or gl.group("g2") or "").strip():
            await self.set_goal(msg, (gl.group("g") or gl.group("g2")).strip())
            return True
        rm = REMEMBER_RE.match(text)
        if rm and re.match(r"^to\s", rm.group("fact").strip(), re.IGNORECASE):
            text = "remind me " + rm.group("fact").strip()  # "remember to call Hazel at 3" is a reminder
        elif rm and await self.remember(msg, rm.group("fact")):
            return True
        fg = FORGET_RE.match(text)
        if fg and await self.forget(msg, fg.group("what")):
            return True

        if await self.quick_answer(update, context, msg, text, now):
            return True
        # "I don't work Sundays", "I start at 8" without "remember"
        pref = parse_preference(text)
        if pref and pref.get("kind") in ("days_off", "start") and await self.remember(msg, text):
            return True

        h = parse_hours(text)
        if h and h["who"]:
            if not h.get("loose"):
                await self.log_hours(msg, h)
                return True
            # A loose phrasing only counts when it clearly names a client.
            found = await self.crm.find_clients(h["who"], strict=True)
            if len(found) == 1:
                await self.log_hours(msg, h, client=found[0])
                return True
            if len(found) > 1:
                await self.log_hours(msg, h)
                return True

        mv = parse_move(text, now)
        if mv and mv["who"] and await self.start_move(msg, mv):
            return True

        cx = parse_cancel(text, now)
        if cx and cx["who"] and await self.start_cancel(msg, cx):
            return True

        p = parse_payment(text)
        if p and await self.start_payment(msg, p["who"], p["amount"]):
            return True

        r = parse_reminder(text, datetime.now(TZ))
        if r:
            when, task, repeat = r
            await self.add_reminder(msg, update.effective_chat.id, task, when, repeat)
            return True

        nc = parse_new_client(text)
        if nc and nc["name"]:
            await self.start_new_client(msg, nc)
            return True

        rc = parse_rate_change(text)
        if rc and await self.start_rate_change(msg, rc):
            return True

        pv = parse_priced_visit(text, datetime.now(TZ).date())
        if pv and await self.log_priced_visit(msg, pv):
            return True

        sr = parse_series(text, datetime.now(TZ))
        if sr and await self.start_booking(msg, sr):
            return True

        b = parse_booking(text, datetime.now(TZ))
        if b and b["who"] and await self.start_booking(msg, b):
            return True

        n = NOTE_RE.match(text) or NOTE_ALT_RE.match(text)
        if n and (NOTE_RE.match(text) or await self.crm.find_clients(n.group("who"), strict=True)):
            await self.add_note(msg, n.group("who"), n.group("note").strip())
            return True

        si = SEND_INV_RE.match(text)
        if si and await self.send_invoice_for(msg, (si.group("a") or si.group("b")).strip()):
            return True

        if RATES_Q.match(text):
            await self.rates_text(msg.reply_text)
            return True
        if QUOTES_Q.match(text):
            await self.quote_followups(msg.get_bot(), msg.chat_id, force=True)
            return True

        inv = INVOICE_RE.match(text)
        # "invoice Jo, 4 hours at £30": the work is spelled out, so it's a one-off
        # for the interpreter, not this client's logged visits.
        if inv and re.search(r"£|\d", inv.group("who")):
            inv = None
        if inv and await self.start_invoice(msg, inv.group("who"), (inv.group("period") or "").lower()):
            return True

        mat = parse_materials(text)
        if mat and mat["who"] and await self.start_materials(msg, mat):
            return True

        return False

    async def log_hours(self, msg, h, client=None):
        if not 0 < h["hours"] <= 16:
            await msg.reply_text("Hours should be between 0 and 16.")
            return
        if not client:
            found = await self.crm.find_clients(h["who"])
            if not found:
                await msg.reply_text(f"I can't find a client called “{h['who']}”. Check the name, or add them in the app.")
                return
            if len(found) > 1:
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "hours_pick", "client": c["id"], "hours": h["hours"],
                     "day": h["day"].isoformat(), "note": h["note"]}))] for c in found]
                await msg.reply_text(f"Which {h['who']}?", reply_markup=InlineKeyboardMarkup(rows))
                return
            client = found[0]
        visit_id, amount, job_id = await self.crm.log_visit(client, h["hours"], h["day"], h["note"])
        when = "" if h["day"] == datetime.now(TZ).date() else f" on {h['day']:%a %d %b}"
        extra = " · closed the booked job" if job_id else ""
        extra += await self.double_note(client, h["day"], visit_id)
        key = self.state.put({"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
        self.did(f"Logged {hours_label(h['hours'])} at {client['name']}{when} · {money(amount)}",
                 {"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
        await msg.reply_text(
            f"✓ Logged {hours_label(h['hours'])} at {client['name']}{when} · {money(amount)}{extra}",
            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]),
        )

    async def double_note(self, client, day, visit_id):
        """A warning when the client already had a visit logged that day."""
        try:
            others = await self.crm.same_day_visits(client["id"], day, exclude=visit_id)
        except Exception:
            log.debug("Same-day check failed", exc_info=True)
            return ""
        if not others:
            return ""
        total = sum(float(o["amount"]) for o in others)
        return (f"\n⚠️ There was already a visit logged that day ({money(total)}). "
                "If this one's a double, tap Undo.")

    async def log_priced_visit(self, msg, pv, client=None):
        """Work done at a price given in the message, with any extras (waste, materials) on the same visit."""
        if not client:
            found = await self.crm.find_clients(pv["who"])
            if not found:
                return False  # not a client: let the team have a go
            if len(found) > 1:
                data = {**pv, "day": pv["day"].isoformat(), "t": "pv_pick"}
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put({**data, "client": c["id"]}))]
                        for c in found]
                await msg.reply_text(f"Which {pv['who']}?", reply_markup=InlineKeyboardMarkup(rows))
                return True
            client = found[0]
        extra = round_js(sum(a for _, a in pv["extras"]))
        note = ", ".join(f"{n} {money(a)}" if len(pv["extras"]) > 1 else n for n, a in pv["extras"]) or None
        visit_id, amount, job_id = await self.crm.log_visit(client, pv["hours"], pv["day"], pv["description"],
                                                            amount=pv["amount"], materials=extra, materials_note=note)
        when = "today" if pv["day"] == datetime.now(TZ).date() else f"on {pv['day']:%a %-d %b}"
        what = pv["description"] or "a visit"
        lines = [f"✓ Logged {what[:1].lower() + what[1:]} at {client['name']} {when}", f"• Work: {money(amount)}"]
        lines += [f"• {n}: {money(a)}" for n, a in pv["extras"]]
        if pv["extras"]:
            lines.append(f"Total {money(amount + extra)}, ready to invoice.")
        if job_id:
            lines.append("Closed the booked job.")
        double = await self.double_note(client, pv["day"], visit_id)
        if double:
            lines.append(double.strip())
        undo = {"t": "undo", "visit": visit_id, "job": job_id, "materials": extra}
        self.did(f"Logged {client['name']} {when} · {money(amount + extra)}", undo)
        await msg.reply_text("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Undo", callback_data=self.state.put(undo))]]))
        return True

    async def add_note(self, msg, who, note):
        found = await self.crm.find_clients(who)
        if not found:
            await msg.reply_text(f"I can't find a client called “{who.strip()}”.")
            return
        if len(found) > 1:
            rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                {"t": "note_pick", "client": c["id"], "note": note[:600]}))] for c in found]
            await msg.reply_text("Which client?", reply_markup=InlineKeyboardMarkup(rows))
            return
        await self.crm.add_garden_note(found[0], note)
        self.did(f"Garden note for {found[0]['name']}: {note[:60]}")
        await msg.reply_text(f"📝 Noted on {poss(found[0]['name'])} garden.")

    # ---- materials typed as text ----

    async def start_materials(self, msg, mat, client=None):
        if not client:
            found = await self.crm.find_clients(mat["who"])
            if not found:
                return False
            if len(found) > 1:
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "mat_pick", "client": c["id"], "mat": mat}))] for c in found]
                await msg.reply_text("Which client?", reply_markup=InlineKeyboardMarkup(rows))
                return True
            client = found[0]
        undo = await self.crm.add_materials(client, mat["amount"], mat["note"])
        key = self.state.put({"t": "mat_undo", "undo": undo})
        self.did(f"Added {money(mat['amount'])} of {mat['note']} to {client['name']}", {"t": "mat_undo", "undo": undo})
        await msg.reply_text(
            f"🧾 Added {money(mat['amount'])} of {mat['note']} to {poss(client['name'])} visit today, as materials.",
            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
        return True

    # ---- payments ----

    async def start_payment(self, msg, who, amount, client=None):
        """Returns False if 'who' isn't a client, so the message goes to the team."""
        if not client:
            found = await self.crm.find_clients(who)
            if not found:
                return False
            if len(found) > 1:
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "pay_pick", "client": c["id"], "amount": amount}))] for c in found]
                await msg.reply_text("Who paid?", reply_markup=InlineKeyboardMarkup(rows))
                return True
            client = found[0]
        bills = [b for b in await self.crm.open_invoices(client["id"])
                 if round_js(float(b["total"]) - float(b.get("received") or 0)) > 0]
        if not bills:
            await msg.reply_text(f"{client['name']} has no sent invoices waiting to be paid.")
            return True
        bal = lambda b: round_js(float(b["total"]) - float(b.get("received") or 0))
        if amount is not None:
            exact = [b for b in bills if abs(bal(b) - amount) < 0.005]
            fits = exact or [b for b in bills if bal(b) >= amount]
        else:
            fits = bills
        if not fits:
            listed = ", ".join(b["number"] + " " + money(bal(b)) for b in bills)
            await msg.reply_text(
                f"{money(amount)} is more than any of {poss(client['name'])} invoices "
                f"({listed}). Record it in the app if it covers several.")
            return True
        if len(fits) > 1:
            rows = [[InlineKeyboardButton(f"{b['number']} · {money(bal(b))} left", callback_data=self.state.put(
                {"t": "pay_inv", "client": client["id"], "invoice": b["id"], "amount": amount}))] for b in fits]
            await msg.reply_text(f"Which of {poss(client['name'])} invoices?", reply_markup=InlineKeyboardMarkup(rows))
            return True
        await self.confirm_payment(msg, client, fits[0], amount)
        return True

    async def confirm_payment(self, msg, client, bill, amount):
        balance = round_js(float(bill["total"]) - float(bill.get("received") or 0))
        amount = balance if amount is None else amount
        rest = round_js(balance - amount)
        after = "paid in full" if rest <= 0 else f"{money(rest)} still to pay"
        key = self.state.put({"t": "pay_do", "client": client["id"], "invoice": bill["id"], "number": bill["number"],
                              "pence": int(round(amount * 100)), "expected": int(round(balance * 100)),
                              "request": new_id(), "after": after})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text(
            f"💷 Record {money(amount)} from {client['name']} against {bill['number']}? That leaves it {after}.",
            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Record it", callback_data=key),
                                                InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    # ---- bookings ----

    async def start_booking(self, msg, b, client=None):
        """Returns False if it doesn't name a client, so the message goes to the team."""
        if not client:
            found = await self.crm.find_clients(b["who"])
            if not found:
                return False
            if len(found) > 1:
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "book_pick", "client": c["id"], "b": {**b, "when": b["when"].isoformat() if b["when"] else None}}))]
                    for c in found]
                await msg.reply_text("Book which client?", reply_markup=InlineKeyboardMarkup(rows))
                return True
            client = found[0]
        if not b["when"]:
            await msg.reply_text(f"When for {client['name']}? e.g. book {client['name'].split()[0]} Tuesday 9am for 3 hours")
            return True
        if b["when"] < datetime.now(TZ) - timedelta(minutes=5):
            await msg.reply_text("That time has already gone. Pick a day that's still to come.")
            return True
        minutes = b["minutes"] or await self.crm.usual_minutes(client["id"])
        prefs = self.prefs()
        why_time = None
        if not b["had_time"]:
            h, m = prefs["client_time"].get(client["id"], prefs["start"])
            b = {**b, "when": b["when"].replace(hour=h, minute=m)}
            why_time = ("their usual time" if client["id"] in prefs["client_time"] else "your start time")
        clashes = await self.crm.clashes(b["when"], minutes)
        repeat = b.get("repeat")
        if repeat:
            runs = series_dates(b["when"], repeat)
            lines = [f"🔁 Book {client['name']} {FREQ_WORDS[repeat]} at {b['when']:%H:%M} for {hours_label(minutes / 60)}: "
                     f"{len(runs)} visits, {runs[0]:%a %-d %b} to {runs[-1]:%a %-d %b %Y}?"]
        else:
            lines = [f"📅 Book {client['name']} {b['when']:%a %d %b at %H:%M} for {hours_label(minutes / 60)}?"]
        if why_time:
            lines.append(f"(No time given, so {why_time}.)")
        lines += self.pref_warnings(client, b["when"])
        if not b["minutes"]:
            lines.append("(Length from their last job.)")
        if b.get("note"):
            lines.append(f"Note: {b['note']}")
        for j, js in clashes:
            other = await self.crm.client(j["client_id"])
            lines.append(f"⚠️ Clashes with {other['name'] if other else 'another job'} at {js:%H:%M} "
                         f"({hours_label(j['duration_minutes'] / 60)}).")
        warn = await self.weather.for_job(client.get("address"), b["when"], minutes)
        if warn:
            lines.append(warn)
        key = self.state.put({"t": "series_do" if repeat else "book_do", "client": client["id"],
                              "when": b["when"].isoformat(), "minutes": minutes, "note": b.get("note"),
                              "repeat": repeat})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Book it" if not clashes else "Book anyway", callback_data=key),
            InlineKeyboardButton("Cancel", callback_data=cancel)]]))
        return True

    # ---- moving and cancelling jobs ----

    async def _pick_client(self, msg, who, kind, extra):
        """One clear client, or buttons to choose (returns None), or False if nobody matches."""
        found = await self.crm.find_clients(who)
        if not found:
            return False
        if len(found) > 1:
            rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                {"t": kind, "client": c["id"], **extra}))] for c in found]
            await msg.reply_text("Which client?", reply_markup=InlineKeyboardMarkup(rows))
            return None
        return found[0]

    async def start_move(self, msg, mv, client=None):
        if not client:
            client = await self._pick_client(msg, mv["who"], "mv_pick", {"mv": _jsonable(mv)})
            if client is False:
                return False
            if client is None:
                return True
        job = await self.crm.next_job(client["id"], mv.get("from_day"))
        if not job:
            when = f" on {mv['from_day']:%a %d %b}" if mv.get("from_day") else ""
            await msg.reply_text(f"{client['name']} has no booked job{when} to move.")
            return True
        old = job_start(job)
        if not mv.get("when"):
            await msg.reply_text(f"{poss(client['name'])} next job is {old:%a %d %b at %H:%M}. "
                                 f"Where to? e.g. move {first_name(client)} to Friday at 10")
            return True
        new = mv["when"]
        if not mv.get("had_time"):
            new = new.replace(hour=old.hour, minute=old.minute)
        await self.offer_move(msg.reply_text, client, job, new)
        return True

    async def offer_move(self, send, client, job, new):
        old = job_start(job)
        if new == old:
            await send(f"{poss(client['name'])} job is already {old:%a %d %b at %H:%M}.")
            return
        if new < datetime.now(TZ) - timedelta(minutes=5):
            await send("That time has already gone. Pick one that's still to come.")
            return
        lines = [f"📅 Move {client['name']} from {old:%a %d %b %H:%M} to {new:%a %d %b at %H:%M}?"]
        lines += self.pref_warnings(client, new)
        if job.get("series_id"):
            lines.append("(Just this visit. The rest of their regular round stays put.)")
        clashes = await self.crm.clashes(new, job["duration_minutes"], ignore=job["id"])
        for j, js in clashes:
            other = await self.crm.client(j["client_id"])
            lines.append(f"⚠️ Clashes with {other['name'] if other else 'another job'} at {js:%H:%M}.")
        warn = await self.weather.for_job(client.get("address"), new, job["duration_minutes"])
        if warn:
            lines.append(warn)
        key = self.state.put({"t": "mv_do", "job": job["id"], "old": old.isoformat(), "new": new.isoformat()})
        cancel = self.state.put({"t": "inv_cancel"})
        await send("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Move it" if not clashes else "Move anyway", callback_data=key),
            InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    async def start_cancel(self, msg, cx, client=None):
        if not client:
            client = await self._pick_client(msg, cx["who"], "cx_pick", {"cx": _jsonable(cx)})
            if client is False:
                return False
            if client is None:
                return True
        job = await self.crm.next_job(client["id"], cx.get("day"))
        if not job:
            await msg.reply_text(f"{client['name']} has no booked job{' that day' if cx.get('day') else ''} to cancel.")
            return True
        start = job_start(job)
        key = self.state.put({"t": "cx_do", "job": job["id"]})
        keep = self.state.put({"t": "inv_cancel"})
        extra = "\n(Just this visit. The rest of their regular round stays put.)" if job.get("series_id") else ""
        await msg.reply_text(f"❌ Cancel {poss(client['name'])} job on {start:%a %d %b at %H:%M}?{extra}",
                             reply_markup=InlineKeyboardMarkup([[
                                 InlineKeyboardButton("Cancel the job", callback_data=key),
                                 InlineKeyboardButton("Keep it", callback_data=keep)]]))
        return True

    async def dry_slots(self, client, job, count=3):
        """The next few days (not Sunday) at the same time with no rain warning and no clash."""
        start = job_start(job)
        out = []
        for ahead in range(1, 7):
            cand = start + timedelta(days=ahead)
            if cand.weekday() == 6 or cand.weekday() in self.prefs()["days_off"]:
                continue
            if await self.weather.for_job(client.get("address"), cand, job["duration_minutes"]):
                continue
            if await self.crm.clashes(cand, job["duration_minutes"], ignore=job["id"]):
                continue
            out.append(cand)
            if len(out) == count:
                break
        return out

    # ---- draft invoices ----

    async def start_invoice(self, msg, who, period=""):
        """Returns False if 'who' isn't a client, so the message goes to the team instead."""
        found = await self.crm.find_clients(who)
        if not found:
            return False
        if len(found) > 1:
            rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                {"t": "inv_pick", "client": c["id"], "period": period}))] for c in found]
            await msg.reply_text("Invoice which client?", reply_markup=InlineKeyboardMarkup(rows))
            return True
        await self.preview_invoice(msg, found[0], period)
        return True

    async def preview_invoice(self, msg, client, period=""):
        since = until = None
        label = ""
        if period in ("this month", "last month"):
            since, until = month_range(period, datetime.now(TZ).date())
            label = f" for {period}"
        visits = await self.crm.unbilled_visits(client["id"], since, until)
        if not visits:
            await msg.reply_text(f"{client['name']} has no work waiting to be invoiced{label}.")
            return
        vat_rate = await self.crm.vat_rate()
        subtotal, vat, total = self.crm.invoice_totals(visits, vat_rate)
        if total <= 0:
            await msg.reply_text(f"{client['name']}'s unbilled work comes to nothing, so there's nothing to invoice.")
            return
        days = sorted({date.fromisoformat(v["visit_date"]) for v in visits})
        day_list = ", ".join(f"{d:%-d %b}" for d in days[:8]) + (f" and {len(days) - 8} more" if len(days) > 8 else "")
        hours = sum(float(v["hours"]) for v in visits)
        lines = [
            f"📄 Draft invoice for {client['name']}{label}",
            f"{len(visits)} visit{'s' if len(visits) != 1 else ''}: {day_list}",
            f"{hours_label(hours)} · {money(subtotal)}" + (f" + VAT {money(vat)} = {money(total)}" if vat else ""),
        ]
        checks = await self.crm.invoice_checks(client, visits)
        if checks:
            lines += ["", "Worth a look first:", *checks]
        if not client.get("email"):
            lines.append("⚠️ No email address on this client, so you'll need to add one in the app before sending.")
        key = self.state.put({"t": "inv_make", "client": client["id"], "visits": [v["id"] for v in visits],
                              "total": total, "request": new_id()})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Create draft", callback_data=key),
            InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    # ---- the Secretary team ----

    def away_until(self):
        """The day the owner's back, while they're off; None otherwise."""
        raw = self.state.kv("away_until")
        if not raw:
            return None
        back = date.fromisoformat(raw)
        return back if datetime.now(TZ).date() < back else None

    async def handle_away(self, msg, text):
        today = datetime.now(TZ).date()
        if BACK_RE.match(text) and self.state.kv("away_until"):
            await self.end_away()
            await msg.reply_text("👋 Welcome back. Morning and evening messages are on again.")
            return True
        if TIME_OFF_Q.match(text):
            await self.tell_time_off(msg.reply_text)
            return True
        m = AWAY2_RE.match(text) or AWAY_RE.match(text)
        if not m:
            return False
        back = parse_day(m.group("when"), today)
        if not back or back <= today:
            await msg.reply_text("What day are you back? e.g. \"I'm off until 11 Jan\"")
            return True
        self.state.kv("away_until", back.isoformat())
        # Tell the team, so nobody offers work or dates before then.
        note = (f"Josh is off until {back:%A %-d %B %Y}. Don't suggest work or book anything before then; "
                f"offer enquiries dates from {back:%-d %B}.")
        try:
            old = self.state.kv("away_note")
            data = await self.sb.fn("team", {"action": "notes", "op": "save", "content": note, **({"id": old} if old else {})})
            if not old:
                mine = [n for n in data.get("notes", []) if n.get("content") == note]
                if mine:
                    self.state.kv("away_note", mine[-1]["id"])
            told = True
        except Exception:
            log.error("Couldn't tell the team about the time off", exc_info=True)
            told = False
        self.did(f"Off until {back:%a %-d %b}")
        await msg.reply_text(
            f"🌴 Enjoy the time off. You're back {back:%A %-d %B}.\n\n"
            "Till then:\n"
            "• No 7am, 6pm or Friday messages\n"
            "• New enquiries, missed calls, urgent things and your reminders still come through\n"
            + ("• The team knows not to book anything before you're back\n" if told else
               "• ⚠️ I couldn't tell the team, so say it again later or they may offer dates\n") +
            "• Their other updates wait for your first morning back\n\n"
            "Back early? Just say \"I'm back\".")
        await self.offer_clear_rota(msg.reply_text, back)
        return True

    async def tell_time_off(self, send):
        """What's saved and what's booked, read from the data: never the AI's word for it."""
        back = self.away_until()
        if not back:
            await send("You've no time off saved with me. Say \"I'm off until 4 January\" to book it.")
            return
        await send(f"🌴 You're off until {back:%A %-d %B %Y}. Wrong day? Say \"I'm off until …\" again.")
        await self.offer_clear_rota(send, back)

    async def offer_clear_rota(self, send, back):
        """Jobs still booked from now until he's back: one tap cancels them all."""
        now = datetime.now(TZ)
        try:
            rows = await self.crm.sb.select("scheduled_jobs", {
                "select": "id,client_id,starts_at,status,visit_id",
                "status": "eq.scheduled", "visit_id": "is.null",
                "and": f"(starts_at.gte.{utc(now)},starts_at.lt.{day_bounds(back)[0]})",
                "order": "starts_at", "limit": "200",
            })
        except Exception:
            log.error("Couldn't check the rota for the time off", exc_info=True)
            await send("⚠️ I couldn't check the rota, so there may still be jobs booked before then.")
            return
        if not rows:
            await send("🗓️ I've checked the rota: nothing is booked before then.")
            return
        names = {}
        for j in rows:
            if j["client_id"] not in names:
                c = await self.crm.client(j["client_id"])
                names[j["client_id"]] = (c or {}).get("name", "Client")
        lines = [f"• {job_start(j):%a %d %b %H:%M}  {names[j['client_id']]}" for j in rows[:25]]
        if len(rows) > 25:
            lines.append(f"…and {len(rows) - 25} more")
        n = len(rows)
        jobs = f"{n} job{'s' if n != 1 else ''}"
        key = self.state.put({"t": "card_clear", "jobs": [j["id"] for j in rows]})
        keep = self.state.put({"t": "clear_keep"})
        await self.send(send, f"🗓️ You've {jobs} booked before you're back:\n" + "\n".join(lines) +
                        "\n\nCancel them?",
                        [[InlineKeyboardButton(f"Cancel {jobs}", callback_data=key),
                          InlineKeyboardButton("Keep them", callback_data=keep)]])

    async def end_away(self):
        self.state.kv("away_until", "")
        note = self.state.kv("away_note")
        if note:
            try:
                await self.sb.fn("team", {"action": "notes", "op": "delete", "id": note})
            except Exception:
                log.warning("Couldn't remove the time-off note", exc_info=True)
            self.state.kv("away_note", "")

    async def answer_later(self, msg, helper, asked):
        """After a timeout: look for the team's saved answer for a few minutes, and send it."""
        send = msg.reply_text
        for _ in range(24):
            await asyncio.sleep(10)
            try:
                rows = (await self.sb.fn("team", {"action": "messages", "helper": helper})).get("messages", [])
            except Exception:
                continue
            fresh = [r for r in rows if r.get("author") == "helper"
                     and datetime.fromisoformat(r["created_at"].replace("Z", "+00:00")) > asked]
            if fresh:
                for r in fresh:
                    self.note_cant(msg.text or "", r)
                    await self.show_row(send, r)
                return
        self.missed(msg.text or "", "the team never answered")
        await send("Sorry, that one didn't get an answer. Try asking again, or more simply.")

    async def start_new_client(self, msg, nc):
        same = await self.crm.find_clients(nc["name"], strict=True)
        rate = nc["rate"]
        rate_txt = (f"{money(rate['amount'])}/h" if rate["mode"] == "hourly" else f"{money(rate['amount'])} a visit") if rate else "not set"
        lines = [f"👤 Add client {nc['name']}?",
                 f"Address: {nc['address'] or '—'}", f"Phone: {nc['phone'] or '—'}", f"Email: {nc['email'] or '—'}",
                 f"Rate: {rate_txt}"]
        if same:
            lines.append(f"⚠️ You already have {', '.join(c['name'] for c in same[:3])}.")
        if not rate:
            lines.append("(Set it later: \"change " + nc["name"].split()[0] + "'s rate to £35 an hour\".)")
        key = self.state.put({"t": "client_add", "c": nc})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text("\n".join(lines), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Add client", callback_data=key), InlineKeyboardButton("Cancel", callback_data=cancel)]]))

    async def start_rate_change(self, msg, rc, client=None):
        """False when it doesn't name a client, so it goes to the team."""
        if not client:
            found = await self.crm.find_clients(rc["who"])
            if not found:
                return False
            if len(found) > 1:
                rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "rate_pick", "client": c["id"], "rc": rc}))] for c in found]
                await msg.reply_text("Which client?", reply_markup=InlineKeyboardMarkup(rows))
                return True
            client = found[0]
        old = (f"{money(client.get('fixed_price') or 0)} a visit" if client.get("billing_mode") == "fixed"
               else f"{money(client.get('hourly_rate') or 0)}/h")
        new = f"{money(rc['amount'])}/h" if rc["mode"] == "hourly" else f"{money(rc['amount'])} a visit"
        key = self.state.put({"t": "rate_do", "client": client["id"], "name": client["name"], "rc": rc,
                              "old": {"billing_mode": client.get("billing_mode"), "hourly_rate": client.get("hourly_rate"),
                                      "fixed_price": client.get("fixed_price")}})
        cancel = self.state.put({"t": "inv_cancel"})
        await msg.reply_text(f"💷 Change {client['name']} from {old} to {new}?\nNew visits use it; ones already logged stay as they are.",
                             reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Change it", callback_data=key),
                                                                 InlineKeyboardButton("Cancel", callback_data=cancel)]]))
        return True

    async def one_client(self, who):
        """The client a name clearly means, or None (no match, or several)."""
        who = re.sub(r"^(?:the\s+)?", "", (who or "").strip(), flags=re.IGNORECASE)
        found = await self.crm.find_clients(who, strict=True) if who else []
        return found[0] if len(found) == 1 else None

    async def quick_answer(self, update, context, msg, text, now):
        """The everyday questions, answered straight from the CRM in a second,
        without waiting on the team. False when it isn't one of them."""
        reply = msg.reply_text
        today = now.date()
        if HELP_Q.match(text):
            await reply(HELP)
            return True
        if REMINDERS_Q.match(text):
            await self.cmd_reminders(update, context)
            return True
        if OWED_Q.match(text):
            await self.cmd_owed(update, context)
            return True
        if UNBILLED_Q.match(text):
            await reply(await self.crm.unbilled_text())
            return True
        if UNDO_Q.match(text):
            with self.state.db() as c:
                row = c.execute("SELECT * FROM activity WHERE undo IS NOT NULL ORDER BY id DESC LIMIT 1").fetchone()
            if not row:
                await reply("There's nothing I've done that I can undo.")
            else:
                key = self.state.put(json.loads(row["undo"]))
                await reply(f"Undo this? {row['text']}", reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            return True
        if BACK_RE.match(text) and not self.state.kv("away_until"):
            await reply("You weren't marked as off, so everything's running as normal. 👍")
            return True

        m = ON_Q.match(text)
        if TODAY_Q.match(text) or m:
            word = (m.group("day") if m else "today").lower()
            if word in ("today", "tonight"):
                await reply(await self.crm.day_text(today, "Today", self.weather))
            elif word == "tomorrow":
                await reply(await self.crm.day_text(today + timedelta(days=1), "Tomorrow", self.weather))
            elif word in WEEKDAYS:
                d = today + timedelta(days=(WEEKDAYS.index(word) - today.weekday()) % 7 or 7)
                await reply(await self.crm.day_text(d, f"{d:%A %-d %b}", self.weather))
            else:
                start = today if word == "this week" else today + timedelta(days=7 - today.weekday())
                end = today + timedelta(days=6 - today.weekday()) if word == "this week" else start + timedelta(days=6)
                days = []
                d = start
                while d <= end:
                    if await self.crm.jobs_on(d):
                        days.append(await self.crm.day_text(d, f"{d:%A %-d %b}"))
                    d += timedelta(days=1)
                await reply("\n\n".join(days) if days else f"Nothing booked {word}.")
            return True

        m = FREE_ON_Q.match(text)
        if m:
            word = m.group("day").lower()
            d = today + timedelta(days=1) if word == "tomorrow" else \
                today + timedelta(days=(WEEKDAYS.index(word) - today.weekday()) % 7 or 7)
            jobs = [j for j in await self.crm.jobs_on(d) if j["status"] == "scheduled"]
            if not jobs:
                await reply(f"✓ Nothing booked {d:%A %-d %b}. You're free.")
            else:
                await reply(await self.crm.day_text(d, f"{d:%A %-d %b}", self.weather))
            return True
        if FREE_Q.match(text):
            off = self.prefs()["days_off"] | {6}
            free = []
            for ahead in range(1, 29):
                d = today + timedelta(days=ahead)
                if d.weekday() in off:
                    continue
                if not [j for j in await self.crm.jobs_on(d) if j["status"] == "scheduled"]:
                    free.append(d)
                if len(free) == 5:
                    break
            await reply("Free working days coming up:\n" + "\n".join(f"• {d:%A %-d %b}" for d in free) if free
                        else "No free working days in the next four weeks.")
            return True

        for rx in NEXT_Q:
            m = rx.match(text)
            client = await self.one_client(m.group("who")) if m else None
            if client:
                job = await self.crm.next_job(client["id"])
                if job:
                    at = job_start(job).astimezone(TZ)
                    await reply(f"🗓️ Next at {client['name']}: {at:%A %-d %b at %H:%M} for {hours_label(job['duration_minutes'] / 60)}.")
                else:
                    await reply(f"Nothing booked for {client['name']} yet. Some free days:")
                    await self.offer_slots(reply, client)
                return True
        m = LAST_Q.match(text)
        client = await self.one_client(m.group("who")) if m else None
        if client:
            rows = await self.sb.select("visits", {"select": "visit_date,hours,amount,missed", "client_id": f"eq.{client['id']}",
                                                    "missed": "eq.false", "order": "visit_date.desc", "limit": "1"})
            if rows:
                v = rows[0]
                d = date.fromisoformat(v["visit_date"])
                ago = (today - d).days
                await reply(f"Last at {client['name']}: {d:%A %-d %b} ({ago} day{'s' if ago != 1 else ''} ago), "
                            f"{hours_label(float(v['hours'] or 0))} · {money(v['amount'])}.")
            else:
                await reply(f"No visits logged for {client['name']} yet.")
            return True

        for rx in CONTACT_Q:
            m = rx.match(text)
            client = await self.one_client(m.group("who")) if m else None
            if client:
                what = m.group("what").lower()
                if what.startswith(("phone", "number", "mobile")):
                    val = client.get("phone")
                elif what.startswith("email"):
                    val = client.get("email")
                else:
                    val = (client.get("address") or "").replace("\n", ", ")
                    if what == "postcode":
                        pc = re.search(r"[A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2}", val.upper())
                        val = pc.group(0) if pc else val
                label = "phone" if what.startswith(("phone", "number", "mobile")) else "email" if what.startswith("email") else what
                await reply(f"{poss(client['name'])} {label}: {val}" if val else
                            f"There's no {label} saved for {client['name']}. Add it in the app.")
                return True

        for rx in CHASE_Q:
            m = rx.match(text)
            who = m.group("who") if m else ""
            client = await self.one_client(who) if m and who.lower() not in ("me", "myself") else None
            if client:
                await self.chase_client(reply, client)
                return True

        for rx in MISSED_Q:
            m = rx.match(text)
            client = await self.one_client(m.group("who")) if m else None
            if client:
                day = today - timedelta(days=1) if (m.group("day") or "").lower() == "yesterday" else today
                job = await self.crm.next_job(client["id"], day)
                if not job:
                    await reply(f"There's no booked job for {client['name']} {('yesterday' if day < today else 'today')}.")
                    return True
                miss = self.state.put({"t": "job_missed", "job": job["id"], "client": client["id"], "name": client["name"]})
                cancel = self.state.put({"t": "inv_cancel"})
                await reply(f"Mark {poss(client['name'])} job on {job_start(job).astimezone(TZ):%a %-d %b} as missed? "
                            "Then I'll find a new day for it.",
                            reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Mark missed", callback_data=miss),
                                                                InlineKeyboardButton("Leave it", callback_data=cancel)]]))
                return True
        return False

    async def chase_client(self, reply, client):
        """A polite payment reminder for the client's unpaid invoice, ready to send on WhatsApp."""
        bills = [b for b in await self.crm.open_invoices(client["id"])
                 if round_js(float(b["total"]) - float(b.get("received") or 0)) > 0]
        if not bills:
            await reply(f"{client['name']} doesn't owe anything right now. 👍")
            return
        bills.sort(key=lambda b: b.get("due_date") or "")
        inv = bills[0]
        business = await self.crm.business_name()
        draft = self.crm.chase_text(client, inv, business, await self.crm.invoice_url(inv["id"]))
        wa = whatsapp_button(client.get("phone"), draft, "💬 Chase on WhatsApp")
        if wa:
            await reply(f"{client['name']} · {inv['number']}: tap to open their chat with a polite reminder ready to send.",
                        reply_markup=InlineKeyboardMarkup([[wa]]))
        else:
            await reply(f"No mobile saved for {client['name']}. Here's a reminder to send another way:")
            await reply(draft)

    async def show_unlogged(self, msg, now):
        """Booked jobs in the last 30 days that were never logged, each with a Log button."""
        rows = await self.crm.sb.select("scheduled_jobs", {
            "select": "id,client_id,starts_at,duration_minutes,status,visit_id",
            "status": "eq.scheduled", "visit_id": "is.null",
            "starts_at": f"lt.{now.astimezone(timezone.utc).isoformat()}",
            "order": "starts_at.asc", "limit": "50"})
        since = now - timedelta(days=30)
        rows = [j for j in rows if job_start(j) >= since]
        if not rows:
            await msg.reply_text("✓ Every booked visit up to now is logged.")
            return
        await msg.reply_text(f"{len(rows)} booked visit{'s' if len(rows) != 1 else ''} not logged yet:")
        for j in rows[:10]:
            c = await self.crm.client(j["client_id"])
            if not c:
                continue
            at = job_start(j).astimezone(TZ)
            hours = round(j["duration_minutes"] / 60, 2)
            log_key = self.state.put({"t": "eod_log", "client": c["id"], "job": j["id"],
                                      "day": at.date().isoformat(), "hours": hours})
            await msg.reply_text(f"{c['name']} · {at:%a %-d %b} · {hours_label(hours)} booked",
                                 reply_markup=InlineKeyboardMarkup([[
                                     InlineKeyboardButton(f"Log {hours_label(hours)}", callback_data=log_key)]]))
        if len(rows) > 10:
            await msg.reply_text(f"…and {len(rows) - 10} more. Mark them in the app's Rota.")

    async def ask_team(self, update, context, text, helper="room"):
        await context.bot.send_chat_action(update.effective_chat.id, ChatAction.TYPING)
        typing = asyncio.create_task(self._keep_typing(context, update.effective_chat.id))
        asked = datetime.now(timezone.utc)
        try:
            data = await self.sb.fn("team", {"action": "send", "helper": helper, "text": text, "device": {}})
        except httpx.TimeoutException:
            # The team keeps working and saves its answer; fetch it when it lands.
            await update.effective_message.reply_text("⏳ Still working on that one. I'll send the answer here when it's ready.")
            task = asyncio.create_task(self.answer_later(update.effective_message, helper, asked))
            self._late = getattr(self, "_late", set())
            self._late.add(task)
            task.add_done_callback(self._late.discard)
            return
        finally:
            typing.cancel()
        replies = data.get("replies") or ([data["reply"]] if data.get("reply") else [])
        if not replies:
            await update.effective_message.reply_text("The team didn't answer. Try again in a minute.")
            return
        for row in replies:
            self.note_cant(text, row)
            await self.show_row(update.effective_message.reply_text, row)

    @staticmethod
    async def _keep_typing(context, chat_id):
        try:
            while True:
                await asyncio.sleep(4)
                await context.bot.send_chat_action(chat_id, ChatAction.TYPING)
        except asyncio.CancelledError:
            pass

    async def show_row(self, send, row, prefix=""):
        who = SPEAKERS.get(row.get("speaker") or row.get("helper") or "", "Team")
        # With a name set, the room speaks as one assistant; a teammate's own thread keeps their name.
        if self.persona() and row.get("helper", "room") in ("room", None, ""):
            who = self.persona()
        content = (row.get("content") or "").strip().removesuffix(" It's in my thread.")
        if content:
            helper = row.get("speaker") or row.get("helper") or ""
            role = ROLES.get(helper) if who == SPEAKERS.get(helper) else None
            head = f"<b>{esc(who)}</b>" + (f" · {esc(role)}" if role else "")
            html_text = f"{esc(prefix)}{head}\n{bold_html(content)}"
            if len(html_text) < 3900:
                await self.send(send, html_text, html=True)
            else:  # too long for one message: plain text, split into parts
                await self.send(send, f"{prefix}{who}\n{content.replace('**', '')}")
        for i, action in enumerate(row.get("actions") or []):
            if action.get("done"):
                continue
            await self.show_card(send, row["id"], i, action)

    async def show_card(self, send, row_id, index, a):
        t = a.get("type")
        done_key = lambda label="Mark as done": [InlineKeyboardButton(label, callback_data=self.state.put(
            {"t": "card_done", "row": row_id, "index": index}))]
        if t == "log_work":
            client = await self.crm.client(a.get("clientId")) if a.get("clientId") else None
            hours = float(a.get("hours") or 0)
            amount = f" · {money(self.crm.amount_for(client, hours))}" if client else ""
            desc = f"\n{a['description']}" if a.get("description") else ""
            key = self.state.put({"t": "card_log", "row": row_id, "index": index, "client": a.get("clientId"),
                                  "hours": hours, "day": a.get("day"), "note": a.get("description")})
            skip = self.state.put({"t": "card_done", "row": row_id, "index": index})
            await self.send(send, f"🕒 Log {hours_label(hours)} at {a.get('name', 'client')} · {nice_day(a.get('day'))}{amount}{desc}",
                            [[InlineKeyboardButton("Log it", callback_data=key),
                              InlineKeyboardButton("Skip", callback_data=skip)]])
        elif t == "clear_rota":
            jobs = a.get("jobs") or []
            if not jobs:
                return
            lines = [f"• {nice_day(j.get('day'))} {j.get('time', '')}  {j.get('client', 'Client')}" for j in jobs[:25]]
            if len(jobs) > 25:
                lines.append(f"…and {len(jobs) - 25} more")
            span = f"{nice_day(a.get('from'))} to {nice_day(a.get('to'))}"
            key = self.state.put({"t": "card_clear", "row": row_id, "index": index,
                                  "jobs": [j["id"] for j in jobs if j.get("id")]})
            keep = self.state.put({"t": "card_done", "row": row_id, "index": index})
            n = len(jobs)
            await self.send(send, f"🗓️ Clear the rota, {span}\n{n} job{'s' if n != 1 else ''} to cancel:\n" + "\n".join(lines),
                            [[InlineKeyboardButton(f"Cancel {n} job{'s' if n != 1 else ''}", callback_data=key),
                              InlineKeyboardButton("Keep them", callback_data=keep)]])
        elif t in ("enquiry_reply", "email_reply", "quote_nudge", "text_back"):
            contact = a.get("contact") or {}
            name = contact.get("name") or a.get("name") or a.get("who") or "them"
            email = contact.get("email") or a.get("email")
            phone = contact.get("phone") or a.get("phone")
            draft = a.get("draft") or {}
            subject = draft.get("subject") or a.get("subject")
            body = draft.get("body") or a.get("body") or ""
            title = {"enquiry_reply": "✉️ Reply to", "email_reply": "✉️ Reply to",
                     "quote_nudge": f"💷 Quote {a.get('number', '')} nudge for", "text_back": "📱 Text back"}[t]
            to = " · ".join(x for x in (email, phone) if x)
            head = f"<b>{esc(title)} {esc(name)}</b>" + (f"\n{esc(to)}" if to else "") + (
                f"\n<i>Subject: {esc(subject)}</i>" if subject and t != "text_back" else "")
            await self.send(send, head + "\n\nThe message is below, ready to copy:", html=True)
            buttons = [done_key("Sent it")]
            wa = whatsapp_button(phone, body) if body and t in ("text_back", "quote_nudge", "enquiry_reply") else None
            if wa:
                buttons.insert(0, [wa])
            await self.send(send, body or "(no text)", buttons)
        elif t == "social_posts":
            posts = a.get("posts") or []
            if not posts:
                return
            platform = PLATFORMS.get(str(a.get("platform", "")).lower(), str(a.get("platform") or "Social").title())
            view = self.state.put({"t": "posts_view", "platform": platform, "posts": posts,
                                   "row": row_id, "index": index})
            sign = self.state.put({"t": "posts_signoff", "row": row_id, "index": index,
                                   "summary": posts_summary_html(platform, posts)})
            await self.send(send, posts_summary_html(platform, posts), [[
                InlineKeyboardButton("View posts", callback_data=view),
                InlineKeyboardButton("Sign off", callback_data=sign)]], html=True)
        elif t in ("email", "enquiry"):
            what = a.get("subject") or a.get("preview") or ""
            urgent = " ❗" if a.get("urgency") in ("urgent", "high") else ""
            await self.send(send, f"📥 {a.get('name', 'Someone')}{urgent}: {what}")
        elif t == "open":
            return  # "Open the rota" only means something inside the app

    # ---- photos ----

    async def on_photo(self, update, context):
        if not self.ok(update):
            return
        msg = update.message
        if msg.photo:
            file_id, ext, mime = msg.photo[-1].file_id, "jpg", "image/jpeg"
        else:
            doc = msg.document
            mime = doc.mime_type or "image/jpeg"
            file_id, ext = doc.file_id, (mime.split("/")[-1] if "/" in mime else "jpg").replace("jpeg", "jpg")
        caption = (msg.caption or "").strip()
        pending = {"file": file_id, "ext": ext, "mime": mime, "caption": caption,
                   "day": datetime.now(TZ).date().isoformat()}
        try:
            # A receipt: "£42 bark for Hazel" goes on her visit as materials, photo and all.
            receipt = parse_materials(caption) if caption else None
            if receipt:
                pending["receipt"] = receipt
                pending["caption"] = f"Receipt: £{receipt['amount']:.2f} {receipt['note']}"
                if receipt["who"]:
                    found = await self.crm.find_clients(receipt["who"])
                    if len(found) == 1:
                        await self.file_photo(msg, pending, found[0])
                        return
            # A client named in the caption wins: "Hazel - finished the hedge"
            elif caption:
                who = re.split(r"\s*[:\-–,]\s*", caption, maxsplit=1)
                found = await self.crm.find_clients(who[0])
                if len(found) == 1:
                    pending["caption"] = who[1] if len(who) > 1 else ""
                    await self.file_photo(msg, pending, found[0])
                    return
            elif not caption:
                # No caption: a receipt? Read its total, then ask who it's for.
                read = await self.read_receipt(msg, file_id, mime)
                if read:
                    pending["receipt"] = {"amount": read["total"], "note": read["what"], "who": None}
                    pending["caption"] = f"Receipt: £{read['total']:.2f} {read['what']}"
                    pending["read"] = read
            await self.ask_photo_client(msg, pending)
        except Exception as e:
            await self.fail(update, e)

    async def read_receipt(self, msg, file_id, mime):
        """The receipt's total and what it was for, read by the interpreter; None if
        it isn't a receipt or can't be read."""
        try:
            f = await msg.get_bot().get_file(file_id)
            content = bytes(await f.download_as_bytearray())
            if len(content) > 6_000_000:
                return None
            r = await asyncio.wait_for(self.sb.fn("bot-route", {
                "mode": "receipt", "image": base64.b64encode(content).decode(), "mime": mime}), timeout=30)
        except Exception:
            log.warning("Couldn't read the photo for a receipt", exc_info=True)
            return None
        return r if r.get("receipt") and r.get("total") else None

    async def ask_photo_client(self, msg, pending):
        """File the photo on the day's only job, or ask which client it's for. A
        receipt read from the photo always asks, as it adds money to a visit."""
        today = datetime.now(TZ).date()
        jobs = [j for j in await self.crm.jobs_on(today) if j["status"] != "cancelled"]
        read = pending.get("read")
        key = self.state.put(pending)
        if len(jobs) == 1 and not read:
            c = await self.crm.client(jobs[0]["client_id"])
            await self.file_photo(msg, self.state.get(key, pop=True), c)
            return
        rows, seen = [], set()
        for j in jobs:
            c = await self.crm.client(j["client_id"])
            if c and c["id"] not in seen:
                seen.add(c["id"])
                rows.append([InlineKeyboardButton(c["name"], callback_data=self.state.put(
                    {"t": "photo_pick", "photo": key, "client": c["id"]}))])
        self.state.kv("photo_waiting", key)
        if read:
            where = f" ({read['supplier']})" if read.get("supplier") else ""
            rows.append([InlineKeyboardButton("Not a receipt, just a photo",
                                              callback_data=self.state.put({"t": "rcpt_no", "photo": key}))])
            text = (f"🧾 Looks like a receipt: {money(read['total'])} for {read['what']}{where}.\n"
                    "Which client is it for? Tap one or type their name, and it goes on their visit today as materials.")
        else:
            text = "Which client is this for? Tap one, or type their name." if rows else "Which client is this for? Type their name."
        await msg.reply_text(text, reply_markup=InlineKeyboardMarkup(rows) if rows else None)

    async def photo_for_name(self, msg, key, text):
        pending = self.state.get(key)
        if not pending:
            return False
        found = await self.crm.find_clients(text)
        if len(found) != 1:
            if not found:
                return False  # not a name: treat the message normally
            rows = [[InlineKeyboardButton(c["name"], callback_data=self.state.put(
                {"t": "photo_pick", "photo": key, "client": c["id"]}))] for c in found]
            await msg.reply_text("Which one?", reply_markup=InlineKeyboardMarkup(rows))
            return True
        self.state.get(key, pop=True)
        await self.file_photo(msg, pending, found[0])
        return True

    async def file_photo(self, msg, pending, client):
        bot = msg.get_bot()
        d = date.fromisoformat(pending["day"])
        job_id = await self.crm.job_for_photo(client["id"], d)
        if pending.get("receipt"):
            r = pending["receipt"]
            undo = await self.crm.add_materials(client, r["amount"], r["note"])
            if job_id:
                f = await bot.get_file(pending["file"])
                content = bytes(await f.download_as_bytearray())
                await self.crm.save_photo(job_id, content, pending.get("caption"), pending["ext"], pending["mime"])
            key = self.state.put({"t": "mat_undo", "undo": undo})
            self.did(f"Receipt: {money(r['amount'])} of {r['note']} for {client['name']}", {"t": "mat_undo", "undo": undo})
            kept = " Receipt photo saved to their job." if job_id else ""
            await msg.reply_text(
                f"🧾 Added {money(r['amount'])} of {r['note']} to {poss(client['name'])} visit today, as materials.{kept}",
                reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            return
        if not job_id:
            await msg.reply_text(f"{client['name']} has no jobs in the diary yet, so there's nowhere to put the photo. Book one in the app first.")
            return
        f = await bot.get_file(pending["file"])
        content = bytes(await f.download_as_bytearray())
        await self.crm.save_photo(job_id, content, pending.get("caption"), pending["ext"], pending["mime"])
        self.did(f"Photo saved to {poss(client['name'])} job")
        await msg.reply_text(f"📷 Saved to {poss(client['name'])} job.")

    # ---- voice ----

    async def on_voice(self, update, context):
        if not self.ok(update):
            return
        msg = update.message
        if not (self.groq or self.gemini):
            await msg.reply_text("I can't listen to voice notes yet. Add your GEMINI_API_KEY to turn that on, or type it.")
            return
        try:
            await context.bot.send_chat_action(update.effective_chat.id, ChatAction.TYPING)
            voice = msg.voice or msg.audio
            f = await context.bot.get_file(voice.file_id)
            audio = bytes(await f.download_as_bytearray())
            text = await self.transcribe(audio, voice.mime_type or "audio/ogg")
            if not text:
                await msg.reply_text("I couldn't make out any words in that.")
                return
            await msg.reply_text(f"🎙 “{text}”")
            await self.handle_text(update, context, text)
        except Exception as e:
            await self.fail(update, e)

    async def transcribe(self, audio, mime):
        """Voice note to text: Gemini's light models (the app's key), or Groq if that's set."""
        if self.groq:
            r = await self.sb.http.post(
                "https://api.groq.com/openai/v1/audio/transcriptions",
                headers={"Authorization": f"Bearer {self.groq}"},
                data={"model": "whisper-large-v3-turbo", "language": "en", "response_format": "json"},
                files={"file": ("voice.ogg", audio, mime)},
            )
            if r.status_code >= 400:
                raise CrmError(f"transcription failed ({r.status_code}): {r.text[:150]}")
            return (r.json().get("text") or "").strip()
        body = {
            "contents": [{"parts": [
                {"text": "Transcribe this voice note from a UK gardener exactly as spoken, in plain "
                         "English with normal punctuation. Reply with the words only. If there is no "
                         "speech, reply with nothing."},
                {"inline_data": {"mime_type": mime, "data": base64.b64encode(audio).decode()}},
            ]}],
            "generationConfig": {"temperature": 0},
        }
        last = None
        for model in GEMINI_VOICE_MODELS:
            r = await self.sb.http.post(
                f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
                headers={"x-goog-api-key": self.gemini}, json=body,
            )
            if r.status_code in (404, 429, 503):  # model gone, today's allowance used, or busy: try the next
                last = r
                continue
            if r.status_code >= 400:
                raise CrmError(f"transcription failed ({r.status_code}): {r.text[:150]}")
            parts = ((r.json().get("candidates") or [{}])[0].get("content") or {}).get("parts") or []
            return "".join(p.get("text", "") for p in parts).strip()
        if last is not None and last.status_code == 429:
            raise CrmError("today's free Gemini allowance for voice notes is used up. Type it instead, or try tomorrow.")
        raise CrmError(f"transcription failed ({last.status_code if last is not None else '?'}).")

    # ---- buttons ----

    async def on_button(self, update, context):
        q = update.callback_query
        if not (q.from_user and q.from_user.id in self.allowed):
            await q.answer()
            return
        data = self.state.get(q.data, pop=True)
        if not data:
            await q.answer("That button has expired.")
            return
        try:
            await q.answer()
        except TelegramError:
            log.info("Couldn't answer a tap", exc_info=True)  # only stops the button's spinner
        msg = q.message
        token = PRESS.set(Press(q.data))
        try:
            t = data["t"]
            if t == "undo":
                result = await self.crm.undo_visit(data["visit"], data.get("job"), data.get("materials"))
                await msg.edit_text(f"{msg.text}\n↩️ {result}")
            elif t == "hours_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.log_hours(msg, {"hours": data["hours"], "day": date.fromisoformat(data["day"]),
                                           "note": data["note"], "who": c["name"]}, client=c)
            elif t == "pv_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.log_priced_visit(msg, {**data, "day": date.fromisoformat(data["day"]),
                                                  "extras": [tuple(x) for x in data["extras"]]}, client=c)
            elif t == "note_pick":
                c = await self.crm.client(data["client"])
                await self.crm.add_garden_note(c, data["note"])
                self.did(f"Garden note for {c['name']}: {data['note'][:60]}")
                await msg.edit_text(f"📝 Noted on {poss(c['name'])} garden.")
            elif t == "route_do":
                await self.run_routed(update, context, msg, data)
            elif t == "route_no":
                await msg.edit_text(f"{msg.text}\n✗ Not that")
                self.missed(data["text"], "read it wrong")
                self.state.kv("correcting", data["text"])
                await msg.reply_text("What did you mean? Say it the usual way, e.g. “log 3 hours at Hazel”, "
                                     "and I'll remember it for next time.")
            elif t in ("inv_pdf", "inv_email", "inv_wa", "inv_sent"):
                await self.invoice_button(msg, data)
            elif t in ("qt_yes", "qt_no"):
                await self.crm.set_quote_status(data["quote"], "accepted" if t == "qt_yes" else "declined")
                if t == "qt_no":
                    self.did(f"Quote {data['number']} declined")
                    await msg.edit_text(f"{msg.text}\n✗ Marked as declined.")
                else:
                    self.did(f"Quote {data['number']} accepted")
                    await msg.edit_text(f"{msg.text}\n✓ Marked as accepted. 🎉")
                    c = await self.crm.client(data["client"]) if data.get("client") else None
                    if c:
                        await self.offer_slots(msg.reply_text, c, note=f"Quote {data['number']}")
                    else:
                        await msg.reply_text("Add them as a client in the app, then say when to book the work.")
            elif t == "due_later":
                self.state.kv(f"due:{data['client']}", (datetime.now(TZ).date() + timedelta(days=14)).isoformat())
                await msg.edit_text(f"{msg.text}\n(I'll leave it a fortnight.)")
            elif t == "qt_later":
                self.state.kv(f"qn:{data['quote']}", (datetime.now(TZ).date() + timedelta(days=7)).isoformat())
                await msg.edit_text(f"{msg.text}\n(I'll ask again in a week.)")
            elif t == "qt_book":
                c = await self.crm.client(data["client"])
                if c:
                    await self.offer_slots(msg.reply_text, c, note=f"Quote {data['number']}")
            elif t == "rate_msg":
                c = await self.crm.client(data["client"])
                business = await self.crm.business_name()
                text = (f"Hi {first_name(c)}, I hope you're well. Just a note that from {data['from']} my hourly rate "
                        f"will be {money(data['new'])}. Thank you for your continued custom, it's much appreciated.\n{business}")
                wa = whatsapp_button(c.get("phone"), text, "💬 Open WhatsApp")
                await msg.reply_text(text, reply_markup=InlineKeyboardMarkup([[wa]]) if wa else None)
            elif t == "rate_set":
                c = await self.crm.client(data["client"])
                await self.start_rate_change(msg, {"who": c["name"], "mode": "hourly", "amount": data["new"]}, client=c)
            elif t == "oneoff_make":
                await self.make_one_off(msg, data)
            elif t == "quote_save":
                r = await self.crm.save_quote(data)
                self.did(f"Draft quote {r['number']} for {data['name']} · {money(r['total'])}")
                await msg.edit_text(f"{msg.text}\n✓ Saved as draft quote {r['number']}. "
                                    "Check it and send it from Quotes in the app.")
            elif t == "rcpt_no":
                pending = self.state.get(data["photo"], pop=True)
                self.state.kv("photo_waiting", "")
                if not pending:
                    await msg.edit_text("That photo has already been filed.")
                    return
                pending.pop("receipt", None)
                pending.pop("read", None)
                pending["caption"] = ""
                await msg.edit_text("Just a photo, then.")
                await self.ask_photo_client(msg, pending)
            elif t == "photo_pick":
                pending = self.state.get(data["photo"], pop=True)
                self.state.kv("photo_waiting", "")
                if not pending:
                    await msg.edit_text("That photo has already been filed.")
                    return
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.file_photo(msg, pending, c)
            elif t == "card_log":
                c = await self.crm.client(data["client"])
                if not c:
                    await msg.reply_text("I can't find that client any more.")
                    return
                d = date.fromisoformat(data["day"]) if data.get("day") else datetime.now(TZ).date()
                visit_id, amount, job_id = await self.crm.log_visit(c, data["hours"], d, data.get("note"))
                await self._card_done(data)
                key = self.state.put({"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
                self.did(f"Logged {hours_label(data['hours'])} at {c['name']} · {money(amount)}",
                         {"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
                await msg.edit_text(f"{msg.text}\n✓ Logged · {money(amount)}" + (" · closed the booked job" if job_id else ""),
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            elif t == "posts_view":
                posts = data["posts"]
                # Keep Sign off on the summary; the posts open below it.
                sign = self.state.put({"t": "posts_signoff", "row": data["row"], "index": data["index"],
                                       "summary": posts_summary_html(data["platform"], posts)})
                await msg.edit_text(posts_summary_html(data["platform"], posts), parse_mode="HTML",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Sign off", callback_data=sign)]]))
                for n, p in enumerate(posts, 1):
                    await msg.reply_text(social_post_html(data["platform"], p, n, len(posts)), parse_mode="HTML")
            elif t == "posts_signoff":
                await self._card_done(data)
                summary = data.get("summary") or esc(msg.text)
                await msg.edit_text(f"{summary}\n✓ Signed off", parse_mode="HTML")
            elif t == "card_clear":
                cancelled = []
                for job_id in data.get("jobs") or []:
                    rows = await self.crm.sb.select("scheduled_jobs", {"select": "id,status,visit_id", "id": f"eq.{job_id}"})
                    # Only jobs still booked: anything logged or changed since is left alone.
                    if rows and rows[0].get("status") == "scheduled" and not rows[0].get("visit_id"):
                        await self.crm.patch_job(job_id, {"status": "cancelled"})
                        cancelled.append(job_id)
                if data.get("row"):
                    await self._card_done(data)
                n = len(cancelled)
                undo = {"t": "clear_undo", "jobs": cancelled}
                self.did(f"Cleared {n} job{'s' if n != 1 else ''} from the rota", undo)
                left = len(data.get("jobs") or []) - n
                note = f" ({left} had changed since, so I left {'it' if left == 1 else 'them'})" if left else ""
                await msg.edit_text(f"{msg.text}\n\n✓ Cancelled {n} job{'s' if n != 1 else ''}{note}. "
                                    "Let those clients know you're away.",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton(
                                        "Undo", callback_data=self.state.put(undo))]]) if n else None)
            elif t == "clear_keep":
                await msg.edit_text(f"{msg.text}\n\n✓ Kept in the diary.")
            elif t == "clear_undo":
                for job_id in data.get("jobs") or []:
                    await self.crm.patch_job(job_id, {"status": "scheduled"})
                await msg.edit_text(f"{msg.text}\n↩️ All back in the diary.")
            elif t == "card_done":
                await self._card_done(data)
                await msg.edit_text(f"{msg.text}\n✓ Done")
            elif t == "inv_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.preview_invoice(msg, c, data.get("period", ""))
            elif t == "inv_make":
                await msg.edit_text(f"{msg.text}\n\nCreating…")
                try:
                    r = await self.crm.create_draft_invoice(data["client"], data["visits"], data["total"], data["request"])
                except CrmError as e:
                    await msg.edit_text(f"{msg.text}\n\n❌ {e}\nNothing was created. Ask me again to see the latest figures.")
                    return
                self.did(f"Draft invoice {r.get('number', '')} · {money(r.get('total'))}")
                await msg.edit_text(
                    f"{msg.text.removesuffix(chr(10) * 2 + 'Creating…')}\n\n✓ Draft {r.get('number', '')} created · {money(r.get('total'))}")
                await self.send_panel(msg, r.get("invoiceId"), data["client"])
            elif t == "inv_all":
                await msg.edit_text(f"{msg.text}\n\nMaking the drafts…")
                made, failed = [], []
                for cid, want in data["clients"].items():
                    c = await self.crm.client(cid)
                    name = c["name"] if c else "?"
                    try:
                        r = await self.crm.create_draft_invoice(cid, want["visits"], want["total"], new_id())
                        made.append(f"✓ {name} · {r.get('number', '')} · {money(r.get('total'))}")
                        self.did(f"Draft invoice {r.get('number', '')} · {money(r.get('total'))}")
                    except (CrmError, httpx.TransportError) as e:
                        failed.append(f"✗ {name}: {plain_error(e)}")
                text = "\n".join(made + failed)
                await msg.edit_text(f"{msg.text.removesuffix(chr(10) * 2 + 'Making the drafts…')}\n\n{text}\n\n"
                                    "Check and send them from Billing → Drafts in the app.")
            elif t == "inv_cancel":
                await msg.edit_text(f"{msg.text}\n\n(cancelled)")
            elif t == "mat_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.start_materials(msg, data["mat"], client=c)
            elif t == "mat_undo":
                result = await self.crm.undo_materials(data["undo"])
                await msg.edit_text(f"{msg.text}\n↩️ {result}")
            elif t == "pay_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.start_payment(msg, c["name"], data["amount"], client=c)
            elif t == "pay_inv":
                c = await self.crm.client(data["client"])
                bill = next((b for b in await self.crm.open_invoices(c["id"]) if b["id"] == data["invoice"]), None)
                if not bill:
                    await msg.edit_text("That invoice isn't waiting for payment any more.")
                    return
                await msg.edit_text(f"{bill['number']}:")
                await self.confirm_payment(msg, c, bill, data["amount"])
            elif t == "pay_do":
                try:
                    await self.crm.record_payment(data["invoice"], data["pence"], data["expected"], data["request"])
                except CrmError as e:
                    await msg.edit_text(f"{msg.text}\n\n❌ {e}\nNothing was recorded. Ask me again to see the latest balance.")
                    return
                self.did(f"Payment of {money(data['pence'] / 100)} on {data['number']}")
                await msg.edit_text(f"{msg.text}\n\n✓ Recorded. {data['number']} is {data['after']}.")
            elif t == "book_pick":
                c = await self.crm.client(data["client"])
                b = data["b"]
                b["when"] = datetime.fromisoformat(b["when"]) if b["when"] else None
                await msg.edit_text(f"{c['name']}:")
                await self.start_booking(msg, b, client=c)
            elif t == "book_do":
                c = await self.crm.client(data["client"])
                job_id = await self.crm.book_job(c, datetime.fromisoformat(data["when"]), data["minutes"], data.get("note"))
                key = self.state.put({"t": "book_undo", "job": job_id})
                self.did(f"Booked {c['name']} {datetime.fromisoformat(data['when']):%a %d %b %H:%M}",
                         {"t": "book_undo", "job": job_id})
                await msg.edit_text(f"{msg.text}\n\n✓ Booked. It'll be in the app's diary when you refresh.",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            elif t == "book_undo":
                result = await self.crm.unbook_job(data["job"])
                await msg.edit_text(f"{msg.text}\n↩️ {result}")
            elif t == "eod_log":
                c = await self.crm.client(data["client"])
                d = date.fromisoformat(data["day"])
                job = next((j for j in await self.crm.jobs_on(d) if j["id"] == data["job"]), None)
                if not job or job["status"] != "scheduled" or job["visit_id"]:
                    await msg.edit_text(f"{msg.text}\n(already sorted)")
                    return
                visit_id, amount, job_id = await self.crm.log_visit(c, data["hours"], d, job.get("notes"))
                key = self.state.put({"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
                self.did(f"Logged {hours_label(data['hours'])} at {c['name']} · {money(amount)}",
                         {"t": "undo", "visit": visit_id, "job": job_id, "materials": 0})
                await msg.edit_text(f"{msg.text}\n✓ Logged {hours_label(data['hours'])} · {money(amount)}",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            elif t == "mv_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.start_move(msg, _unjson(data["mv"], dates=("from_day",), datetimes=("when",)), client=c)
            elif t == "cx_pick":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{c['name']}:")
                await self.start_cancel(msg, _unjson(data["cx"], dates=("day",)), client=c)
            elif t == "mv_do":
                rows = await self.crm.sb.select("scheduled_jobs", {"select": "id,status,starts_at", "id": f"eq.{data['job']}"})
                if not rows or rows[0].get("status") != "scheduled":
                    await msg.edit_text(f"{msg.text}\n(That job has changed since, so I've left it.)")
                    return
                await self.crm.patch_job(data["job"], {"starts_at": utc(datetime.fromisoformat(data["new"]))})
                key = self.state.put({"t": "mv_undo", "job": data["job"], "old": data["old"]})
                new = datetime.fromisoformat(data["new"])
                self.did(f"Moved a job to {new:%a %d %b %H:%M}", {"t": "mv_undo", "job": data["job"], "old": data["old"]})
                await msg.edit_text(f"{msg.text}\n\n✓ Moved to {new:%a %d %b at %H:%M}. Let the client know.",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            elif t == "mv_slot":
                c = await self.crm.client(data["client"])
                rows = await self.crm.sb.select("scheduled_jobs", {
                    "select": "id,client_id,starts_at,duration_minutes,status,series_id", "id": f"eq.{data['job']}"})
                if not rows or rows[0].get("status") != "scheduled":
                    await msg.edit_text(f"{msg.text}\n(That job has changed since, so I've left it.)")
                    return
                await msg.edit_text(f"{msg.text}\n→ {datetime.fromisoformat(data['new']):%a %d %b}")
                await self.offer_move(msg.reply_text, c, rows[0], datetime.fromisoformat(data["new"]))
            elif t == "mv_undo":
                await self.crm.patch_job(data["job"], {"starts_at": utc(datetime.fromisoformat(data["old"]))})
                await msg.edit_text(f"{msg.text}\n↩️ Moved back.")
            elif t == "cx_do":
                await self.crm.patch_job(data["job"], {"status": "cancelled"})
                key = self.state.put({"t": "cx_undo", "job": data["job"]})
                self.did("Cancelled a job", {"t": "cx_undo", "job": data["job"]})
                await msg.edit_text(f"{msg.text}\n\n✓ Cancelled.",
                                    reply_markup=InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=key)]]))
            elif t == "cx_undo":
                await self.crm.patch_job(data["job"], {"status": "scheduled"})
                await msg.edit_text(f"{msg.text}\n↩️ Back in the diary.")
            elif t == "mem_forget":
                gone = await self.forget_one(data["id"])
                await msg.edit_text(f"🧠 Forgotten: {gone}" if gone else "Already forgotten.")
            elif t == "sug_book":
                c = await self.crm.client(data["client"])
                await msg.edit_text(f"{msg.text}\n→ finding free days…")
                await self.offer_slots(msg.reply_text, c, data.get("note"))
            elif t == "slot_book":
                c = await self.crm.client(data["client"])
                when = datetime.fromisoformat(data["when"])
                await msg.edit_text(f"{msg.text}\n→ {when:%a %d %b}")
                await self.start_booking(msg, {"who": c["name"], "when": when, "had_time": True,
                                               "minutes": data["minutes"], "note": data.get("note")}, client=c)
            elif t == "gn_done":
                await self.sb.rest("PATCH", "garden_notes", params={"id": f"eq.{data['id']}"}, body={"done": True},
                                   prefer="return=minimal")
                self.did("Ticked off a garden note")
                await msg.edit_text(f"{msg.text}\n✓ Done")
            elif t == "goal_end":
                txt = await self.end_goal(data["id"], data["status"])
                await msg.edit_text(f"🎯 {txt}\n" + ("✓ Reached. Well done!" if data["status"] == "done" else "(dropped)"))
            elif t == "eod_skip":
                await msg.edit_text(f"{msg.text}\n(left for now)")
            elif t == "client_add":
                c = data["c"]
                rate = c.get("rate") or {}
                cid = new_id()
                await self.sb.create("clients", {
                    "id": cid, "user_id": self.sb.user_id, "name": c["name"], "address": c.get("address"),
                    "phone": c.get("phone"), "email": c.get("email"),
                    "billing_mode": "fixed" if rate.get("mode") == "fixed" else "hourly",
                    "hourly_rate": rate["amount"] if rate.get("mode") == "hourly" else 0,
                    "fixed_price": rate["amount"] if rate.get("mode") == "fixed" else 0,
                })
                self.crm._clients_at = 0  # look again next time
                self.did(f"Added client {c['name']}", {"t": "client_unadd", "client": cid, "name": c["name"]})
                await msg.edit_text(f"{msg.text}\n\n✓ Added. They're in the app's Clients now.")
            elif t == "client_unadd":
                await self.sb.rest("DELETE", "clients", params={"id": f"eq.{data['client']}"}, prefer="return=minimal")
                self.crm._clients_at = 0
                await msg.edit_text(f"{msg.text}\n↩ {data['name']} removed.")
            elif t == "rate_pick":
                c = await self.crm.client(data["client"])
                if c:
                    await self.start_rate_change(msg, data["rc"], client=c)
            elif t == "rate_do":
                rc = data["rc"]
                body = ({"billing_mode": "hourly", "hourly_rate": rc["amount"]} if rc["mode"] == "hourly"
                        else {"billing_mode": "fixed", "fixed_price": rc["amount"]})
                await self.sb.rest("PATCH", "clients", params={"id": f"eq.{data['client']}"}, body=body, prefer="return=minimal")
                self.crm._clients_at = 0
                self.did(f"Changed {poss(data['name'])} rate", {"t": "rate_undo", "client": data["client"], "old": data["old"],
                                                                 "name": data["name"]})
                await msg.edit_text(f"{msg.text}\n✓ Changed.")
            elif t == "rate_undo":
                old = {k: v for k, v in data["old"].items() if v is not None}
                await self.sb.rest("PATCH", "clients", params={"id": f"eq.{data['client']}"}, body=old, prefer="return=minimal")
                self.crm._clients_at = 0
                await msg.edit_text(f"{msg.text}\n↩ {poss(data['name'])} rate put back.")
            elif t == "series_do":
                client = await self.crm.client(data["client"])
                first = datetime.fromisoformat(data["when"])
                sid = new_id()
                await self.sb.create("job_series", {
                    "id": sid, "user_id": self.sb.user_id, "client_id": data["client"], "frequency": data["repeat"],
                    "start_date": first.date().isoformat(), "start_time": first.strftime("%H:%M"),
                    "duration_minutes": data["minutes"], "notes": data.get("note"), "active": True,
                })
                runs = series_dates(first, data["repeat"])
                await self.sb.create("scheduled_jobs", [{
                    "id": new_id(), "user_id": self.sb.user_id, "client_id": data["client"], "series_id": sid,
                    "starts_at": utc(at), "duration_minutes": data["minutes"], "status": "scheduled",
                    "notes": data.get("note"),
                } for at in runs])
                name = client["name"] if client else "them"
                self.did(f"Booked {name} {FREQ_WORDS[data['repeat']]} ({len(runs)} visits from {first:%a %-d %b})",
                         {"t": "series_undo", "series": sid, "name": name})
                await msg.edit_text(f"{msg.text}\n✓ Booked {len(runs)} visits. Change the whole run in the app's Rota.")
            elif t == "series_undo":
                await self.sb.rest("DELETE", "scheduled_jobs", params={
                    "series_id": f"eq.{data['series']}", "status": "eq.scheduled", "visit_id": "is.null"}, prefer="return=minimal")
                await self.sb.rest("DELETE", "job_series", params={"id": f"eq.{data['series']}"}, prefer="return=minimal")
                await msg.edit_text(f"{msg.text}\n↩ {poss(data['name'])} repeat visits removed.")
            elif t == "job_missed":
                await self.crm.patch_job(data["job"], {"status": "missed"})
                self.did(f"Marked {poss(data['name'])} job missed", {"t": "job_unmiss", "job": data["job"]})
                await msg.edit_text(f"{msg.text}\n✓ Marked missed.")
                client = await self.crm.client(data["client"])
                if client:
                    await self.offer_slots(msg.reply_text, client)
            elif t == "job_unmiss":
                await self.crm.patch_job(data["job"], {"status": "scheduled"})
                await msg.edit_text(f"{msg.text}\n↩ Back on the rota.")
            elif t == "rem_done":
                await self.sb.fn("team", {"action": "reminders", "op": "done", "id": data["id"]})
                self.did(f"Ticked off: {data['text']}")
                await msg.edit_text(f"{msg.text}\n✓ Done")
            elif t == "rem_later":
                due = datetime.fromisoformat(data["due_at"].replace("Z", "+00:00")).astimezone(TZ)
                nxt = max(due, datetime.now(TZ).replace(second=0, microsecond=0)) + timedelta(days=1)
                nxt = nxt.replace(hour=due.hour, minute=due.minute)
                await self.sb.fn("team", {"action": "reminders", "op": "save", "id": data["id"], "text": data["text"],
                                          "due_at": nxt.isoformat(), "repeat": data.get("repeat") or "none"})
                await msg.edit_text(f"{msg.text}\n→ {nxt:%a %d %b %H:%M}")
            elif t == "rm_cancel":
                with self.state.db() as c:
                    c.execute("DELETE FROM reminders WHERE id=?", (data["id"],))
                await msg.edit_text(f"{msg.text}\n(cancelled)")
        except Exception as e:
            log.exception("Button failed")
            if isinstance(e, TelegramError) and PRESS.get().changed:
                # It worked; only the message saying so didn't get through.
                await self.say(msg, "✓ That's done, but I lost the connection while telling you. /done lists it.")
                return
            # Leave the button working. A second tap makes the same ids, so nothing is saved twice.
            self.state.restore(q.data, data)
            await self.say(msg, f"Sorry, that didn't work: {plain_error(e)}.".replace("..", "."),
                           InlineKeyboardMarkup([[InlineKeyboardButton("Try again", callback_data=q.data)]]))
        finally:
            PRESS.reset(token)

    @staticmethod
    async def say(msg, text, reply_markup=None):
        """Tell him, trying again through a short drop. Never raises."""
        for wait in (*RETRY_WAITS, None):
            try:
                await msg.reply_text(text, reply_markup=reply_markup)
                return
            except Exception:
                if wait is None:
                    log.warning("Couldn't tell the owner: %s", text, exc_info=True)
                    return
                await asyncio.sleep(wait)

    async def _card_done(self, data):
        try:
            await self.sb.fn("team", {"action": "done", "id": data["row"], "index": data["index"]})
        except Exception:
            log.warning("Couldn't mark card done", exc_info=True)

    # ---- things that run on their own ----

    async def tick_reminders(self, context):
        now = datetime.now(TZ).isoformat(timespec="minutes")
        with self.state.db() as c:
            for r in c.execute("SELECT * FROM reminders WHERE sent=0 AND due_at<=?", (now,)).fetchall():
                try:
                    await context.bot.send_message(r["chat_id"], f"⏰ {r['text']}")
                    c.execute("UPDATE reminders SET sent=1 WHERE id=?", (r["id"],))
                except Exception:
                    log.exception("Reminder failed")

    async def tick_updates(self, context):
        """Forward new messages from the team (enquiries, emails, their own updates)."""
        chat = self.owner_chat()
        if not chat:
            return
        try:
            data = await self.sb.fn("team", {"action": "waiting"})
        except Exception:
            log.warning("Couldn't check the team", exc_info=True)
            return
        rows = data.get("messages") or data.get("waiting") or (data if isinstance(data, list) else [])
        first_run = self.state.kv("updates_started") is None
        with self.state.db() as c:
            fresh = [r for r in rows if not c.execute("SELECT 1 FROM seen WHERE id=?", (r["id"],)).fetchone()]
        self.state.kv("updates_started", "1")
        if first_run:
            self.mark_seen(*fresh)  # don't replay the backlog the first time
            return
        send = functools.partial(SteadyBot(context.bot).send_message, chat)
        for r in sorted(fresh, key=lambda r: r.get("created_at", "")):
            # Only what can't wait pings straight away: urgent posts, new enquiries
            # and missed calls. The rest waits for the morning or evening message.
            if not (self.updates_mode == "instant" or needs_you_now(r)):
                self.hold_updates([r])
                self.mark_seen(r)
                continue
            # Marked as seen only once it's gone, so a dropped connection can't lose an enquiry.
            try:
                await self.show_row(send, r, prefix="❗ " if r.get("urgent") else "")
            except Exception as e:
                if is_blip(e):
                    log.warning("Couldn't forward an update, will try again: %r", e)
                    return
                # Telegram or the CRM refused this one: say so rather than try for ever.
                log.exception("Couldn't show an update from the team")
            self.mark_seen(r)

    def mark_seen(self, *rows):
        with self.state.db() as c:
            c.executemany("INSERT OR IGNORE INTO seen VALUES(?)", [(r["id"],) for r in rows])

    def hold_updates(self, rows):
        kept = json.loads(self.state.kv("held_updates") or "[]")
        kept += rows
        self.state.kv("held_updates", json.dumps(kept[-40:]))

    async def flush_updates(self, context, chat):
        """The team's non-urgent posts since last time, after the briefing or evening check."""
        kept = json.loads(self.state.kv("held_updates") or "[]")
        if not kept:
            return
        # Taken off the list only as each part goes, so a dropped connection keeps the rest.
        send = lambda text, **kw: context.bot.send_message(chat, text, **kw)
        parts = [part for part in (self.row_html(r, after_briefing=True) for r in kept) if part]
        if parts:
            text = "📬 <b>From the team</b>\n\n" + "\n\n".join(parts)
            if len(text) < 3900:
                await self.send(send, text, html=True)
            else:
                await context.bot.send_message(chat, f"📬 From the team ({len(parts)})")
                for part in parts:
                    await self.send(send, part, html=True)
        kept = [{**r, "content": ""} for r in kept if r.get("actions")]
        self.state.kv("held_updates", json.dumps(kept))
        for r in kept:
            for i, action in enumerate(r["actions"]):
                if not action.get("done"):
                    await self.show_card(send, r["id"], i, action)
                    action["done"] = True
                    self.state.kv("held_updates", json.dumps(kept))
        self.state.kv("held_updates", "[]")

    def row_html(self, row, after_briefing=False):
        """A team post as one short block: bold name and role, then what they said.

        After the morning or evening message, lines that only repeat it (today's
        jobs, money overdue or to invoice) are left out.
        """
        who = SPEAKERS.get(row.get("speaker") or row.get("helper") or "", "Team")
        if self.persona() and row.get("helper", "room") in ("room", None, ""):
            who = self.persona()
        content = (row.get("content") or "").strip().removesuffix(" It's in my thread.")
        if after_briefing:
            content = drop_briefing_repeats(content)
        if not content:
            return ""
        helper = row.get("speaker") or row.get("helper") or ""
        role = ROLES.get(helper) if who == SPEAKERS.get(helper) else None
        return f"<b>{esc(who)}</b>" + (f" · {esc(role)}" if role else "") + f"\n{bold_html(content)}"

    @scheduled("briefed", "The morning briefing")
    async def tick_briefing(self, context):
        if not self.briefing or self.briefing == "off":
            return
        now = datetime.now(TZ)
        h, m = (int(x) for x in self.briefing.split(":"))
        if (now.hour, now.minute) < (h, m) or self.state.kv("briefed") == now.date().isoformat():
            return
        self.state.kv("briefed", now.date().isoformat())
        if now.hour > h + 3:
            return  # bot was off this morning; don't brief at teatime
        chat = self.owner_chat()
        if not chat:
            return
        if self.away_until():
            return  # off work: no morning message
        welcome = bool(self.state.kv("away_until"))
        if welcome:
            await self.end_away()
        parts = ["☀️ Welcome back" if welcome else "☀️ Good morning",
                 await self.crm.day_text(now.date(), "Today", self.weather)]
        money_lines = []
        unbilled = await self.crm.unbilled_text()
        if not unbilled.startswith("Nothing"):
            money_lines.append("• " + unbilled.splitlines()[0])
        owed = await self.crm.owed_text()
        money_lines += ["• " + l for l in owed.splitlines() if l.startswith("Overdue")]
        if money_lines:
            parts.append("💷 Money\n" + "\n".join(money_lines))
        if now.weekday() == 0:
            goals = await self.goals_text()
            if goals:
                parts.append("🎯 This week's goals\n" + "\n".join(goals))
        name = self.persona()
        if name and not welcome:
            parts[0] = f"☀️ Good morning from {name}"
        await context.bot.send_message(chat, "\n\n".join(parts))
        await self.flush_updates(context, chat)
        await self.suggestions(context, chat, monday=now.weekday() == 0)


@scheduled("eod", "The evening check")
async def _tick_end_of_day(self, context):
    if not self.eod or self.eod == "off":
        return
    now = datetime.now(TZ)
    h, m = (int(x) for x in self.eod.split(":"))
    if (now.hour, now.minute) < (h, m) or self.state.kv("eod") == now.date().isoformat():
        return
    self.state.kv("eod", now.date().isoformat())
    if now.hour > h + 4 or self.away_until():
        return
    chat = self.owner_chat()
    if not chat:
        return
    await self.crm.close_waiting_jobs()
    open_jobs = [j for j in await self.crm.jobs_on(now.date()) if j["status"] == "scheduled" and not j["visit_id"]]
    for j in open_jobs:
        c = await self.crm.client(j["client_id"])
        if not c:
            continue
        hours = round(j["duration_minutes"] / 60, 2)
        log_key = self.state.put({"t": "eod_log", "client": c["id"], "job": j["id"],
                                  "day": now.date().isoformat(), "hours": hours})
        skip = self.state.put({"t": "eod_skip"})
        await context.bot.send_message(
            chat, f"🕕 {c['name']}\n{hours_label(hours)} booked today, not logged yet.\n\n"
                  f"Worked different hours? Type: log {hours_label(max(hours - 1, 1) if hours != 1 else 2)} "
                  f"at {c['name'].split()[0]}",
            reply_markup=InlineKeyboardMarkup([[
                InlineKeyboardButton(f"Log {hours_label(hours)}", callback_data=log_key),
                InlineKeyboardButton("Not now", callback_data=skip)]]))
    tomorrow_date = now.date() + timedelta(days=1)
    tomorrow = await self.crm.day_text(tomorrow_date, "Tomorrow", self.weather)
    intro = "All of today's work is logged. ✓\n\n" if not open_jobs else ""
    await context.bot.send_message(chat, intro + tomorrow)
    await self.flush_updates(context, chat)
    for j in await self.crm.jobs_on(tomorrow_date):
        if j["status"] != "scheduled":
            continue
        c = await self.crm.client(j["client_id"])
        if not c:
            continue
        warn = await self.weather.for_job(c.get("address"), job_start(j), j["duration_minutes"])
        if not warn:
            continue
        slots = await self.dry_slots(c, j)
        if not slots:
            continue
        row = [InlineKeyboardButton(f"{d:%a %-d}", callback_data=self.state.put(
            {"t": "mv_slot", "client": c["id"], "job": j["id"], "new": d.isoformat()})) for d in slots]
        await context.bot.send_message(
            chat, f"{warn} for {c['name']} tomorrow. Move it? These days look dry and free:",
            reply_markup=InlineKeyboardMarkup([row]))


def disk_report(path="/"):
    """(percent used, GB free) for the disk the bot lives on."""
    total, used, free = shutil.disk_usage(path)
    return round(100 * used / total), round(free / 1024 ** 3, 1)


@scheduled("disk_checked", "The disk check")
async def _tick_disk(self, context):
    """Daily: warn when the server's disk is getting full (at most once a day, and again if it gets worse)."""
    chat = self.owner_chat()
    if not chat:
        return
    today = datetime.now(TZ).date().isoformat()
    if self.state.kv("disk_checked") == today:
        return
    self.state.kv("disk_checked", today)
    try:
        pct, free = disk_report(env("DISK_PATH", "/"))
    except Exception:
        log.warning("Disk check failed", exc_info=True)
        return
    limit = int(env("DISK_WARN_PERCENT", "85"))
    last = int(self.state.kv("disk_warned_pct") or 0)
    if pct < limit:
        self.state.kv("disk_warned_pct", "0")
        return
    # Daily when it's critical, otherwise only when it has grown since the last warning.
    if pct < 95 and pct <= last:
        return
    await context.bot.send_message(
        chat,
        f"💽 The server's disk is {pct}% full ({free} GB left).\n"
        "To free space, run these on the VPS:\n"
        "apt clean && journalctl --vacuum-size=100M\n"
        "Then see what's biggest with:\n"
        "du -xh / 2>/dev/null | sort -h | tail -15"
        + ("\n\n⚠️ Nearly full: the bot and the server can stop working when it runs out." if pct >= 95 else ""))
    self.state.kv("disk_warned_pct", str(pct))


async def _cmd_disk(self, update, context):
    if not self.ok(update):
        return
    pct, free = disk_report(env("DISK_PATH", "/"))
    await update.message.reply_text(f"💽 Disk {pct}% full, {free} GB free.")


Secretary.tick_disk = _tick_disk
Secretary.cmd_disk = _cmd_disk


async def _tick_health(self, context):
    """Tell the owner when the CRM can't be reached, once, and again when it's back."""
    chat = self.owner_chat()
    try:
        await self.sb.token()
        await self.sb.select("clients", {"select": "id", "limit": "1"})
    except Exception as e:
        self.crm_failures += 1
        log.warning("CRM check failed (%s): %s", self.crm_failures, e)
        last = float(self.state.kv("health_warned") or 0)
        if chat and self.crm_failures >= 2 and time.time() - last > 6 * 3600:
            reason = str(e) if isinstance(e, CrmError) else type(e).__name__
            await context.bot.send_message(
                chat, f"⚠️ I can't reach the CRM, so hours, notes and photos won't save.\n{reason}\n"
                      "If you changed your password, update CRM_PASSWORD on the VPS and restart me.")
            self.state.kv("health_warned", str(time.time()))
        return
    if self.crm_failures >= 2 and self.state.kv("health_warned") and chat:
        await context.bot.send_message(chat, "✅ Back in touch with the CRM.")
        self.state.kv("health_warned", "0")
    self.crm_failures = 0
    try:
        await self.crm.close_waiting_jobs()
    except Exception:
        log.warning("Couldn't close a logged job yet", exc_info=True)


@scheduled("weekly", "The Friday summary")
async def _tick_weekly(self, context):
    """Friday teatime: the week's work, unbilled clients with Invoice buttons, and money owed."""
    if not self.weekly or self.weekly == "off":
        return
    now = datetime.now(TZ)
    h, m = (int(x) for x in self.weekly.split(":"))
    if now.weekday() != 4 or (now.hour, now.minute) < (h, m) or self.state.kv("weekly") == now.date().isoformat():
        return
    self.state.kv("weekly", now.date().isoformat())
    chat = self.owner_chat()
    if not chat or now.hour > h + 4 or self.away_until():
        return
    await context.bot.send_message(chat, "📊 " + await self.crm.week_text())
    rows = await self.crm.sb.select("visits", {
        "select": "id,client_id,amount", "billed": "eq.false", "missed": "eq.false", "invoice_id": "is.null"})
    by, ids = {}, {}
    for r in rows:
        by[r["client_id"]] = by.get(r["client_id"], 0) + float(r["amount"])
        ids.setdefault(r["client_id"], []).append(r["id"])
    buttons = []
    billable = {cid: {"visits": ids[cid], "total": round_js(a)} for cid, a in by.items() if a > 0}
    if len(billable) > 1:
        buttons.append([InlineKeyboardButton(f"✓ Make all {len(billable)} drafts · {money(sum(by.values()))}",
                                             callback_data=self.state.put({"t": "inv_all", "clients": billable}))])
    for cid, a in sorted(by.items(), key=lambda x: -x[1]):
        c = await self.crm.client(cid)
        if c and a > 0:
            buttons.append([InlineKeyboardButton(f"Invoice {c['name']} · {money(a)}", callback_data=self.state.put(
                {"t": "inv_pick", "client": cid, "period": ""}))])
    if buttons:
        await context.bot.send_message(chat, f"💷 Finished work not invoiced yet: {money(sum(by.values()))}\n"
                                             "Make the drafts here, then check and send them from Billing in the app:",
                                       reply_markup=InlineKeyboardMarkup(buttons[:12]))
    owed = await self.crm.owed_text()
    await context.bot.send_message(chat, owed)
    goals = await self.goals_text()
    if goals:
        await context.bot.send_message(chat, "\n".join(goals))
    text, last = self.misses_text(int(self.state.kv("misses_told") or 0))
    if text:
        await context.bot.send_message(chat, text)
        self.state.kv("misses_told", str(last))


@scheduled("monthly", "The monthly summary")
async def _tick_monthly(self, context):
    """The 1st of the month, after the briefing: last month's money, compared."""
    if (self.monthly or "").lower() == "off":
        return
    now = datetime.now(TZ)
    h, m = (int(x) for x in (self.monthly or "08:00").split(":"))
    month = now.strftime("%Y-%m")
    if now.day != 1 or (now.hour, now.minute) < (h, m) or self.state.kv("monthly") == month:
        return
    self.state.kv("monthly", month)
    chat = self.owner_chat()
    if not chat or now.hour > h + 6:
        return
    await context.bot.send_message(chat, await self.crm.month_text(now.date(), self.tax_percent))
    if now.month == 1:  # once a year: anyone on an old rate?
        await self.rates_text(lambda text, reply_markup=None: context.bot.send_message(
            chat, text, reply_markup=reply_markup))


@scheduled("chased", "The payment chasers")
async def _tick_chasers(self, context):
    """Once a day after the briefing: a polite reminder, ready to send, for invoices 7+ days overdue."""
    now = datetime.now(TZ)
    h, m = (int(x) for x in (self.briefing if self.briefing and self.briefing != "off" else "07:00").split(":"))
    if (now.hour, now.minute) < (h, m + 5 if m < 55 else m) or self.state.kv("chased") == now.date().isoformat():
        return
    self.state.kv("chased", now.date().isoformat())
    chat = self.owner_chat()
    if not chat or self.chase_after == "off":
        return
    late = await self.crm.overdue_invoices(int(self.chase_after))
    business = await self.crm.business_name() if late else ""
    for inv in late:
        last = self.state.kv(f"chase:{inv['id']}")
        if last and date.fromisoformat(last) > now.date() - timedelta(days=7):
            continue
        c = await self.crm.client(inv["client_id"])
        if not c:
            continue
        balance = round_js(float(inv["total"]) - float(inv.get("received") or 0))
        due = date.fromisoformat(inv["due_date"])
        draft = self.crm.chase_text(c, inv, business, await self.crm.invoice_url(inv["id"]))
        days = (now.date() - due).days
        head = f"⏳ {c['name']} · {inv['number']}\n{money(balance)}, {days} days overdue."
        seen = seen_label(inv)
        if seen:
            head += f"\n{seen}"
        wa = whatsapp_button(c.get("phone"), draft, "💬 Chase on WhatsApp")
        if wa:
            await context.bot.send_message(chat, head + "\n\nTap to open their chat with a polite reminder ready to send:",
                                           reply_markup=InlineKeyboardMarkup([[wa]]))
        else:
            extra = f"(No mobile on file. Email: {c['email']})" if c.get("email") else "(No phone or email on file.)"
            await context.bot.send_message(chat, f"{head}\n{extra}\n\nA reminder to send:")
            await context.bot.send_message(chat, draft)
        self.state.kv(f"chase:{inv['id']}", now.date().isoformat())
    # Sent a few days ago and never opened: maybe it didn't reach them.
    for inv in await self.crm.unopened_invoices(3):
        if self.state.kv(f"unseen:{inv['id']}") or self.state.kv(f"chase:{inv['id']}") == now.date().isoformat():
            continue
        c = await self.crm.client(inv["client_id"])
        if not c:
            continue
        balance = round_js(float(inv["total"]) - float(inv.get("received") or 0))
        sent = datetime.fromisoformat(str(inv["sent_at"]).replace("Z", "+00:00"))
        days = max(1, (now - sent).days)
        business = business or await self.crm.business_name()
        url = await self.crm.invoice_url(inv["id"])
        draft = (f"Hi {first_name(c)}, just checking my invoice for {money(balance)} reached you OK"
                 + (f": {url}" if url else ".") + f" Thanks, {business}")
        head = (f"📭 {c['name']} · {inv['number']}\n{money(balance)}, sent {days} days ago, "
                "and they haven't opened the link yet.")
        wa = whatsapp_button(c.get("phone"), draft, "💬 Send a quick nudge")
        if wa:
            await context.bot.send_message(chat, head + "\n\nIt may not have reached them. Tap to check:",
                                           reply_markup=InlineKeyboardMarkup([[wa]]))
        else:
            await context.bot.send_message(chat, f"{head}\n\nNo mobile on file. A nudge to send another way:")
            await context.bot.send_message(chat, draft)
        self.state.kv(f"unseen:{inv['id']}", now.date().isoformat())


def update_env():
    """What the updater needs, and none of the bot's keys."""
    keep = ("PATH", "HOME", "LANG", "REPO_DIR", "VENV_DIR", "SERVICE_NAME")
    return {**{k: os.environ[k] for k in keep if k in os.environ}, "NO_RESTART": "1"}


def ask_for_update(self, why):
    """Set up by secure-bot.sh, the bot can't change its own code: it leaves a request for
    the updater, and tick_update_result passes on the answer. False on an older setup."""
    if not env("UPDATE_DIR"):
        return False
    self.state.kv("update_asked", json.dumps({"why": why, "at": time.time()}))
    (Path(self.state.path).parent / "update-request").touch()
    return True


async def _tick_update_result(self, context):
    """How the update went. Works across the restart, as the request is noted in the bot's file."""
    asked, chat = json.loads(self.state.kv("update_asked") or "null"), self.owner_chat()
    if not asked or not chat:
        return
    result = Path(env("UPDATE_DIR", "")) / "result"
    if not result.exists() or result.stat().st_mtime < asked["at"] - 1:
        if time.time() - asked["at"] < 25 * 60:
            return
        lines = ["NO_ANSWER", "The updater didn't answer. On the VPS: journalctl -u sitelog-update -n 30"]
    else:
        lines = result.read_text(errors="replace").strip().splitlines() or ["NO_ANSWER"]
    text = update_text(lines, nightly=asked["why"] == "nightly")
    if text:
        await SteadyBot(context.bot).send_message(chat, text)
    self.state.kv("update_asked", "null")


def update_text(lines, nightly):
    what, *versions = lines[0].split() or [""]
    title = lines[1] if len(lines) > 1 else ""
    if what == "UPDATED":
        return f"🌙 Updated overnight: {title}" if nightly else f"✅ Updated {' → '.join(versions)}: {title}"
    if what == "UP_TO_DATE":
        return "" if nightly else f"Already on the latest version ({versions[0]})."
    if what == "SKIPPED_BAD":
        return "" if nightly else (f"The latest version ({versions[0]}) wouldn't stay running last time, so I've stayed "
                                   "on this one until there's a newer one.")
    if what == "ROLLED_BACK":
        return f"⚠️ A new version ({title}) wouldn't stay running, so the last one is back. Nothing for you to do."
    if what == "TESTS_FAILED":
        if nightly:
            return ("A new version was ready overnight but failed its checks, so I've stayed on this one. "
                    "Nothing for you to do.")
        return "The new version failed its checks, so I've stayed on this one.\n\n" + "\n".join(lines[1:])[-1500:]
    return "The update didn't work:\n" + "\n".join(lines)[-1500:]


async def _cmd_update(self, update, context):
    """Pull the latest bot from GitHub (tested first), then restart."""
    if not self.ok(update):
        return
    if ask_for_update(self, "asked"):
        await update.message.reply_text("Checking GitHub for a new version. I'll tell you how it went in a minute or two.")
        return
    script = Path(__file__).resolve().parent / "update.sh"
    if not script.exists():
        await update.message.reply_text("Updates from GitHub aren't set up on this server yet.")
        return
    await update.message.reply_text("Checking GitHub for a new version…")
    proc = await asyncio.create_subprocess_exec(
        "bash", str(script), stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT,
        env=update_env())
    out, _ = await proc.communicate()
    text = out.decode(errors="replace").strip()
    first = text.splitlines()[0] if text else ""
    if first.startswith("UP_TO_DATE"):
        await update.message.reply_text(f"Already on the latest version ({first.split()[1]}).")
    elif first.startswith("UPDATED"):
        _, old, new = first.split()[:3]
        title = text.splitlines()[1] if len(text.splitlines()) > 1 else ""
        self.state.kv("restart_note", f"✅ Updated {old} → {new}: {title}")
        await update.message.reply_text(f"New version {new} passed its checks. Restarting, back in a few seconds…")
        subprocess.Popen(["systemctl", "restart", env("SERVICE_NAME", "sitelog")], start_new_session=True)
    elif first.startswith("TESTS_FAILED"):
        await update.message.reply_text("The new version failed its checks, so I've stayed on this one.\n\n"
                                        + "\n".join(text.splitlines()[1:])[-1500:])
    else:
        await update.message.reply_text("The update didn't work:\n" + text[-1500:])


async def _tick_auto_update(self, context):
    """Once a night (3am by default) fetch the latest version, test it, and switch only if it passes.

    AUTO_UPDATE=off turns it off; /update still works any time.
    """
    if env("AUTO_UPDATE", "on").strip().lower() == "off":
        return
    now = datetime.now(TZ)
    hour = int(env("AUTO_UPDATE_HOUR", "3") or 3)
    if now.hour != hour or self.state.kv("auto_update_day") == now.date().isoformat():
        return
    self.state.kv("auto_update_day", now.date().isoformat())
    if ask_for_update(self, "nightly"):
        return
    script = Path(__file__).resolve().parent / "update.sh"
    if not script.exists():
        return
    proc = await asyncio.create_subprocess_exec(
        "bash", str(script), stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT,
        env=update_env())
    out, _ = await proc.communicate()
    lines = out.decode(errors="replace").strip().splitlines()
    first = lines[0] if lines else ""
    if first.startswith("UPDATED"):
        title = lines[1] if len(lines) > 1 else ""
        self.state.kv("restart_note", f"🌙 Updated overnight: {title}" if title else "🌙 Updated overnight.")
        subprocess.Popen(["systemctl", "restart", env("SERVICE_NAME", "sitelog")], start_new_session=True)
    elif first.startswith("TESTS_FAILED"):
        chat = self.owner_chat()
        if chat:
            await context.bot.send_message(chat, "A new version was ready overnight but failed its checks, "
                                                 "so I've stayed on this one. Nothing for you to do.")
    elif not first.startswith("UP_TO_DATE"):
        log.warning("Auto-update didn't work: %s", " | ".join(lines[-5:]))


async def _tick_backup(self, context):
    """Once a night (2am): a copy of this bot's own file beside it, keeping the last 14,
    and once a week one in this chat, in case the server itself is lost
    (BACKUP_TO_CHAT=off stops that).

    The CRM itself is backed up by GitHub every night; this covers what only
    the bot knows (its notes, goals and what it did, with undo).
    """
    now = datetime.now(TZ)
    if now.hour != 2 or self.state.kv("backup_day") == now.date().isoformat():
        return
    self.state.kv("backup_day", now.date().isoformat())
    try:
        folder = Path(self.state.path).parent / "backups"
        folder.mkdir(parents=True, exist_ok=True)
        target = folder / f"secretary-{now:%Y-%m-%d}.db"
        src = sqlite3.connect(self.state.path)
        dst = sqlite3.connect(target)
        with dst:
            src.backup(dst)  # safe while the bot is running
        src.close()
        dst.close()
        os.chmod(target, 0o600)
        for old in sorted(folder.glob("secretary-*.db"))[:-14]:
            old.unlink()
    except Exception:
        log.warning("Nightly backup failed", exc_info=True)
        return
    chat, sent = self.owner_chat(), self.state.kv("backup_sent")
    if (not chat or env("BACKUP_TO_CHAT", "on").strip().lower() == "off"
            or sent and date.fromisoformat(sent) > now.date() - timedelta(days=7)):
        return
    try:
        await context.bot.send_document(chat, document=target.read_bytes(), filename=target.name,
                                        caption="🗄 Weekly copy of my notes, goals and history. Nothing to do.",
                                        disable_notification=True)
        self.state.kv("backup_sent", now.date().isoformat())
    except Exception:
        log.warning("Couldn't send the weekly copy, will try tomorrow", exc_info=True)


MENU = [("today", "Today's jobs"), ("tomorrow", "Tomorrow's jobs"), ("owed", "Who owes you"),
        ("reminders", "Your reminders"), ("done", "What I changed today, with Undo"), ("month", "Last month in money"), ("quotes", "Quotes waiting on an answer"), ("rates", "Rates check"), ("help", "What I can do")]


async def _post_init(self, app):
    # Connected and about to listen: update.sh waits for this before trusting a new version.
    (Path(self.state.path).parent / "started").write_text(datetime.now(TZ).isoformat())
    # Only the everyday commands in Telegram's menu; the rest still work typed.
    try:
        from telegram import BotCommand
        await app.bot.set_my_commands([BotCommand(c, d) for c, d in MENU])
    except Exception:
        log.warning("Couldn't set the command menu", exc_info=True)
    note = self.state.kv("restart_note")
    chat = self.owner_chat()
    if note and chat:
        try:
            await SteadyBot(app.bot).send_message(chat, note)
            self.state.kv("restart_note", "")
        except Exception:
            log.warning("Couldn't send the restart note", exc_info=True)


class AlertHandler(logging.Handler):
    """Errors in the log, kept for the owner: tick_alerts sends them."""

    # He's already told about these in the chat.
    TOLD = {"Failed", "Button failed"}

    def __init__(self):
        super().__init__(level=logging.ERROR)
        self.waiting = []

    def emit(self, record):
        try:
            error = record.exc_info[1] if record.exc_info else None
            # A dropped connection to Telegram or the CRM comes and goes;
            # tick_health already speaks up when the CRM stays away.
            blip = isinstance(error, (httpx.TransportError, NetworkError)) and not isinstance(error, BadRequest)
            if blip or record.getMessage() in self.TOLD:
                return
            what = record.getMessage().splitlines()[0][:160]
            why = f"{type(error).__name__}: {error}"[:200] if error else ""
            # Never repeat the bot's token or a key back into a chat.
            text = re.sub(r"\d{6,}:[\w-]{30,}|eyJ[\w.-]{20,}|(?i:bearer)\s+\S+", "[hidden]", f"{what}\n{why}".strip())
            if len(self.waiting) < 20:
                self.waiting.append(text)
        except Exception:  # an alert must never cause an error of its own
            pass


ALERTS = AlertHandler()


async def _on_error(self, update, context):
    """Anything no other code caught. The log line reaches the owner through ALERTS."""
    log.error("Something in the bot broke", exc_info=context.error)


async def _tick_alerts(self, context):
    """New errors as one message; the same one at most every 6 hours."""
    if not ALERTS.waiting:
        return
    waiting, ALERTS.waiting = ALERTS.waiting, []
    chat = self.owner_chat()
    try:
        told = {k: at for k, at in json.loads(self.state.kv("alerts_told") or "{}").items() if time.time() - at < 6 * 3600}
    except ValueError:
        told = {}
    fresh = [t for t in dict.fromkeys(waiting) if t not in told]
    if not chat or not fresh:
        return
    try:
        await context.bot.send_message(
            chat, "⚠️ Something went wrong in the background:\n\n" + "\n\n".join(f"• {t}" for t in fresh[:5]))
    except Exception:
        log.warning("Couldn't send an alert", exc_info=True)
        ALERTS.waiting = (fresh + ALERTS.waiting)[:20]
        return
    self.state.kv("alerts_told", json.dumps({**told, **{t: time.time() for t in fresh}}))


REPLAY_FILE = Path(__file__).resolve().parent / "replay.json"


def replay_ok(case, route):
    """Does this reading match what the message should mean?"""
    commands = [st["command"].strip() for st in route.get("steps") or []
                if isinstance(st, dict) and isinstance(st.get("command"), str)]
    if case.get("team"):
        return bool(route.get("team")) and not route.get("steps")
    left = list(commands)
    for wanted in case["commands"]:
        hit = next((c for c in left if re.search(wanted, c, re.IGNORECASE)), None)
        if not hit:
            return False
        left.remove(hit)
    return not left and len(commands) == len(route.get("steps") or [])


async def _replay(self):
    """Messages that were once misread, read again by the live AI. Made-up clients, and
    nothing is run. Returns (passed, total, wrong, unreachable)."""
    cases = json.loads(REPLAY_FILE.read_text())
    passed, wrong, unreachable = 0, [], 0
    for case in cases:
        # Read it the way a real message is: the bot's own rules first, then the AI.
        own = them_commands(case["text"], case.get("last_answer", ""))
        if own:
            route = {"steps": [{"command": c} for c in own]}
            if replay_ok(case, route):
                passed += 1
            else:
                wrong.append(f"• “{case['text']}”\n   read as: {'; '.join(own)[:200]}")
            continue
        got = None
        for _ in range(2):  # one retry: a single odd answer isn't news
            try:
                got = await asyncio.wait_for(self.sb.fn("bot-route", {
                    "text": case["text"], "today": datetime.now(TZ).date().isoformat(), "clients": case["clients"],
                    "recent": recent_for(case["text"], case.get("recent", []), case.get("last_answer", "")), "last_answer": case.get("last_answer", ""), "examples": []}), timeout=60)
            except Exception:
                log.warning("Replay: the interpreter didn't answer", exc_info=True)
                continue
            got["steps"] = keep_to_list(case["text"], [st for st in got.get("steps") or [] if isinstance(st, dict)],
                                        case.get("last_answer", ""), case["clients"])
            if replay_ok(case, got):
                break
        if got is None:
            unreachable += 1
        elif replay_ok(case, got):
            passed += 1
        else:
            read = "; ".join(str(st.get("command") or st) for st in got.get("steps") or []) or \
                got.get("question") or "passed to the team"
            wrong.append(f"• “{case['text']}”\n   read as: {read[:200]}")
    return passed, len(cases), wrong, unreachable


def replay_text(result):
    passed, total, wrong, unreachable = result
    lines = [f"🧪 Past mistakes, tried again: {passed} of {total} read right."]
    if wrong:
        lines += ["", "Wrong again:"] + wrong
    if unreachable:
        lines += ["", f"{unreachable} got no answer from the AI."]
    return "\n".join(lines)


async def _tick_replay(self, context):
    """Each night, quietly: he only hears about it when something is misread again."""
    now = datetime.now(TZ)
    if now.hour != 4 or self.state.kv("replay_day") == now.date().isoformat():
        return
    self.state.kv("replay_day", now.date().isoformat())
    result = await self.replay()
    log.info("Replay: %s of %s right", result[0], result[1])
    if (result[2] or result[3] == result[1]) and self.owner_chat():
        self.state.kv("replay_news", replay_text(result))


async def _tick_replay_news(self, context):
    """The night's result, at a civil hour."""
    news = self.state.kv("replay_news")
    if news and datetime.now(TZ).hour >= 8 and self.owner_chat():
        await context.bot.send_message(self.owner_chat(), news)
        self.state.kv("replay_news", "")


async def _cmd_selftest(self, update, context):
    if not self.ok(update):
        return
    await update.message.reply_text("Trying past mistakes again. About half a minute…")
    await update.message.reply_text(replay_text(await self.replay()))


async def _cmd_misses(self, update, context):
    if not self.ok(update):
        return
    await update.message.reply_text(self.misses_text()[0] or "Nothing on the list: I've managed everything you asked.")


Secretary.on_error = _on_error
Secretary.tick_alerts = _tick_alerts
Secretary.replay = _replay
Secretary.tick_replay = _tick_replay
Secretary.tick_replay_news = _tick_replay_news
Secretary.cmd_selftest = _cmd_selftest
Secretary.cmd_misses = _cmd_misses
Secretary.tick_weekly = _tick_weekly
Secretary.tick_chasers = _tick_chasers
Secretary.tick_monthly = _tick_monthly
Secretary.cmd_update = _cmd_update
Secretary.tick_auto_update = _tick_auto_update
Secretary.tick_backup = _tick_backup
Secretary.tick_update_result = _tick_update_result
Secretary.post_init = _post_init
Secretary.tick_end_of_day = _tick_end_of_day
Secretary.tick_health = _tick_health


# ======================================================================
# Becoming more of an assistant: memory, suggestions, an activity log,
# a name, and goals. All state lives in the bot's own small database;
# memories and goals are also saved as Team notes so the team knows them.
# ======================================================================

DAY_NAMES = {d: i for i, d in enumerate(WEEKDAYS)}
REMEMBER_RE = re.compile(r"^\s*(?:please\s+)?(?:remember|note that|bear in mind)\s*[:,]?\s+(?:that\s+)?(?P<fact>.+)$",
                         re.IGNORECASE | re.DOTALL)
FORGET_RE = re.compile(r"^\s*(?:please\s+)?forget\s+(?:that\s+|about\s+|what i said about\s+)?(?P<what>.+)$",
                       re.IGNORECASE | re.DOTALL)
NAME_RE = re.compile(r"^\s*(?:(?:i'?ll|i will|i'?m going to)\s+call you|call yourself|your name is|you'?re called|be called)\s+(?P<name>[A-Za-z][A-Za-z' -]{0,20}?)\s*[.!]?\s*$",
                     re.IGNORECASE)
NAME_OFF_RE = re.compile(r"^\s*(?:use|go back to|show)\s+(?:the\s+)?team(?:'s)?\s+names?\s*[.!]?\s*$", re.IGNORECASE)
DONE_RE = re.compile(r"^\s*(?:what\s+(?:did|have)\s+you\s+(?:do|done)|what'?s\s+been\s+done)(?:\s+(?P<day>today|yesterday))?\s*\??\s*$",
                     re.IGNORECASE)
GOAL_RE = re.compile(r"^\s*(?:(?:my|our|a|new)\s+)?goal\b\s*(?:is|:|-|–)?\s*(?:to\s+)?(?P<g>.+)$|^\s*set\s+(?:a\s+|my\s+)?goal\b\s*(?:to|:)?\s*(?P<g2>.+)$",
                     re.IGNORECASE | re.DOTALL)
MONTH_NAMES = ["january", "february", "march", "april", "may", "june", "july", "august", "september",
               "october", "november", "december"]


def parse_preference(fact, clients_named=None):
    """Turn a remembered fact into something bookings can use, when it is one of the kinds we know."""
    f = fact.strip().rstrip(".!")
    low = f.lower()
    # Days off: "I don't work Wednesdays", "Wednesday is my day off", "I'm off on Mondays and Fridays", "no weekends"
    if re.search(r"\b(don'?t|do not|never|not)\s+work\b|\bday'?s? off\b|\bi'?m off\b|\bno\s+(?:work\s+(?:on\s+)?)?(weekends?|" + "|".join(WEEKDAYS) + ")", low):
        days = set()
        for name, i in DAY_NAMES.items():
            if re.search(r"\b" + name + r"s?\b", low):
                days.add(i)
        if re.search(r"\bweekends?\b", low):
            days |= {5, 6}
        if days:
            return {"kind": "days_off", "days": sorted(days)}
    # Start time: "I start at 8", "first job 8:30"
    m = re.search(r"\b(?:start|first job|begin)s?\b.*?\b(?:at\s+)?(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)?\b", low)
    if m:
        h = int(m.group(1)) + (12 if (m.group(3) == "pm" and int(m.group(1)) < 12) else 0)
        if 5 <= h <= 12:
            return {"kind": "start", "h": h, "m": int(m.group(2) or 0)}
    # A client's time: "Hazel likes mornings", "Tom prefers afternoons", "Hazel wants 10am"
    m = re.match(r"^(?P<who>.+?)\s+(?:likes|prefers|wants|only does|is best in(?: the)?)\s+(?:the\s+)?(?P<when>mornings?|afternoons?|early|late|\d{1,2}(?:[:.]\d{2})?\s*(?:am|pm)?)\b", f, re.IGNORECASE)
    if m:
        when = m.group("when").lower()
        if when.startswith("morning") or when == "early":
            hm = (9, 0)
        elif when.startswith("afternoon") or when == "late":
            hm = (13, 0)
        else:
            t = re.match(r"(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)?", when)
            h = int(t.group(1)) + (12 if t.group(3) == "pm" and int(t.group(1)) < 12 else 0)
            if not t.group(3) and 1 <= h <= 6:
                h += 12
            hm = (h, int(t.group(2) or 0))
        return {"kind": "client_time", "who": m.group("who").strip(), "h": hm[0], "m": hm[1]}
    return {"kind": "fact"}


def parse_goal(text, today):
    """Recognise goals we can measure; anything else is kept as words."""
    g = text.strip().rstrip(".!")
    low = g.lower()
    m = re.search(r"\bfill\b.*?\b(" + "|".join(MONTH_NAMES) + r"|next month|this month)\b", low)
    if m:
        word = m.group(1)
        if word == "this month":
            month, year = today.month, today.year
        elif word == "next month":
            month, year = (today.month % 12) + 1, today.year + (1 if today.month == 12 else 0)
        else:
            month = MONTH_NAMES.index(word) + 1
            year = today.year + (1 if month < today.month else 0)
        return {"kind": "fill", "year": year, "month": month}
    m = re.search(r"\b(?:get|win|find|sign|land|gain)\s+(?:(\d+)|an?|one|two|three|four|five|six|seven|eight|nine|ten)\s+(?:more\s+)?(?:new\s+)?([a-z ]*?)\s*(?:clients?|customers?)\b", low)
    if m:
        words = {"a": 1, "an": 1, "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7,
                 "eight": 8, "nine": 9, "ten": 10}
        raw = re.search(r"\b(?:get|win|find|sign|land|gain)\s+(\S+)", low).group(1)
        n = int(m.group(1)) if m.group(1) else words.get(raw, 1)
        return {"kind": "clients", "target": n, "since": today.isoformat()}
    m = re.search(r"\b(?:earn|take|make|bill|turn over|invoice)\s+£?\s?([\d,.]+)\s*(k)?\b.*?\b(this week|a week|per week|this month|a month|per month|in (?:" + "|".join(MONTH_NAMES) + "))", low)
    if m:
        amount = float(m.group(1).replace(",", "")) * (1000 if m.group(2) else 1)
        period = m.group(3)
        if "week" in period:
            return {"kind": "takings", "amount": amount, "period": "week"}
        if period.startswith("in "):
            month = MONTH_NAMES.index(period[3:]) + 1
            return {"kind": "takings", "amount": amount, "period": "month", "month": month,
                    "year": today.year + (1 if month < today.month else 0)}
        return {"kind": "takings", "amount": amount, "period": "month", "month": today.month, "year": today.year}
    if re.search(r"\b(chase|collect|get paid|clear)\b.*\b(unpaid|overdue|owed|invoices|money|debts?)\b", low):
        return {"kind": "unpaid"}
    return {"kind": "words"}


def _month_bounds(year, month):
    first = date(year, month, 1)
    return first, (first + timedelta(days=32)).replace(day=1)


def _hm(text):
    m = re.match(r"^\s*(\d{1,2})[:.](\d{2})\s*$", str(text or ""))
    if not m or int(m.group(1)) > 23 or int(m.group(2)) > 59:
        return None
    return int(m.group(1)), int(m.group(2))


async def _refresh_prefs(self):
    """Load the working week and client times from the CRM, which the app and team share.
    Before the CRM has the columns, preferences stay in the bot's own memory."""
    try:
        rows = await self.sb.select("settings", {"select": "*", "user_id": f"eq.{self.sb.user_id}"})
        clients = await self.crm.clients(fresh=True)
    except Exception:
        log.warning("Couldn't load preferences from the CRM", exc_info=True)
        return
    settings = rows[0] if rows else {}
    if "working_days" not in settings:
        self._crm_prefs = None
        return
    working = {int(d) for d in str(settings.get("working_days") or "").split(",") if d.strip().isdigit()} or {1, 2, 3, 4, 5, 6}
    self._crm_prefs = {
        "days_off": {i for i in range(7) if (i + 1) not in working},
        "start": _hm(settings.get("day_start")) or (9, 0),
        "client_time": {c["id"]: _hm(c.get("preferred_start")) for c in clients if _hm(c.get("preferred_start"))},
    }
    await self.move_local_prefs()


async def _move_local_prefs(self):
    """Once: preferences remembered before the CRM had them move into the CRM."""
    if self.state.kv("prefs_moved") or self._crm_prefs is None:
        return
    local = self.local_prefs()
    try:
        if local["days_off"] or local["start"] != (9, 0):
            off = self._crm_prefs["days_off"] | local["days_off"]
            start = local["start"] if local["start"] != (9, 0) else self._crm_prefs["start"]
            await self.save_week(off, start)
        for cid, hm in local["client_time"].items():
            await self.save_client_time(cid, hm)
    except Exception:
        log.warning("Couldn't move preferences into the CRM", exc_info=True)
        return
    self.state.kv("prefs_moved", "1")
    await self.refresh_prefs()


async def _save_week(self, days_off, start):
    working = ",".join(str(i + 1) for i in range(7) if i not in days_off) or "1,2,3,4,5,6"
    await self.sb.rest("PATCH", "settings", params={"user_id": f"eq.{self.sb.user_id}"},
                       body={"working_days": working, "day_start": f"{start[0]:02d}:{start[1]:02d}"},
                       prefer="return=minimal")
    if self._crm_prefs is not None:
        self._crm_prefs["days_off"] = set(days_off)
        self._crm_prefs["start"] = tuple(start)


async def _save_client_time(self, client_id, hm):
    await self.sb.rest("PATCH", "clients", params={"id": f"eq.{client_id}"},
                       body={"preferred_start": f"{hm[0]:02d}:{hm[1]:02d}" if hm else ""}, prefer="return=minimal")
    if self._crm_prefs is not None:
        if hm:
            self._crm_prefs["client_time"][client_id] = tuple(hm)
        else:
            self._crm_prefs["client_time"].pop(client_id, None)


def _prefs_crm_or_local(self):
    """The CRM's working week and client times when it has them; the bot's memory until then."""
    crm = getattr(self, "_crm_prefs", None)
    return crm if crm is not None else self.local_prefs()


def _prefs_sync(self):
    """Working days, start time and client times, from what the owner asked me to remember."""
    out = {"days_off": set(), "start": (9, 0), "client_time": {}}
    with self.state.db() as c:
        for r in c.execute("SELECT kind, data FROM memory ORDER BY id").fetchall():
            d = json.loads(r["data"] or "{}")
            if r["kind"] == "days_off":
                out["days_off"] |= set(d.get("days", []))
            elif r["kind"] == "start":
                out["start"] = (d["h"], d["m"])
            elif r["kind"] == "client_time" and d.get("client"):
                out["client_time"][d["client"]] = (d["h"], d["m"])
    return out


def _pref_warnings(self, client, when):
    prefs = self.prefs()
    lines = []
    if when.weekday() in prefs["days_off"]:
        lines.append(f"⚠️ {when:%A} is your day off.")
    want = prefs["client_time"].get(client["id"])
    if want and abs((when.hour * 60 + when.minute) - (want[0] * 60 + want[1])) >= 180:
        lines.append(f"⚠️ {first_name(client)} prefers {want[0]:02d}:{want[1]:02d}.")
    return lines


async def _team_note(self, text):
    """Save a line to the Team notes the helpers read, so they know it too. Returns its id."""
    try:
        note_id = new_id()
        await self.sb.create("team_notes", {"id": note_id, "user_id": self.sb.user_id,
                                                       "content": text[:300], "saved_by": "owner"})
        return note_id
    except Exception:
        log.warning("Couldn't save a team note", exc_info=True)
        return None


async def _drop_team_note(self, note_id):
    if note_id:
        try:
            await self.sb.rest("DELETE", "team_notes", params={"id": f"eq.{note_id}"}, prefer="return=minimal")
        except Exception:
            log.warning("Couldn't remove a team note", exc_info=True)


def _did(self, text, undo=None):
    """Record something I changed, for 'what did you do today?'.

    Kept here (with its undo) for /done, and copied to the CRM so the app can
    show it under Team. The copy is best effort: a failure never stops the change.
    """
    with self.state.db() as c:
        c.execute("INSERT INTO activity(at, text, undo) VALUES(?,?,?)",
                  (datetime.now(TZ).isoformat(timespec="minutes"), text, json.dumps(undo) if undo else None))
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return
    task = loop.create_task(self._share_activity(text))
    self._activity_tasks = getattr(self, "_activity_tasks", set())
    self._activity_tasks.add(task)
    task.add_done_callback(self._activity_tasks.discard)


async def _share_activity(self, text):
    try:
        await self.sb.rest("POST", "assistant_activity", body={
            "user_id": self.sb.user_id,
            "source": "telegram",
            "content": text[:400],
        }, prefer="return=minimal")
    except Exception:
        log.info("Couldn't copy activity to the CRM", exc_info=True)


def _persona(self):
    return self.state.kv("persona") or ""


# ---- memory ----

async def _remember(self, msg, fact):
    fact = fact.strip().rstrip(".")
    if re.match(r"^to\s", fact, re.IGNORECASE):
        return False  # "remember to call Hazel at 3" is a reminder
    pref = parse_preference(fact)
    data = {}
    if pref["kind"] == "client_time":
        found = await self.crm.find_clients(pref["who"], strict=True)
        if len(found) != 1:
            pref = {"kind": "fact"}
        else:
            data = {"client": found[0]["id"], "name": found[0]["name"], "h": pref["h"], "m": pref["m"]}
    elif pref["kind"] in ("days_off", "start"):
        data = {k: v for k, v in pref.items() if k != "kind"}
    in_crm = ""
    if self._crm_prefs is not None and pref["kind"] in ("days_off", "start", "client_time"):
        # Settings and clients in the CRM: the app and the team see the same thing.
        current = self._crm_prefs
        if pref["kind"] == "days_off":
            data["before"] = sorted(current["days_off"])
            await self.save_week(current["days_off"] | set(data["days"]), current["start"])
        elif pref["kind"] == "start":
            data["before"] = list(current["start"])
            await self.save_week(current["days_off"], (data["h"], data["m"]))
        else:
            before = current["client_time"].get(data["client"])
            data["before"] = list(before) if before else None
            await self.save_client_time(data["client"], (data["h"], data["m"]))
        data["crm"] = True
        in_crm = " It's in the app's settings too."
    note_id = None if data.get("crm") else await self.team_note(f"Josh: {fact[0].upper()}{fact[1:]}")
    with self.state.db() as c:
        c.execute("INSERT INTO memory(text, kind, data, note_id, created) VALUES(?,?,?,?,?)",
                  (fact, pref["kind"], json.dumps(data), note_id, datetime.now(TZ).date().isoformat()))
    extra = {
        "days_off": "I won't suggest those days, and I'll warn you if you book one.",
        "start": "New bookings without a time will start then.",
        "client_time": f"I'll book {data.get('name', 'them')} at {data.get('h', 0):02d}:{data.get('m', 0):02d} unless you say otherwise.",
    }.get(pref["kind"], "The team will know it too.")
    self.did(f"Remembered: {fact}")
    await msg.reply_text(f"🧠 Got it. {extra}{in_crm}")
    return True


async def _forget(self, msg, what):
    want = norm(what)
    with self.state.db() as c:
        rows = [r for r in c.execute("SELECT * FROM memory ORDER BY id").fetchall()
                if want and (want in norm(r["text"]) or all(w in norm(r["text"]) for w in want.split()))]
    if not rows:
        return False
    if len(rows) > 1:
        buttons = [[InlineKeyboardButton(r["text"][:60], callback_data=self.state.put({"t": "mem_forget", "id": r["id"]}))]
                   for r in rows[:6]]
        await msg.reply_text("Forget which one?", reply_markup=InlineKeyboardMarkup(buttons))
        return True
    await self.forget_one(rows[0]["id"])
    await msg.reply_text(f"🧠 Forgotten: {rows[0]['text']}")
    return True


async def _forget_one(self, mem_id):
    with self.state.db() as c:
        r = c.execute("SELECT * FROM memory WHERE id=?", (mem_id,)).fetchone()
        if not r:
            return None
        c.execute("DELETE FROM memory WHERE id=?", (mem_id,))
    d = json.loads(r["data"] or "{}")
    if d.get("crm") and self._crm_prefs is not None:
        try:
            cur = self._crm_prefs
            if r["kind"] == "days_off":
                await self.save_week(cur["days_off"] - (set(d.get("days", [])) - set(d.get("before", []))), cur["start"])
            elif r["kind"] == "start":
                await self.save_week(cur["days_off"], tuple(d.get("before") or (9, 0)))
            elif r["kind"] == "client_time":
                await self.save_client_time(d["client"], tuple(d["before"]) if d.get("before") else None)
        except Exception:
            log.warning("Couldn't undo a preference in the CRM", exc_info=True)
    await self.drop_team_note(r["note_id"])
    self.did(f"Forgot: {r['text']}")
    return r["text"]


async def _cmd_memory(self, update, context):
    if not self.ok(update):
        return
    with self.state.db() as c:
        rows = c.execute("SELECT * FROM memory ORDER BY id").fetchall()
    if not rows:
        await update.message.reply_text("I haven't been asked to remember anything yet. Try: remember I don't work Wednesdays")
        return
    await update.message.reply_text(f"🧠 What I'm remembering ({len(rows)}):")
    for r in rows:
        key = self.state.put({"t": "mem_forget", "id": r["id"]})
        await update.message.reply_text(f"• {r['text']}", reply_markup=InlineKeyboardMarkup(
            [[InlineKeyboardButton("Forget", callback_data=key)]]))


# ---- free slots, shared by suggestions ----

async def _free_slots(self, client, minutes, count=3, days=21):
    """The next few working days, at the client's usual time, with no clash and (where forecast) no bad weather."""
    prefs = self.prefs()
    h, m = prefs["client_time"].get(client["id"], prefs["start"])
    now = datetime.now(TZ)
    out = []
    for ahead in range(1, days + 1):
        cand = datetime.combine(now.date() + timedelta(days=ahead), datetime.min.time(), tzinfo=TZ).replace(hour=h, minute=m)
        if cand.weekday() == 6 or cand.weekday() in prefs["days_off"]:
            continue
        if await self.crm.clashes(cand, minutes):
            continue
        if ahead <= 6 and await self.weather.for_job(client.get("address"), cand, minutes):
            continue
        out.append(cand)
        if len(out) == count:
            break
    return out


async def _offer_slots(self, send, client, note=None):
    minutes = await self.crm.usual_minutes(client["id"])
    slots = await self.free_slots(client, minutes)
    if not slots:
        await send(f"I couldn't find a free working day for {client['name']} in the next three weeks.")
        return
    row = [InlineKeyboardButton(f"{d:%a %-d %b}", callback_data=self.state.put(
        {"t": "slot_book", "client": client["id"], "when": d.isoformat(), "minutes": minutes, "note": note}))
        for d in slots]
    await send(f"Free days for {client['name']} ({hours_label(minutes / 60)} at {slots[0]:%H:%M}):",
               reply_markup=InlineKeyboardMarkup([row]))


# ---- suggestions: garden notes coming due, regulars gone quiet ----

async def _suggestions(self, context, chat, monday=False):
    today = datetime.now(TZ).date()
    sent = 0
    try:
        notes = await self.sb.select("garden_notes", {
            "select": "id,client_id,note,due_on", "done": "eq.false",
            "due_on": f"lte.{(today + timedelta(days=7)).isoformat()}", "order": "due_on", "limit": "10"})
    except Exception:
        log.warning("Garden notes unavailable", exc_info=True)
        notes = []
    for n in notes:
        if not n.get("client_id") or not n.get("due_on"):
            continue
        snooze = self.state.kv(f"gn:{n['id']}")
        if snooze and date.fromisoformat(snooze) > today:
            continue
        c = await self.crm.client(n["client_id"])
        if not c:
            continue
        due = date.fromisoformat(n["due_on"])
        when = "overdue" if due < today else ("due today" if due == today else f"due {due:%a %-d %b}")
        self.state.kv(f"gn:{n['id']}", (today + timedelta(days=7)).isoformat())
        await context.bot.send_message(chat, f"🌱 {poss(c['name'])} garden, {when}: {n['note'][:200]}",
                                       reply_markup=InlineKeyboardMarkup([[
                                           InlineKeyboardButton("Book…", callback_data=self.state.put(
                                               {"t": "sug_book", "client": c["id"], "note": n["note"][:120]})),
                                           InlineKeyboardButton("Done", callback_data=self.state.put(
                                               {"t": "gn_done", "id": n["id"]})),
                                           InlineKeyboardButton("Later", callback_data=self.state.put({"t": "eod_skip"}))]]))
        sent += 1
        if sent >= 4:
            break
    # Regulars due again: every morning, each one at most once a week (or two
    # after "Not now"), so it's caught early without nagging.
    shown = 0
    for c, gap, since in await self.quiet_regulars():
        snooze = self.state.kv(f"due:{c['id']}")
        if snooze and date.fromisoformat(snooze) > today:
            continue
        self.state.kv(f"due:{c['id']}", (today + timedelta(days=7)).isoformat())
        await context.bot.send_message(
            chat, f"🔁 {c['name']} is due again: usually {gap_words(gap)}, last visit {since} days ago, "
                  "and nothing's booked.",
            reply_markup=InlineKeyboardMarkup([[
                InlineKeyboardButton("Find a day", callback_data=self.state.put({"t": "sug_book", "client": c["id"]})),
                InlineKeyboardButton("Not now", callback_data=self.state.put({"t": "due_later", "client": c["id"]}))]]))
        shown += 1
        if shown >= 3:
            break


async def _quiet_regulars(self):
    today = datetime.now(TZ).date()
    visits = await self.sb.select("visits", {
        "select": "client_id,visit_date", "missed": "eq.false",
        "visit_date": f"gte.{(today - timedelta(days=180)).isoformat()}", "order": "visit_date"})
    by = {}
    for v in visits:
        by.setdefault(v["client_id"], set()).add(v["visit_date"])
    upcoming = {j["client_id"] for j in await self.sb.select("scheduled_jobs", {
        "select": "client_id", "status": "eq.scheduled", "starts_at": f"gte.{utc(datetime.now(TZ))}"})}
    out = []
    for cid, dates in by.items():
        days = sorted(date.fromisoformat(d) for d in dates)
        if len(days) < 3 or cid in upcoming:
            continue
        gaps = sorted((b - a).days for a, b in zip(days, days[1:]))
        gap = gaps[len(gaps) // 2]
        since = (today - days[-1]).days
        # As the app's Due again: a usual gap of five days or more, now passed
        # by a couple of days' grace.
        if gap < 5 or since < gap + 2:
            continue
        c = await self.crm.client(cid)
        if c and c.get("active", True):
            out.append((c, gap, since))
    return sorted(out, key=lambda x: -(x[2] / x[1]))


# ---- activity log ----

async def _show_done(self, send, which="today"):
    day = datetime.now(TZ).date() - timedelta(days=1 if which == "yesterday" else 0)
    with self.state.db() as c:
        rows = c.execute("SELECT * FROM activity WHERE substr(at,1,10)=? ORDER BY id", (day.isoformat(),)).fetchall()
    if not rows:
        await send(f"Nothing changed by me {which}.")
        return
    await send(f"📋 What I did {which} ({len(rows)}):")
    for r in rows:
        undo = json.loads(r["undo"]) if r["undo"] else None
        markup = InlineKeyboardMarkup([[InlineKeyboardButton("Undo", callback_data=self.state.put(undo))]]) if undo else None
        await send(f"{r['at'][11:16]} {r['text']}", reply_markup=markup)


async def _cmd_done(self, update, context):
    if not self.ok(update):
        return
    which = "yesterday" if context.args and context.args[0].lower().startswith("y") else "today"
    await self.show_done(update.message.reply_text, which)


# ---- goals ----

async def _goal_progress(self, g):
    d = json.loads(g["data"] or "{}")
    today = datetime.now(TZ).date()
    if g["kind"] == "fill":
        first, nxt = _month_bounds(d["year"], d["month"])
        off = self.prefs()["days_off"] | {6}
        work = [first + timedelta(days=i) for i in range((nxt - first).days) if (first + timedelta(days=i)).weekday() not in off]
        jobs = await self.sb.select("scheduled_jobs", {
            "select": "starts_at,status", "status": "neq.cancelled",
            "and": f"(starts_at.gte.{day_bounds(first)[0]},starts_at.lt.{day_bounds(nxt)[0]})"})
        booked = {job_start(j).date() for j in jobs}
        filled = len([w for w in work if w in booked])
        return f"{filled} of {len(work)} working days booked ({round(100 * filled / max(len(work), 1))}%)"
    if g["kind"] == "clients":
        new = [c for c in await self.crm.clients(fresh=True) if (c.get("created_at") or "")[:10] >= d["since"]]
        return f"{len(new)} of {d['target']} new clients so far"
    if g["kind"] == "takings":
        if d["period"] == "week":
            start = today - timedelta(days=today.weekday())
            end = start + timedelta(days=7)
            label = "this week"
        else:
            start, end = _month_bounds(d["year"], d["month"])
            label = f"in {start:%B}"
        rows = await self.sb.select("visits", {"select": "amount", "missed": "eq.false",
                                               "and": f"(visit_date.gte.{start},visit_date.lt.{end})"})
        got = sum(float(r["amount"]) for r in rows)
        return f"{money(got)} of {money(d['amount'])} {label} ({round(100 * got / max(d['amount'], 1))}%)"
    if g["kind"] == "unpaid":
        late = await self.crm.overdue_invoices(0)
        if not late:
            return "nothing overdue now 🎉"
        total = sum(round_js(float(i["total"]) - float(i.get("received") or 0)) for i in late)
        return f"{money(total)} still overdue on {len(late)} invoice{'s' if len(late) != 1 else ''}"
    return ""


async def _set_goal(self, msg, text):
    today = datetime.now(TZ).date()
    parsed = parse_goal(text, today)
    note_id = await self.team_note(f"Josh's goal: {text.strip()}")
    with self.state.db() as c:
        cur = c.execute("INSERT INTO goals(text, kind, data, created, note_id) VALUES(?,?,?,?,?)",
                        (text.strip(), parsed["kind"], json.dumps(parsed), today.isoformat(), note_id))
        gid = cur.lastrowid
    self.did(f"New goal: {text.strip()}")
    g = {"id": gid, "kind": parsed["kind"], "data": json.dumps(parsed)}
    progress = await self.goal_progress(g)
    how = {
        "fill": "I'll show how full it is every Monday, and suggest regulars to book.",
        "clients": "I'll count new clients every Monday.",
        "takings": "I'll show takings against it every Monday.",
        "unpaid": "I'll track what's overdue every Monday, and keep drafting reminders.",
    }.get(parsed["kind"], "I'll bring it up every Monday, and the team knows it too.")
    await msg.reply_text(f"🎯 Goal set: {text.strip()}\n" + (f"Now: {progress}\n" if progress else "") + how)


async def _goals_text(self):
    with self.state.db() as c:
        rows = c.execute("SELECT * FROM goals WHERE status='open' ORDER BY id").fetchall()
    lines = []
    for g in rows:
        try:
            p = await self.goal_progress(g)
        except Exception:
            log.warning("Goal progress failed", exc_info=True)
            p = ""
        lines.append(f"🎯 {g['text']}" + (f": {p}" if p else ""))
    return lines


async def _cmd_goals(self, update, context):
    if not self.ok(update):
        return
    with self.state.db() as c:
        rows = c.execute("SELECT * FROM goals WHERE status='open' ORDER BY id").fetchall()
    if not rows:
        await update.message.reply_text("No goals yet. Try: goal: fill January, or goal: get 5 new hedge clients")
        return
    for g in rows:
        p = await self.goal_progress(g)
        await update.message.reply_text(f"🎯 {g['text']}" + (f"\n{p}" if p else ""), reply_markup=InlineKeyboardMarkup([[
            InlineKeyboardButton("Done ✓", callback_data=self.state.put({"t": "goal_end", "id": g["id"], "status": "done"})),
            InlineKeyboardButton("Drop", callback_data=self.state.put({"t": "goal_end", "id": g["id"], "status": "dropped"}))]]))


async def _end_goal(self, gid, status):
    with self.state.db() as c:
        g = c.execute("SELECT * FROM goals WHERE id=?", (gid,)).fetchone()
        if not g:
            return None
        c.execute("UPDATE goals SET status=? WHERE id=?", (status, gid))
    await self.drop_team_note(g["note_id"])
    self.did(f"Goal {'reached' if status == 'done' else 'dropped'}: {g['text']}")
    return g["text"]


# ---- a name ----

async def _set_persona(self, msg, name):
    name = name.strip().title()
    self.state.kv("persona", name)
    await self.team_note(f"Josh calls the assistant {name}. In Telegram, the team's replies appear as {name}.")
    await msg.reply_text(f"👋 I'm {name} now. I'll speak for the whole team here; you can still talk to "
                         "Ivy, Rowan, Sage, Basil or Fern by starting with their name.")


for _name, _fn in {
    "prefs": _prefs_crm_or_local, "local_prefs": _prefs_sync, "refresh_prefs": _refresh_prefs,
    "move_local_prefs": _move_local_prefs, "save_week": _save_week, "save_client_time": _save_client_time,
    "pref_warnings": _pref_warnings, "team_note": _team_note,
    "drop_team_note": _drop_team_note, "did": _did, "_share_activity": _share_activity, "persona": _persona, "remember": _remember,
    "forget": _forget, "forget_one": _forget_one, "cmd_memory": _cmd_memory, "free_slots": _free_slots,
    "offer_slots": _offer_slots, "suggestions": _suggestions, "quiet_regulars": _quiet_regulars,
    "show_done": _show_done, "cmd_done": _cmd_done, "goal_progress": _goal_progress, "set_goal": _set_goal,
    "goals_text": _goals_text, "cmd_goals": _cmd_goals, "end_goal": _end_goal, "set_persona": _set_persona,
}.items():
    setattr(Secretary, _name, _fn)


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    logging.getLogger().addHandler(ALERTS)
    s = Secretary()
    if not s.allowed:
        log.warning("ALLOWED_USER_IDS is empty: I'll only answer /whoami until you set it.")
    app = Application.builder().token(env("TELEGRAM_BOT_TOKEN", required=True)).post_init(s.post_init).build()
    app.add_handler(CommandHandler(["start", "help"], s.cmd_start))
    app.add_handler(CommandHandler("whoami", s.cmd_whoami))
    app.add_handler(CommandHandler("today", s.cmd_today))
    app.add_handler(CommandHandler("tomorrow", s.cmd_tomorrow))
    app.add_handler(CommandHandler("week", s.cmd_week))
    app.add_handler(CommandHandler("unbilled", s.cmd_unbilled))
    app.add_handler(CommandHandler("owed", s.cmd_owed))
    app.add_handler(CommandHandler("reminders", s.cmd_reminders))
    app.add_handler(CommandHandler("invoice", s.cmd_invoice))
    app.add_handler(CommandHandler("update", s.cmd_update))
    app.add_handler(CommandHandler("memory", s.cmd_memory))
    app.add_handler(CommandHandler("done", s.cmd_done))
    app.add_handler(CommandHandler("month", s.cmd_month))
    app.add_handler(CommandHandler("rates", s.cmd_rates))
    app.add_handler(CommandHandler("quotes", s.cmd_quotes))
    app.add_handler(CommandHandler("goals", s.cmd_goals))
    app.add_handler(CommandHandler("disk", s.cmd_disk))
    app.add_handler(CommandHandler("selftest", s.cmd_selftest))
    app.add_handler(CommandHandler("misses", s.cmd_misses))
    app.add_error_handler(s.on_error)
    app.add_handler(CallbackQueryHandler(s.on_button))
    app.add_handler(MessageHandler(filters.PHOTO | filters.Document.IMAGE, s.on_photo))
    app.add_handler(MessageHandler(filters.VOICE | filters.AUDIO, s.on_voice))
    app.add_handler(MessageHandler(filters.TEXT & ~filters.COMMAND, s.on_text))
    if not app.job_queue:
        raise SystemExit('Install the scheduler: pip install "python-telegram-bot[job-queue]"')
    app.job_queue.run_repeating(s.tick_reminders, interval=30, first=5)
    app.job_queue.run_repeating(s.tick_shared_reminders, interval=60, first=20)
    app.job_queue.run_repeating(s.tick_updates, interval=180, first=20)
    app.job_queue.run_repeating(s.tick_briefing, interval=60, first=10)
    app.job_queue.run_repeating(s.tick_end_of_day, interval=60, first=15)
    app.job_queue.run_repeating(s.tick_health, interval=300, first=30)
    app.job_queue.run_repeating(s.tick_disk, interval=3600, first=60)
    app.job_queue.run_repeating(lambda ctx: s.refresh_prefs(), interval=300, first=3)
    app.job_queue.run_repeating(s.tick_weekly, interval=60, first=25)
    app.job_queue.run_repeating(s.tick_monthly, interval=60, first=35)
    app.job_queue.run_repeating(s.tick_followups, interval=60, first=40)
    app.job_queue.run_repeating(s.tick_chasers, interval=60, first=35)
    app.job_queue.run_repeating(s.tick_auto_update, interval=600, first=120)
    app.job_queue.run_repeating(s.tick_update_result, interval=15, first=10)
    app.job_queue.run_repeating(s.tick_backup, interval=900, first=90)
    app.job_queue.run_repeating(s.tick_alerts, interval=60, first=45)
    app.job_queue.run_repeating(s.tick_replay, interval=600, first=150)
    app.job_queue.run_repeating(s.tick_replay_news, interval=600, first=50)
    log.info("JWGS Secretary running.")
    app.run_polling()


if __name__ == "__main__":
    main()
