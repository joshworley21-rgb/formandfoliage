"""
The CRM for the Telegram bot: signing in, reading and saving, the weather, and
coping with dropped connections. Knows nothing about messages or their wording.
"""

import asyncio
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
import time
import uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import quote
from zoneinfo import ZoneInfo

import httpx
from telegram import InlineKeyboardButton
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
        self.tax_percent = 0.0  # what he puts aside for tax; set from TAX_RESERVE_PERCENT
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
            "select": "client_id,hours,amount,materials_cost,missed",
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
        after = self.after_tax(ta, sum(float(r.get("materials_cost") or 0) for r in rows))
        lines = [f"📊 Week of {monday:%a %d %b}", f"{hours_label(th)} · {money(ta)}", *([after] if after else []), ""]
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

    def after_tax(self, work, materials, profit=None):
        """What's left once tax is put aside: his percentage of the work less its materials,
        as the app's tax pot does it. "" when there's none to take off."""
        tax = round_js(max(0.0, work - materials) * self.tax_percent / 100)
        if tax <= 0:
            return ""
        left = (f"about {money(work - tax)} of the work done" if profit is None else
                f"about {money(profit - tax)} profit, {money(work - tax)} of the work done")
        return f"🧮 After tax: {left} ({money(tax)} put aside at {self.tax_percent:g}%)"

    @_remembered
    async def stats_text(self, metric, frm=None, to=None, client_name=None):
        """One figures question answered from the CRM. Plain sums, no AI."""
        today = datetime.now(TZ).date()
        if metric == "owed":
            return await self.owed_text()
        if metric == "expected" and not client_name:
            return await self.coming_in_text(today)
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
                after = self.after_tax(earned, mats)
                return (f"💷 Work done{who} {span}: {money(earned)}{extra}\n"
                        f"{len(rows)} visit{'s' if len(rows) != 1 else ''} · {hours_label(hours)}{rate}"
                        + (f"\n{after}" if after else ""))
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
            profit = round_js(earned - mats - costs)
            after = self.after_tax(earned, mats, profit)
            return (f"📈 {span[:1].upper() + span[1:]}: work done {money(earned)}"
                    + (f", less {money(mats)} of materials" if mats else "")
                    + f", running costs about {money(costs)} → {money(profit)} profit before tax."
                    + (f"\n{after}" if after else ""))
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

    async def coming_in_text(self, today):
        """This month's money: paid in, still owed, and not sent yet, with the totals."""
        start, end = today.replace(day=1), today + timedelta(days=1)
        fields = "total,received,subtotal,due_date"
        paid = await self.sb.select("invoices", {
            "select": fields, "and": f"(paid_at.gte.{start}T00:00:00Z,paid_at.lt.{end}T00:00:00Z)"})
        sent = await self.sb.select("invoices", {"select": fields, "status": "eq.sent"})
        drafts = await self.sb.select("invoices", {"select": fields, "status": "eq.draft"})
        visits = await self.sb.select("visits", {
            "select": "amount", "billed": "eq.false", "missed": "eq.false", "invoice_id": "is.null"})

        def add_up(rows, amount):
            """The money, and the part of it that isn't VAT."""
            gross = [(amount(r), float(r["total"]), float(r.get("subtotal") or r["total"])) for r in rows]
            return (round_js(sum(a for a, _, _ in gross)),
                    round_js(sum(a * net / total if total else a for a, total, net in gross)))
        balance = lambda r: max(0.0, float(r["total"]) - float(r.get("received") or 0))
        sent = [r for r in sent if balance(r) > 0]
        got, got_net = add_up(paid, lambda r: float(r.get("received") or r["total"]))
        owed, owed_net = add_up(sent, balance)
        late = add_up([r for r in sent if r.get("due_date") and r["due_date"] < today.isoformat()], balance)[0]
        draft, draft_net = add_up(drafts, balance)
        unbilled = round_js(sum(float(v["amount"] or 0) for v in visits))

        def total(label, gross, net):
            tax = round_js(net * self.tax_percent / 100)
            return f"{label}: {money(gross)}" + (
                f"\n   🧮 about {money(gross - tax)} after putting {money(tax)} aside for tax" if tax > 0 else "")
        n = lambda rows, what: f"{len(rows)} {what}{'s' if len(rows) != 1 else ''}"
        lines = [f"💷 {today:%B}", f"• Paid in so far: {money(got)}",
                 f"• Still owed: {money(owed)} on {n(sent, 'invoice')}" + (f" ({money(late)} overdue)" if late else ""),
                 "", total("Once those are paid", got + owed, got_net + owed_net)]
        if draft or unbilled:
            lines.append("")
            if draft:
                lines.append(f"• Not sent yet: {money(draft)} on {n(drafts, 'draft')}")
            if unbilled:
                lines.append(f"• Not invoiced yet: {money(unbilled)} of work")
            lines += ["", total("With that too", got + owed + draft + unbilled, got_net + owed_net + draft_net + unbilled)]
        return "\n".join(lines)

    async def costs_between(self, start, end):
        rows = await self.sb.select("running_costs", {"select": "amount,frequency,spent_on"})
        days = (end - start).days + 1
        per_year = sum(float(r["amount"]) * self.COST_PER_YEAR.get((r.get("frequency") or "monthly").lower(), 12)
                       for r in rows)
        # One-off expenses count in full, on the day they were paid.
        one_offs = sum(float(r["amount"]) for r in rows if (r.get("frequency") or "").lower() == "one_off"
                       and r.get("spent_on") and start <= date.fromisoformat(r["spent_on"][:10]) <= end)
        return round_js(per_year * days / 365 + one_offs)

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
            "materials": round_js(sum(float(v.get("materials_cost") or 0) for v in visits)),
            "hours": sum(float(v["hours"]) for v in visits),
            "visits": len(visits),
            "net_invoiced": round_js(sum(float(i.get("subtotal") or i["total"]) for i in invoiced)),
            "paid": round_js(sum(float(i.get("received") or i["total"]) for i in paid)),
            "costs": await self.costs_between(start, end),
        }

    async def month_text(self, today):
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
                 (f"🧾 Materials: {money(now['materials'])}\n" if now["materials"] else "")
                 + f"🔧 Running costs: about {money(now['costs'])}",
                 f"📈 Profit: about {money(now['work'] - now['materials'] - now['costs'])} before tax"]
        after = self.after_tax(now["work"], now["materials"], now["work"] - now["materials"] - now["costs"])
        if after:
            lines.append(after)
        if self.tax_percent > 0 and now["net_invoiced"] > 0:
            lines.append(f"🏦 For the pot from last month's invoices: about "
                         f"{money(now['net_invoiced'] * self.tax_percent / 100)} "
                         f"({self.tax_percent:g}% of the {money(now['net_invoiced'])} invoiced, before VAT)")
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
