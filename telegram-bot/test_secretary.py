"""Drives the bot against a pretend Supabase and Telegram to check each path."""
import asyncio, base64, json, os, re, sys, tempfile, time, uuid
from datetime import date, datetime, timedelta
from types import SimpleNamespace as NS
from urllib.parse import parse_qsl, urlparse

import httpx

tmp = tempfile.mkdtemp()
os.environ.update(TELEGRAM_BOT_TOKEN="1:x", ALLOWED_USER_IDS="42", SUPABASE_URL="https://x.supabase.co",
                  SUPABASE_ANON_KEY="anon", CRM_EMAIL="josh@example.com", SUPABASE_SERVICE_ROLE_KEY="svc",
                  DATA_DIR=tmp)
sys.path.insert(0, os.path.dirname(__file__))
import crm, wording
import jwgs_secretary as J


def patch(name, value):
    """Set something (the clock, the retry waits) in every part of the bot that uses it."""
    for part in (J, crm, wording):
        if hasattr(part, name):
            setattr(part, name, value)


TZ = crm.TZ
now = datetime.now(TZ)
today = now.date()
UID = "user-1"
DB = {
    "clients": [
        {"id": "c1", "user_id": UID, "name": "Hazel Brooks", "address": "4 Oakwood Rd\nLeeds LS6 2AB", "billing_mode": "hourly", "hourly_rate": 25, "fixed_price": 0, "active": True, "phone": None, "email": None},
        {"id": "c2", "user_id": UID, "name": "Tom Fisher", "address": "9 Mill Lane", "billing_mode": "fixed", "hourly_rate": 0, "fixed_price": 60, "active": True, "phone": None, "email": None},
        {"id": "c3", "user_id": UID, "name": "Tom Hale", "greeting_name": "Tommy", "address": "1 High St", "phone": "07700 900123", "billing_mode": "hourly", "hourly_rate": 30, "fixed_price": 0, "active": True, "email": None},
    ],
    "scheduled_jobs": [
        {"id": "j1", "client_id": "c1", "starts_at": crm.utc(now.replace(hour=9, minute=0)), "duration_minutes": 120, "status": "scheduled", "notes": "Hedge", "visit_id": None},
        {"id": "j2", "client_id": "c2", "starts_at": crm.utc(now.replace(hour=13, minute=0)), "duration_minutes": 60, "status": "scheduled", "notes": None, "visit_id": None},
        {"id": "j0", "client_id": "c3", "starts_at": crm.utc(now - timedelta(days=10)), "duration_minutes": 60, "status": "done", "notes": None, "visit_id": None},
    ],
    "visits": [{"id": "v0", "client_id": "c3", "visit_date": str(today), "hours": 2, "amount": 60, "billed": False, "missed": False, "invoice_id": None}],
    "garden_notes": [], "job_photos": [],
    "team_notes": [], "assistant_activity": [], "owner_reminders": [], "job_series": [],
    "settings": [{"user_id": UID, "vat_registered": True, "vat_rate": 20, "business_name": "JW Garden Services"}],
    "invoices": [{"id": "i7", "client_id": "c2", "number": "INV-7", "total": 120, "received": 0, "due_date": str(today - timedelta(days=3)), "issue_date": str(today - timedelta(days=20)), "status": "sent"},
                 {"id": "i5", "client_id": "c2", "number": "INV-5", "total": 80, "received": 30, "due_date": str(today - timedelta(days=30)), "issue_date": str(today - timedelta(days=40)), "status": "sent"}],
}
CALLS = []
UPLOADS = []
TEAM_REPLY = {}
WAITING = []
INVOICES = []
ROUTE = []  # what the interpreter (bot-route) answers next; empty = unavailable


DROPS = []      # [method, path ending, "before" or "after", how many times]
DROPS_OFF = []


def drop(method, path):
    for d in DROPS:
        if not DROPS_OFF and d[3] > 0 and d[0] == method and path.endswith(d[1]):
            d[3] -= 1
            return d[2]


def match(row, k, v):
    if k in ("select", "order", "limit"):
        return True
    if k == "and":
        return all(match(row, *c.split(".", 1)) for c in v.strip("()").split(","))
    op, val = v.split(".", 1)
    cell = row.get(k)
    if op == "eq":
        return str(cell).lower() == val.lower() if isinstance(cell, bool) else str(cell) == val
    if op == "is":
        return cell is None
    if op == "gte":
        return str(cell) >= val
    if op == "lt":
        return str(cell) < val
    if op == "lte":
        return str(cell) <= val
    if op == "neq":
        return str(cell) != val
    if op == "in":
        return str(cell) in val.strip("()").split(",")
    raise ValueError(op)


def handler(req: httpx.Request):
    u = urlparse(str(req.url))
    q = parse_qsl(u.query)
    body = json.loads(req.content) if req.content and req.headers.get("content-type", "").startswith("application/json") else None
    CALLS.append((req.method, u.path, q, body))
    lost = drop(req.method, u.path)
    if lost == "before":
        raise httpx.ConnectError("no signal")
    if lost == "after":  # it's saved, but the answer never arrives
        DROPS_OFF.append(1)
        try:
            handler(req)
        finally:
            DROPS_OFF.pop()
        raise httpx.ReadTimeout("no answer")
    if u.hostname == "api.postcodes.io":
        return httpx.Response(200, json={"result": {"latitude": 53.8, "longitude": -1.55}})
    if u.hostname == "api.open-meteo.com":
        base = datetime(today.year, today.month, today.day)
        N = 168
        times = [(base + timedelta(hours=i)).strftime("%Y-%m-%dT%H:%M") for i in range(N)]
        rainy = lambda i: 24 + 8 <= i < 24 + 12   # tomorrow 08:00-12:00
        return httpx.Response(200, json={"hourly": {"time": times,
            "precipitation_probability": [90 if rainy(i) else 10 for i in range(N)],
            "precipitation": [1.5 if rainy(i) else 0 for i in range(N)],
            "temperature_2m": [-2 if i < 10 else 6 for i in range(N)],
            "wind_gusts_10m": [20] * N}})
    if u.path == "/auth/v1/admin/generate_link":
        assert req.headers["authorization"] == "Bearer svc"
        return httpx.Response(200, json={"hashed_token": "h", "id": UID})
    if u.path == "/auth/v1/verify":
        return httpx.Response(200, json={"access_token": "tok", "refresh_token": "r", "expires_in": 3600, "user": {"id": UID}})
    assert req.headers["authorization"] == "Bearer tok", req.headers
    if u.path == "/rest/v1/rpc/next_quote_number":
        assert body == {"_user_id": UID}, body
        return httpx.Response(200, json="Q-0007")
    if u.path.startswith("/rest/v1/"):
        t = u.path.split("/")[-1]
        rows = DB[t]
        sel = [r for r in rows if all(match(r, k, v) for k, v in q)]
        if req.method == "GET":
            order = dict(q).get("order", "")
            if order:
                col = order.split(".")[0]
                sel.sort(key=lambda r: r.get(col) or "", reverse=order.endswith(".desc"))
            if "limit" in dict(q):
                sel = sel[: int(dict(q)["limit"])]
            return httpx.Response(200, json=sel)
        if req.method == "POST":
            for new in body if isinstance(body, list) else [body]:
                if new.get("id") and any(r.get("id") == new["id"] for r in rows):
                    assert "ignore-duplicates" in req.headers.get("prefer", ""), "409 duplicate"
                    continue
                rows.append(new)
            return httpx.Response(201)
        if req.method == "PATCH":
            for r in sel:
                r.update(body)
            return httpx.Response(204)
        if req.method == "DELETE":
            for r in sel:
                rows.remove(r)
            return httpx.Response(204)
    if u.path == "/functions/v1/team":
        if body["action"] == "send":
            return httpx.Response(200, json=TEAM_REPLY)
        if body["action"] == "done":
            return httpx.Response(200, json={"ok": True})
        if body["action"] == "waiting_unused":
            pass
        if body["action"] == "waiting":
            return httpx.Response(200, json={"messages": WAITING})
        if body["action"] == "reminders":
            # A small stand-in for the team function's reminders.
            rows = DB["owner_reminders"]
            if body.get("op") == "save":
                fields = {"text": body["text"], "due_at": body.get("due_at") or None,
                          "repeat": body.get("repeat") or "none", "notified_at": None}
                if body.get("id"):
                    next(r for r in rows if r["id"] == body["id"]).update(fields)
                else:
                    rows.append({"id": f"rem{len(rows) + 1}", "done_at": None, "source": body.get("source", "app"), **fields})
            elif body.get("op") == "done":
                next(r for r in rows if r["id"] == body["id"])["done_at"] = "2026-12-18T00:00:00+00:00"
            return httpx.Response(200, json={"reminders": [r for r in rows if not r.get("done_at")]})
    if u.path == "/functions/v1/bot-route":
        if not ROUTE:
            return httpx.Response(503, json={"error": "AI not set up"})
        return httpx.Response(200, json=ROUTE.pop(0))
    if u.path == "/functions/v1/invoice-payments":
        inv = next(i for i in DB["invoices"] if i["id"] == body["invoiceId"])
        if body["requestId"] in inv.setdefault("receipts", []):
            return httpx.Response(200, json={"remaining": inv["total"] - inv["received"]})
        if round((inv["total"] - inv["received"]) * 100) != body["expectedPence"]:
            return httpx.Response(500, json={"error": "Check the current balance before recording a payment"})
        inv["receipts"].append(body["requestId"])
        inv["received"] += body["pence"] / 100
        if inv["received"] >= inv["total"]: inv["status"] = "paid"
        return httpx.Response(200, json={"remaining": inv["total"] - inv["received"]})
    if u.path == "/functions/v1/create-invoice":
        vs = [v for v in DB["visits"] if v["id"] in body["visitIds"] and not v["billed"]]
        sub = round(sum(v["amount"] for v in vs) + sum(round(ln["quantity"] * ln["unitPrice"], 2) for ln in body.get("lines") or []), 2)
        tot = round(sub * 1.2, 2)
        if tot != body["expectedTotal"]:
            return httpx.Response(500, json={"error": "Invoice total changed. Check the draft before billing."})
        for v in vs: v["billed"] = True; v["invoice_id"] = body["requestId"]
        INVOICES.append(body)
        DB["invoices"].append({"id": body["requestId"], "client_id": body["clientId"], "number": "INV-8", "total": tot,
                               "received": 0, "status": "draft", "due_date": None, "issue_date": str(today),
                               "created_at": f"{today}T23:59:{len(INVOICES):02d}"})
        return httpx.Response(200, json={"invoiceId": body["requestId"], "number": "INV-8", "total": tot})
    if u.path == "/functions/v1/invoice-link":
        assert body.get("render") is True, body
        return httpx.Response(200, json={"url": f"https://invoice.example.co.uk/tok{body['invoiceId'][:4]}",
                                         "pdf": base64.b64encode(b"%PDF-1.7 drawn").decode()})
    if u.path == "/functions/v1/send-invoice-email":
        assert body.get("render") is True and body.get("requestId"), body
        inv = next(i for i in DB["invoices"] if i["id"] == body["invoiceId"])
        inv["status"] = "sent"
        to = next(c for c in DB["clients"] if c["id"] == inv["client_id"]).get("email")
        return httpx.Response(200, json={"sent": True, "to": to})
    if u.path.startswith("/storage/v1/object/job-photos/"):
        UPLOADS.append((u.path, req.headers["content-type"], len(req.content)))
        return httpx.Response(200, json={})
    return httpx.Response(404, text="no route " + u.path)


out = []


class Msg:
    def __init__(self, text=None, photo=None, caption=None):
        self.text, self.photo, self.caption, self.document, self.voice, self.audio = text, photo, caption, None, None, None
        self.chat_id = 42
    async def reply_text(self, t, reply_markup=None, parse_mode=None):
        out.append((t, reply_markup))
        m = Msg(t); return m
    async def edit_text(self, t, reply_markup=None, parse_mode=None):
        out.append(("EDIT " + t, reply_markup)); self.text = t
    def get_bot(self):
        return BOT


class Bot:
    async def send_chat_action(self, *a): pass
    async def send_message(self, chat, t, reply_markup=None, parse_mode=None): out.append((f"PUSH {chat}: {t}", reply_markup))
    async def send_document(self, chat, document=None, filename=None, caption=None, **kw):
        out.append((f"DOC {filename} {len(document)}b: {caption}", None))
    async def get_file(self, fid):
        async def dl(): return bytearray(b"jpegdata")
        return NS(download_as_bytearray=dl)


BOT = Bot()


def upd(msg, uid=42):
    return NS(message=msg, effective_message=msg, effective_user=NS(id=uid, full_name="Josh"),
              effective_chat=NS(id=uid, type="private"))


ctx = NS(bot=BOT, args=[])


def buttons(i=-1):
    m = out[i][1]
    return [(b.text, b.callback_data) for row in m.inline_keyboard for b in row] if m else []


async def press(data, msg):
    q = NS(data=data, from_user=NS(id=42), message=msg)
    async def ans(*a): pass
    q.answer = ans
    await s.on_button(NS(callback_query=q), ctx)


async def dropped_connections(show):
    """Nothing lost, nothing saved twice, when the signal goes."""
    patch("RETRY_WAITS", (0, 0))
    now, day = datetime.now(TZ), str(datetime.now(TZ).date())
    s.state.kv("away_until", "")
    s.state.kv("photo_waiting", "")
    s.state.kv("correcting", "")
    DB["clients"].append({"id": "d1", "user_id": UID, "name": "Zelda Quill", "address": None, "phone": None, "email": None,
                          "billing_mode": "hourly", "hourly_rate": 20, "fixed_price": 0, "active": True})
    s.crm._clients_at = 0
    mine = lambda: [v for v in DB["visits"] if v["client_id"] == "d1"]
    label = lambda text: [b for t, m in out if m for row in m.inline_keyboard for b in row if b.text == text][-1].callback_data
    say = lambda text: s.on_text(upd(Msg(text)), ctx)
    down = {"left": 0}

    class Patchy(Bot):
        async def send_message(self, chat, t, reply_markup=None, parse_mode=None):
            if down["left"] > 0:
                down["left"] -= 1
                raise J.NetworkError("no signal")
            await Bot.send_message(self, chat, t, reply_markup)
    patchy = NS(bot=Patchy(), args=[])
    out.clear()

    # Undoing one lot of materials leaves the others, and the hours.
    await say("log 2 hours at Zelda"); hours_undo = label("Undo")
    await say("£42 bark for Zelda"); bark = label("Undo")
    await say("£10 twine for Zelda")
    v = mine()[0]; assert v["amount"] == 92 and v["materials_cost"] == 52, v
    again = s.state.put(s.state.get(bark))  # the same Undo, as /done shows it
    await press(bark, Msg("bark")); await press(again, Msg("bark"))
    assert v["amount"] == 50 and v["materials_cost"] == 10 and v["materials_note"] == "twine", v
    await press(hours_undo, Msg("hours"))
    assert mine() == [v] and v["hours"] == 0 and v["amount"] == 10, v
    DB["visits"].remove(v)
    await say("£5 string for Zelda"); a = label("Undo")
    await say("£6 canes for Zelda"); b = label("Undo")
    await press(a, Msg("string")); assert mine()[0]["amount"] == 6 and mine()[0]["description"] == "canes", mine()
    await press(b, Msg("canes")); assert not mine(); show("undoing materials takes off just those")

    # Saved, but the answer never came: asked again, still one visit.
    DROPS[:] = [["POST", "/visits", "after", 2]]
    await say("log 1 hour at Zelda"); assert len(mine()) == 1 and "✓ Logged" in out[-1][0], out
    DB["visits"].remove(mine()[0]); show("hours logged once through a drop")

    # The hours save but the job can't be closed: not called a failure, and closed later.
    job = {"id": "dj", "client_id": "d1", "starts_at": crm.utc(now.replace(hour=12, minute=0)), "duration_minutes": 60,
           "status": "scheduled", "notes": None, "visit_id": None}
    DB["scheduled_jobs"].append(job)
    DROPS[:] = [["PATCH", "/scheduled_jobs", "before", 3]]
    await say("log 1 hour at Zelda"); assert "✓ Logged" in out[-1][0] and job["status"] == "scheduled", out
    await s.tick_health(ctx); assert job["status"] == "done" and job["visit_id"] == mine()[0]["id"], job
    await press(label("Undo"), Msg("x")); assert job["status"] == "scheduled" and not mine(); show("job closed later")

    # Buttons work a second time, and only once.
    inv = {"id": "di", "client_id": "d1", "number": "INV-D", "total": 100, "received": 0, "status": "sent",
           "due_date": day, "issue_date": day}
    DB["invoices"].append(inv)
    await say("Zelda paid £40"); key = label("Record it")
    DROPS[:] = [["POST", "/invoice-payments", "before", 1], ["POST", "/invoice-payments", "after", 1]]
    await press(key, Msg("Record?")); assert "connection dropped" in out[-1][0] and label("Try again") == key, out
    await press(key, Msg("Record?")); assert inv["received"] == 40 and "✓ Recorded" in out[-1][0], (inv, out)
    n = len(DB["scheduled_jobs"]); DROPS[:] = [["POST", "/scheduled_jobs", "after", 3]]
    key = s.state.put({"t": "book_do", "client": "d1", "when": (now + timedelta(days=5)).isoformat(), "minutes": 60})
    await press(key, Msg("Book?")); await press(key, Msg("Book?"))
    assert len(DB["scheduled_jobs"]) == n + 1 and "✓ Booked" in out[-1][0], out
    show("failed buttons can be tapped again")

    # It worked but Telegram dropped: he's told so, and isn't invited to do it again.
    class Lost(Msg):
        async def edit_text(self, *a, **k): raise J.NetworkError("no signal")
    key = s.state.put({"t": "note_pick", "client": "d1", "note": "prune"})
    await press(key, Lost("Which client?")); assert "That's done" in out[-1][0] and not s.state.get(key), out
    out.clear()

    # Several commands: trying again carries on from the one that failed.
    DB["visits"][:] = [x for x in DB["visits"] if x["client_id"] != "d1"]
    key = s.state.put({"t": "route_do", "text": "both", "commands": ["log 1 hour at Zelda", "note for Zelda: feed roses"]})
    DROPS[:] = [["POST", "/garden_notes", "before", 3]]
    await press(key, Msg("Reading that as")); assert label("Try again") == key
    await press(key, Msg("Reading that as"))
    assert len(mine()) == 1 and DB["garden_notes"][-1]["note"] == "feed roses", mine(); show("several commands, one drop")
    DROPS.clear()

    # An enquiry waits for the signal rather than vanishing.
    WAITING[:] = [{"id": "dw1", "content": "Enquiry from Ann", "urgent": True, "helper": "ivy", "created_at": "1"},
                  {"id": "dw2", "content": "Enquiry from Bob", "urgent": True, "helper": "ivy", "created_at": "2"}]
    down["left"] = 3
    await s.tick_updates(patchy); assert not out
    await s.tick_updates(patchy); await s.tick_updates(patchy)
    assert [("Ann" in t, "Bob" in t) for t, _ in out] == [(True, False), (False, True)], out
    WAITING.clear(); show("enquiries sent once the signal is back")

    # A reminder too; and if only the CRM can't be told, he still gets it once.
    r = {"id": "dr", "text": "ring Zelda", "due_at": crm.utc(now - timedelta(minutes=1)), "repeat": "none", "done_at": None, "notified_at": None}
    DB["owner_reminders"][:] = [r]; down["left"] = 1
    await s.tick_shared_reminders(patchy); assert not out and not r["notified_at"]
    DROPS[:] = [["PATCH", "/owner_reminders", "before", 3]]
    await s.tick_shared_reminders(patchy); await s.tick_shared_reminders(patchy)
    assert len(out) == 1 and r["notified_at"], (out, r); DROPS.clear(); show("reminder sent once the signal is back")

    # The morning briefing tries again; if the morning passes, he's told.
    real, clock = J.datetime, {"h": 7}
    s.briefing = "07:00"

    class At(datetime):
        @classmethod
        def now(cls, tz=None): return real.now(tz).replace(hour=clock["h"], minute=1)
    patch("datetime", At)
    try:
        s.state.kv("held_updates", json.dumps([{"id": "h1", "content": "From Fern", "helper": "fern"}]))
        s.state.kv("briefed", ""); down["left"] = 3
        await s.tick_briefing(patchy); assert not out
        await s.tick_briefing(patchy); assert "morning" in out[0][0] or "Welcome" in out[0][0], out
        assert any("From Fern" in t for t, _ in out) and s.state.kv("held_updates") == "[]", out
        n = len(out); await s.tick_briefing(patchy); assert len(out) == n; show("briefing sent once the signal is back")
        s.state.kv("briefed", ""); down["left"] = 3
        await s.tick_briefing(patchy); clock["h"] = 12; down["left"] = 0
        await s.tick_briefing(patchy); await s.tick_briefing(patchy)
        assert len(out) == 1 and "didn't go out" in out[0][0], out; show("briefing missed: says so once")
    finally:
        patch("datetime", real)


async def after_tax(show):
    """Work done and profit, before and after tax."""
    out.clear()
    kept = {t: DB.get(t, []) for t in ("visits", "running_costs")}
    today = datetime.now(TZ).date(); first = today.replace(day=1)
    visit = lambda day, amount, mats: {"id": f"t{day}{amount}", "client_id": "c1", "visit_date": str(day), "hours": 10, "amount": amount,
                                       "materials_cost": mats, "missed": False, "billed": False, "invoice_id": None}
    last = first - timedelta(days=1)
    DB["visits"] = [visit(today, 1000, 100), visit(last, 500, 0)]
    DB["running_costs"] = [{"id": "x", "amount": 50, "frequency": "one_off", "spent_on": str(today)},
                           {"id": "y", "amount": 999, "frequency": "one_off", "spent_on": str(first - timedelta(days=80))}]
    try:
        # 26% of the £900 after materials is £234.
        for text in ("profit this month", "What's my profit and revenue this month after tax?", "after tax", "take home this month?",
                     "How much have I earnt this month after tax"):
            await s.on_text(upd(Msg(text)), ctx)
            assert "£850.00 profit before tax" in out[-1][0] and "£616.00 profit, £766.00 of the work done (£234.00" in out[-1][0], (text, out[-1])
        await s.on_text(upd(Msg("revenue after tax this month")), ctx)
        assert "£1,000.00" in out[-1][0] and "about £766.00 of the work done" in out[-1][0], out[-1]
        await s.on_text(upd(Msg("profit last month")), ctx); assert "£370.00 profit" in out[-1][0], out[-1]
        assert "After tax: about £766.00" in await s.crm.week_text() or last >= today - timedelta(days=today.weekday())
        text = await s.crm.month_text(today); assert "Profit: about £500.00 before tax" in text and "£370.00 profit" in text, text
        d = date(2026, 12, 28)  # a Monday
        month, week = ("2026-12-01", "2026-12-28"), ("2026-12-28", "2026-12-28")
        for text, want in {
            "How much have I earnt this month after tax": ("profit", *month),
            "how much have i earned this month": ("earned", *month),
            "How much did we make last week after tax?": ("profit", "2026-12-21", "2026-12-27"),
            "what have I made this week": ("earned", *week),
            "What’s my take-home pay this month?": ("profit", *month),
            "how much tax should I put aside this month": None,  # "should" isn't known: the interpreter's
            "how much do I put aside for tax this month": ("profit", *month),
            "what will I have left after tax this month": ("profit", *month),
            "revenue after tax last month": ("earned", "2026-11-01", "2026-11-30"),
            "How much did I earn in November after tax": ("profit", "2026-11-01", "2026-11-30"),
            "profit last december": ("profit", "2025-12-01", "2025-12-31"),
            "profit this tax year": ("profit", "2026-04-06", "2026-12-28"),
            "income last year": ("earned", "2025-01-01", "2025-12-31"),
            "after tax": ("profit", *month), "profit": ("profit", *month),
            "profit from Hazel's hedge": None, "note for Hazel: income tax letter": None, "how do I make more profit?": None,
            "how much have I earned from Hazel this month": None, "how much have I been paid this month": None,
            "what is income tax": None, "what have I got on this week": None, "what is on today": None, "take £20 off": None,
            "what's left to invoice": None, "am I off this week": None, "what's left today": None, "how much is the work": None, "earned 3 hours": None,
        }.items():
            assert wording.money_question(text, d) == want, (text, wording.money_question(text, d))
        s.crm.tax_percent = 0
        await s.on_text(upd(Msg("profit this month")), ctx); assert "After tax" not in out[-1][0], out[-1]
        # Nothing earned: no tax, and no minus signs where they'd mislead.
        s.crm.tax_percent = 26.0; DB["visits"] = []
        await s.on_text(upd(Msg("profit this month")), ctx); assert "After tax" not in out[-1][0], out[-1]
    finally:
        DB.update(kept)
    show("profit and revenue after tax")


async def coming_in(show):
    """What this month comes to once everyone's paid."""
    out.clear()
    kept = {t: DB.get(t, []) for t in ("visits", "invoices")}
    today = datetime.now(TZ).date()
    inv = lambda i, status, total, received=0, net=None, due=None, paid=None: {
        "id": i, "client_id": "c1", "number": i, "status": status, "total": total, "subtotal": net or total, "received": received,
        "due_date": str(due or today), "issue_date": str(today), "paid_at": paid}
    DB["invoices"] = [inv("a", "paid", 1935, 1935, paid=f"{today}T12:00:00+00:00"),
                      inv("b", "sent", 810), inv("c", "sent", 600, 100), inv("d", "sent", 70, due=today - timedelta(days=12)),
                      inv("e", "draft", 1025), inv("f", "void", 999)]
    DB["visits"] = []
    ask = "What should come i  this month once all\noutstanding invoices are paid?"
    try:
        await s.on_text(upd(Msg(ask)), ctx); text = out[-1][0]
        for want in ("Paid in so far: £1,935.00", "Still owed: £1,380.00 on 3 invoices (£70.00 overdue)",
                     "Once those are paid: £3,315.00\n   🧮 about £2,453.10 after putting £861.90 aside", "Not sent yet: £1,025.00 on 1 draft",
                     "With that too: £4,340.00\n   🧮 about £3,211.60"):
            assert want in text, (want, text)
        # VAT isn't his, so no income tax on it; and work not on an invoice yet counts in the second total.
        DB["invoices"] = [inv("v", "sent", 120, net=100)]
        DB["visits"] = [{"id": "vv", "client_id": "c1", "amount": 50, "billed": False, "missed": False, "invoice_id": None}]
        await s.on_text(upd(Msg("how much money is coming in this month?")), ctx); text = out[-1][0]
        assert "£120.00\n   🧮 about £94.00" in text and "Not invoiced yet: £50.00" in text and "too: £170.00" in text, text
        DB["invoices"], DB["visits"] = [], []
        await s.on_text(upd(Msg(ask)), ctx); assert "Once those are paid: £0.00" in out[-1][0] and "too" not in out[-1][0], out[-1]
    finally:
        DB.update(kept)
    for text in ("how much will I have after tax once everyone pays", "expected income this month", "what will I get if all invoices are paid"):
        assert wording.coming_in_question(text), text
    for text in ("what's coming up this month", "when do I get paid", "has Hazel paid", "outstanding invoices", "what's on this month",
                 "how much came in last month", "how much have I been paid this month", "how much have I earnt this month after tax",
                 "what if Hazel pays late", "is anyone coming in today", "profit this month", "who owes me money", "after tax"):
        assert not wording.coming_in_question(text), text
    show("what's coming in this month")


async def updates_and_backups(show):
    from pathlib import Path
    folder, answers = Path(s.state.path).parent, Path(tempfile.mkdtemp())
    out.clear()
    # The updater runs with none of the bot's keys.
    assert not {k for k in J.update_env() if "KEY" in k or "TOKEN" in k or "PASSWORD" in k}, J.update_env()
    # Set up by secure-bot.sh: ask, then pass on the answer, once.
    os.environ["UPDATE_DIR"] = str(answers)
    (answers / "result").write_text("UP_TO_DATE old1234")  # last time's answer isn't this time's
    await s.cmd_update(upd(Msg("/update")), ctx); assert (folder / "update-request").exists()
    out.clear(); await s.tick_update_result(ctx); assert not out
    (answers / "result.new").write_text("UPDATED aaa1111 bbb2222\nBetter undo\n")
    (answers / "result.new").replace(answers / "result")  # as the updater does it
    await s.tick_update_result(ctx); await s.tick_update_result(ctx)
    assert len(out) == 1 and "aaa1111 → bbb2222: Better undo" in out[0][0], out; show("update result")
    out.clear()
    for line, nightly, want in [("UP_TO_DATE a", True, ""), ("SKIPPED_BAD a", True, ""), ("ROLLED_BACK a b\nOops", True, "last one is back"),
                                ("TESTS_FAILED a\nboom", False, "boom"), ("fatal: no network", False, "didn't work")]:
        got = J.update_text(line.splitlines(), nightly); assert want in got and bool(want) == bool(got), (line, got)
    del os.environ["UPDATE_DIR"]

    # Without secure-bot.sh, the bot runs the updater and restarts itself. Git's own notices
    # come first at times; and an update that missed its restart gets it next time.
    noise = "Auto packing the repository in background for optimum performance.\nSee \"git help gc\" for manual housekeeping.\n"
    said, restarts = {}, []

    class Ran:
        async def communicate(self): return said["text"].encode(), None

    async def run_updater(*a, **k): return Ran()
    was = J.asyncio.create_subprocess_exec, J.restart_bot, J.version_here, s.running
    J.asyncio.create_subprocess_exec, J.restart_bot = run_updater, lambda: restarts.append(1)
    try:
        s.running, J.version_here = "a" * 40, lambda: "a" * 40
        for said["text"], restarted, want in [(noise + "UPDATED aaa1111 bbb2222\nBetter undo\n", 1, "passed its checks"),
                                              (noise + "UP_TO_DATE aaa1111\n", 0, "Already on the latest"),
                                              (noise + "TESTS_FAILED bbb2222\nboom", 0, "stayed on this one"),
                                              ("fatal: no network", 0, "didn't work")]:
            restarts.clear(); await s.cmd_update(upd(Msg("/update")), ctx)
            assert len(restarts) == restarted and want in out[-1][0], (said, out[-1])
        J.version_here = lambda: "b" * 40
        said["text"] = "UP_TO_DATE bbb2222"
        await s.cmd_update(upd(Msg("/update")), ctx); assert restarts and "wasn't running yet" in out[-1][0], out[-1]
        s.state.kv("restart_note", "")
    finally:
        J.asyncio.create_subprocess_exec, J.restart_bot, J.version_here, s.running = was
    out.clear(); show("update through git's notices")
    # A copy in the chat once a week.
    real = J.datetime

    class Two(datetime):
        ahead = 0
        @classmethod
        def now(cls, tz=None): return real.now(tz).replace(hour=2) + timedelta(days=cls.ahead)
    patch("datetime", Two)
    try:
        for Two.ahead in (0, 1, 7):
            await s.tick_backup(ctx)
    finally:
        patch("datetime", real)
    assert len(out) == 2 and "DOC secretary-" in out[0][0], out; show("weekly copy of the bot's own file")


async def main():
    global s
    s = J.Secretary()
    s.sb.http = s.weather.http = httpx.AsyncClient(transport=httpx.MockTransport(handler))

    def show(label):
        print(f"\n== {label}")
        for t, m in out:
            print("  ", t.replace("\n", "\n   "), [b.text for row in m.inline_keyboard for b in row] if m else "")
        out.clear()

    # strangers are ignored
    await s.on_text(upd(Msg("log 3 hours at hazel"), uid=7), ctx); assert not out and not DB["visits"][1:]

    await s.on_text(upd(Msg("log 3 hours at Hazel's - cut the hedge")), ctx)
    v = DB["visits"][-1]; assert v["hours"] == 3 and v["amount"] == 75 and v["client_id"] == "c1" and v["user_id"] == UID
    assert DB["scheduled_jobs"][0]["status"] == "done" and DB["scheduled_jobs"][0]["visit_id"] == v["id"]
    undo = buttons()[0][1]; show("hours, one client")

    await press(undo, Msg("✓ Logged"))
    assert DB["scheduled_jobs"][0]["status"] == "scheduled" and v not in DB["visits"]; show("undo")

    await s.on_text(upd(Msg("2.5h for Tom yesterday")), ctx)
    names = buttons(); assert [n for n, _ in names] == ["Tom Fisher", "Tom Hale"] or len(names) == 2
    pick = dict(names)["Tom Fisher"]; show("ambiguous")
    await press(pick, Msg("Which Tom?"))
    v = DB["visits"][-1]; assert v["amount"] == 60 and v["visit_date"] == str(today - timedelta(days=1)); show("picked fixed-price client")

    await s.on_text(upd(Msg("log 3 hours at Zebedee")), ctx); show("unknown client")

    await s.on_text(upd(Msg("note for Hazel: wants the laurel cut back by Friday")), ctx)
    assert DB["garden_notes"][-1]["note"].startswith("wants the laurel") and DB["garden_notes"][-1]["client_id"] == "c1"; show("garden note")

    await s.on_text(upd(Msg("remind me at 8 tomorrow to call Hazel")), ctx); show("reminder")
    assert DB["owner_reminders"][-1]["text"] == "call Hazel" and DB["owner_reminders"][-1]["source"] == "telegram"
    await s.on_text(upd(Msg("remind me to order bark")), ctx)
    assert "Added to your reminders" in out[-1][0] and DB["owner_reminders"][-1]["due_at"] is None; show("list reminder")
    await s.on_text(upd(Msg("remind me every evening at 6 to charge the batteries")), ctx)
    last = DB["owner_reminders"][-1]
    assert last["repeat"] == "daily" and last["text"] == "charge the batteries" and "every day" in out[-1][0], (last, out[-1])
    show("repeating reminder")
    assert wording.parse_reminder("remind me every friday to clean the mower", now)[2] == "weekly"
    assert wording.parse_reminder("remind me every weekday at 7 to load the van", now)[2] == "weekdays"
    for t in ["remind me to order gravel in 2 hours", "remind me on friday to invoice Tom",
              "remind me to ring the skip firm at 3", "remind me tonight to check the van", "remind me about stuff"]:
        print("   ", t, "->", wording.parse_reminder(t, now))

    TEAM_REPLY.clear()
    TEAM_REPLY.update({"replies": [
        {"id": "m1", "speaker": "sage", "content": "Logged that for you to check.", "actions": [
            {"type": "log_work", "clientId": "c3", "name": "Tom Hale", "hours": 1.5, "day": str(today), "description": "Mowing"}]},
        {"id": "m2", "speaker": "ivy", "content": "Here's a reply.", "actions": [
            {"type": "enquiry_reply", "contact": {"name": "Ann", "email": "ann@x.com"}, "draft": {"subject": "Your enquiry", "body": "Hi Ann, yes we can."}},
            {"type": "social_posts", "platform": "Instagram", "posts": [{"title": "Hedge", "caption": "Before and after", "hashtags": ["#leeds"], "photoIdea": "Wide shot"}]},
            {"type": "open", "screen": "invoices", "label": "Invoices"}]},
    ]})
    await s.on_text(upd(Msg("what's on and can you sort Ann's enquiry")), ctx)
    log_btn = [b for t, m in out if m for row in m.inline_keyboard for b in row if b.text == "Log it"][0].callback_data
    show("team chat with cards")
    sent = [c for c in CALLS if c[1] == "/functions/v1/team" and c[3]["action"] == "send"][-1][3]
    assert sent == {"action": "send", "helper": "room", "text": "what's on and can you sort Ann's enquiry", "device": {}}
    await press(log_btn, Msg("🕒 Log 1h 30m at Tom Hale"))
    assert DB["visits"][-1]["amount"] == 45 and any(c[3] and c[3].get("action") == "done" for c in CALLS); show("Log it card")

    # clearing the rota for time off: one tap cancels the listed jobs, undo restores them
    def booked_jobs():
        return [j for j in DB["scheduled_jobs"] if j.get("status") == "scheduled" and not j.get("visit_id")
                and j["starts_at"] >= crm.utc(datetime.now(crm.TZ) + timedelta(minutes=2))]  # not one starting mid-test
    DB["scheduled_jobs"].append({"id": "j9", "client_id": "c2", "starts_at": crm.utc(now + timedelta(days=3)),
                                 "duration_minutes": 60, "status": "scheduled", "notes": None, "visit_id": None})
    booked = booked_jobs()
    assert booked, "the fixtures should have a job booked ahead"
    def btn(label):
        found = [b for t, m in out if m for row in m.inline_keyboard for b in row if b.text.startswith(label)]
        assert found, (label, out)
        return found[-1]
    # (1) from the team: Sage's card
    TEAM_REPLY.clear()
    TEAM_REPLY.update({"replies": [{"id": "m3", "speaker": "sage", "content": "Here's what I'd clear.", "actions": [
        {"type": "clear_rota", "from": str(today), "to": str(today + timedelta(days=14)),
         "jobs": [{"id": j["id"], "client": "Someone", "day": str(today), "time": "09:00"} for j in booked]}]}]})
    out.clear()
    await s.on_text(upd(Msg("can you clear everything off the rota while I'm away please")), ctx)
    assert btn("Cancel ").text == f"Cancel {len(booked)} job{'s' if len(booked) != 1 else ''}", out
    await press(btn("Cancel ").callback_data, Msg("🗓️ Clear the rota"))
    assert all(j["status"] == "cancelled" for j in booked)
    undo = btn("Undo").callback_data; show("clear the rota")
    await press(undo, Msg("✓ Cancelled"))
    assert all(j["status"] == "scheduled" for j in booked); show("clear the rota, undone")
    # (2) "I'm off until …": the bot offers to clear what's booked before then
    out.clear()
    back = today + timedelta(days=21)
    await s.on_text(upd(Msg(f"I'm off until {back:%-d %B}")), ctx)
    assert any("Enjoy the time off" in t for t, m in out), out
    await press(btn("Cancel ").callback_data, Msg("🗓️ You've jobs booked"))
    assert all(j["status"] == "cancelled" for j in booked)
    undo = btn("Undo").callback_data; show("time off clears the rota")
    await press(undo, Msg("✓ Cancelled"))
    assert all(j["status"] == "scheduled" for j in booked)
    await s.on_text(upd(Msg("I'm back")), ctx)
    DB["scheduled_jobs"][:] = [j for j in DB["scheduled_jobs"] if j["id"] != "j9"]

    # photo with a client in the caption
    await s.on_photo(upd(Msg(photo=[NS(file_id="f1")], caption="Hazel - hedge done")), ctx)
    assert UPLOADS[-1][0].startswith(f"/storage/v1/object/job-photos/{UID}/j1/") and DB["job_photos"][-1]["caption"] == "hedge done"; show("photo with caption")
    # photo with no caption: two jobs today -> buttons
    await s.on_photo(upd(Msg(photo=[NS(file_id="f2")])), ctx)
    names = dict(buttons()); show("photo, pick")
    await press(names["Tom Fisher"], Msg("Which client?"))
    assert DB["job_photos"][-1]["job_id"] == "j2"; show("photo filed")
    # photo then typed name for a client with only an old job
    await s.on_photo(upd(Msg(photo=[NS(file_id="f3")])), ctx); out.clear()
    await s.on_text(upd(Msg("tom hale")), ctx)
    assert DB["job_photos"][-1]["job_id"] == "j0"; show("photo by typed name, older job")

    for cmd in (s.cmd_today, s.cmd_tomorrow, s.cmd_week, s.cmd_unbilled, s.cmd_owed):
        await cmd(upd(Msg("/x")), ctx)
    show("commands")

    # proactive: first run records backlog silently, then new ones are pushed
    s.state.kv("owner_chat", "42")
    WAITING[:] = [{"id": "old", "speaker": "ivy", "content": "old news", "actions": [], "created_at": "1"}]
    await s.tick_updates(ctx); assert not out
    WAITING.insert(0, {"id": "new", "speaker": "ivy", "content": "New enquiry from Bob", "urgent": True,
                       "actions": [{"type": "enquiry", "name": "Bob", "preview": "Can you quote a patio?"}], "created_at": "2"})
    await s.tick_updates(ctx); await s.tick_updates(ctx); show("pushed update (once)")
    pushed = len(out)
    WAITING.insert(0, {"id": "fyi", "speaker": "basil", "content": "1 invoice is **overdue**. It's in my thread.",
                       "actions": [], "created_at": "3"})
    await s.tick_updates(ctx); assert len(out) == pushed, "an ordinary update should wait for the briefing"
    assert json.loads(s.state.kv("held_updates"))[0]["id"] == "fyi"; show("ordinary update held")
    out.clear()
    await s.flush_updates(ctx, 42)
    assert out[0][0] == "PUSH 42: 📬 <b>From the team</b>\n\n<b>Basil</b> · Books\n1 invoice is <b>overdue</b>.", out[0][0]
    assert len(out) == 1, out
    assert json.loads(s.state.kv("held_updates")) == []; show("held updates delivered once")
    for said in ("Thanks", "thanks mate!", "Cheers", "ok", "👍", "Thank you very much 🙏", "perfect, thanks"):
        assert wording.is_acknowledgement(said), said
    for said in ("Thanks, can you book Hazel Tuesday?", "ok book Hazel", "thanks?", "log 3 hours at Sunny"):
        assert not wording.is_acknowledgement(said), said
    show("thanks gets a reaction, not a reply")
    assert wording.UNLOGGED_RE.search("Are there any un logged visits") and wording.UNLOGGED_RE.search("any jobs not logged?")
    assert not wording.UNLOGGED_RE.search("log 3 hours at Sunny")
    out.clear()
    await s.on_text(upd(Msg("Are there any unlogged visits")), ctx)
    assert out and ("not logged yet" in out[0][0] or "Every booked visit" in out[0][0]), out
    show("unlogged visits answered straight from the CRM")

    # ---- work done at a price, with extras, on a past day: logged straight from the message ----
    before = len(DB["visits"])
    await s.on_text(upd(Msg("Can you add a hedge cutting visit for Tom Hale, Full day £350. Plus waste removed at £60. 4th December")), ctx)
    v = DB["visits"][-1]
    assert len(DB["visits"]) == before + 1 and v["amount"] == 410 and v["materials_cost"] == 60, v  # amount is work + materials
    assert "Work: £350.00" in out[0][0], out
    assert v["materials_note"] == "Waste removed" and v["hours"] == 8 and v["visit_date"].endswith("-12-04"), v
    assert v["description"] == "Hedge cutting, full day" and "Total £410.00" in out[0][0], out
    show("priced visit with waste")
    assert wording.parse_priced_visit("add a visit for Tom on Monday", today) is None  # no price: a booking, not this

    # time off: parsed, quiet mornings, welcome back
    sat = date(2026, 12, 19)
    assert wording.parse_day("11th Jan 2027", sat) == date(2027, 1, 11)
    assert wording.parse_day("January 11", sat) == date(2027, 1, 11)
    assert wording.parse_day("monday", sat) == date(2026, 12, 21)
    assert wording.parse_day("the 2nd", sat) == date(2027, 1, 2)
    assert wording.AWAY_RE.match("I'm now off until 11th Jan 2027") and wording.AWAY_RE.match("im on holiday till monday")
    assert not wording.AWAY_RE.match("off to Hazel's now")
    out.clear()
    await s.on_text(upd(Msg("I'm now off until 11th Jan 2099")), ctx)
    assert any("Enjoy the time off" in t for t, m in out) and s.away_until() == date(2099, 1, 11), out
    s.state.kv("briefed", ""); sent_before = len(out)
    await s.tick_briefing(ctx)
    assert len(out) == sent_before, "no morning message while away"
    await s.on_text(upd(Msg("I'm back")), ctx)
    assert "Welcome back" in out[-1][0] and s.away_until() is None
    show("time off: quiet until back")

    # the wordings that once went wrong are time off now, whatever's tacked on
    for words in ("Book me off till the 4th January", "I'm off now, not working till the 4th can you remove everything from the rota",
                  "I'm off till the 4th, clear the rota", "please book me off until 4 Jan 2099"):
        m = J.AWAY2_RE.match(words) or wording.AWAY_RE.match(words)
        assert m and wording.parse_day(m.group("when"), date(2026, 12, 20)).day == 4, words
    for words in ("book Hazel off the list", "not working at Hazel's till 4", "mark Hazel as paid", "I'm not back at Hazel's till Friday"):
        assert not J.AWAY2_RE.match(words) and not wording.TIME_OFF_Q.match(words), words
    for words in ("What time off have you booked for me?", "when am I back?", "am I off", "have I got any time off booked"):
        assert wording.TIME_OFF_Q.match(words), words
    for words in ("when am I back at Hazel's?", "am I off to Hazel's?", "what's on tomorrow", "what holidays are there in May"):
        assert not wording.TIME_OFF_Q.match(words), words
    # what time off: read from what's saved and the rota, no AI
    out.clear(); n_calls = len(CALLS)
    await s.on_text(upd(Msg("What time off have you booked for me?")), ctx)
    assert "no time off saved" in out[-1][0], out
    s.state.kv("away_until", "2099-01-11"); out.clear()
    real_jobs = DB["scheduled_jobs"][:]
    DB["scheduled_jobs"][:] = []
    await s.on_text(upd(Msg("when am I back?")), ctx)
    assert "Sunday 11 January 2099" in out[0][0] and "nothing is booked" in out[-1][0], out
    DB["scheduled_jobs"][:] = real_jobs + [{"id": "j9", "client_id": "c2", "starts_at": crm.utc(now + timedelta(days=3)),
                                          "duration_minutes": 60, "status": "scheduled", "notes": None, "visit_id": None}]
    out.clear(); await s.on_text(upd(Msg("when am I back?")), ctx)
    assert "nothing is booked" not in str(out) and any(b[0].startswith("Cancel ") for b in buttons()), out
    DB["scheduled_jobs"][:] = real_jobs
    s.state.kv("away_until", "")
    assert not [c for c in CALLS[n_calls:] if c[1].startswith("/functions/")], "no AI for the facts"
    show("time off answered from the data")

    # acting on several clients waits for Do it, and "them" is never remembered
    J_LIST = ["invoice Hazel Brooks", "invoice Tom Fisher"]
    assert wording.steps_need_ok(J_LIST) and not wording.steps_need_ok(J_LIST[:1]) and not wording.steps_need_ok(["who owes me", "what's on tomorrow"])
    # "them" is the list just shown, worked out without the AI, however many clients there are
    LIST = "Not invoiced yet: £967.50\n\n• Hazel Brooks: £810.00\n• Tom Fisher: £157.50"
    OWED = "Owed: £90.00 on 3 invoices\n\n• Tom Fisher · JW-1: £30.00 ⚠️ overdue\n   👀 seen\n• Tom Fisher · JW-2: £30.00\n• Rose Patel · JW-3: £30.00"
    for words in ("Raise them all", "invoice them all please", "ok bill all of them", "raise those", "invoice both", "bill the lot"):
        assert wording.them_commands(words, LIST) == J_LIST, words
    assert wording.them_commands("chase them both", OWED) == ["chase Tom Fisher", "chase Rose Patel"]
    assert wording.them_commands("chase them all", LIST) is None and wording.them_commands("raise them all", "") is None
    for words in ("invoice Hazel", "raise Hazel's rate", "invoice all visits to sunny", "bill Tom £250 for the fence", "raise all my rates"):
        assert not wording.THEM_RE.match(words), words
    # other wordings: anyone the AI adds from outside the list is dropped
    everyone = ["Hazel Brooks", "Tom Fisher", "Rose Patel"]
    guess = [{"command": f"invoice {n}"} for n in everyone]
    assert wording.keep_to_list("get those people invoiced", guess, LIST, everyone) == guess[:2]
    assert wording.keep_to_list("get those invoiced and rose too", guess, LIST, everyone) == guess
    assert wording.keep_to_list("log 2 hours for her", guess[2:], LIST, everyone) == guess[2:]
    # only wrong names left: everyone on the list to invoice, but nothing else is guessed
    assert wording.keep_to_list("get invoices done for those people please", guess[2:], LIST, everyone) == guess[:2]
    assert wording.keep_to_list("invoice those people", [{"command": "invoice Nobody Known"}], LIST, everyone) == guess[:2]
    assert wording.keep_to_list("invoice those people", [{"command": "invoice Hazel"}], LIST, everyone) == [{"command": "invoice Hazel"}]
    assert wording.keep_to_list("cancel those", [{"command": "Rose Patel cancelled"}], LIST, everyone) == []
    assert wording.keep_to_list("do those", [], LIST, everyone) == []
    assert wording.recent_for("invoice those people", ["invoice Rose"], LIST) == [] and wording.recent_for("and her too", ["x"], LIST) == ["x"]
    assert wording.recent_for("invoice those people", ["x"], "") == ["x"]
    # the whole way through, with the AI naming the wrong person
    s.crm.last_list = (time.time(), LIST)
    ROUTE.append({"steps": [{"command": "invoice Rose Patel"}], "question": None, "team": False})
    await s.on_text(upd(Msg("get invoices done for those people please")), ctx)
    assert "• invoice Hazel Brooks\n• invoice Tom Fisher" in out[-1][0] and "Rose" not in out[-1][0], out
    assert [c for c in CALLS if c[1] == "/functions/v1/bot-route"][-1][3]["recent"] == []
    show("those people = the list, even when the AI says otherwise")
    s.crm.last_list = (time.time(), LIST); n_calls = len(CALLS)
    await s.on_text(upd(Msg("raise them all")), ctx)
    assert not [c for c in CALLS[n_calls:] if c[1].startswith("/functions/")], "no AI needed"
    assert "• invoice Hazel Brooks\n• invoice Tom Fisher" in out[0][0], out
    show("raise them all = the list")
    # with no list lately, he's shown the current one first
    s.crm.last_list = (0.0, "")
    await s.on_text(upd(Msg("raise them all")), ctx)
    assert out[0][0].startswith(("Not invoiced yet", "Nothing waiting")), out
    show("raise them all, with nothing shown lately")
    s.crm.last_list = (time.time(), LIST)
    await s.on_text(upd(Msg("raise them all")), ctx)
    assert [b[0] for b in buttons()] == ["✓ Do it", "✗ Not that"] and len(out) == 1, out
    await press(dict(buttons())["✓ Do it"], Msg(out[-1][0]))
    assert s.learned_for("raise them all") is None, s.learned()
    saved = s.state.kv("route_examples")
    s.state.kv("route_examples", json.dumps([{"text": "raise them all", "commands": J_LIST}]))
    assert s.learned() == [], "one learned before this rule is ignored too"
    s.state.kv("route_examples", saved or "[]")
    assert not wording.points_elsewhere("invoice all visits to sunny", ["invoice Sunny"])
    show("several clients: asks first, never remembered")

    # what couldn't be done is kept for Friday
    with s.state.db() as c:
        c.execute("DELETE FROM misses")
    assert wording.says_cant("I can’t clear the rota directly") and wording.says_cant("Sorry, I couldn't do that just now")
    assert not wording.says_cant("I can't see any jobs then") and not wording.says_cant("Hazel can't do Friday")
    s.note_cant("clear the rota", {"content": "I can't clear the rota directly."})
    s.note_cant("clear the rota", {"content": "I can't clear the rota directly."})
    s.note_cant("what's on", {"content": "Two jobs tomorrow."})
    text, last = s.misses_text()
    assert "“clear the rota” (×2)" in text and "Two jobs" not in text and s.misses_text(last)[0] == "", text
    await s.cmd_misses(upd(Msg("/misses")), ctx); show("what I couldn't do")

    # errors reach the owner once, without secrets; dropped connections don't
    J.ALERTS.waiting.clear(); crm.log.addHandler(J.ALERTS)
    def broke(message, error):
        try:
            raise error
        except Exception:
            crm.log.error(message, exc_info=True)
    crm.log.propagate = False
    broke("Briefing failed", ValueError("bad 123456789:" + "A" * 35))
    broke("Briefing failed", ValueError("bad 123456789:" + "A" * 35))
    broke("Polling", J.NetworkError("Bad Gateway")); broke("Failed", ValueError("he was told"))
    broke("CRM", httpx.ConnectError("no route"))
    await s.tick_alerts(ctx)
    assert len(out) == 1 and out[0][0].count("Briefing failed") == 1 and "AAAA" not in out[0][0] and "[hidden]" in out[0][0], out
    assert "Polling" not in out[0][0] and "he was told" not in out[0][0] and "CRM" not in out[0][0], out
    show("an error in the background")
    broke("Briefing failed", ValueError("bad 123456789:" + "A" * 35)); await s.tick_alerts(ctx)
    assert not out, "not twice in 6 hours"
    await s.on_error(None, NS(error=KeyError("x"))); await s.tick_alerts(ctx)
    assert "Something in the bot broke" in out[0][0], out; out.clear()
    crm.log.propagate = True; crm.log.removeHandler(J.ALERTS)

    # past mistakes read again: right answers pass, the old wrong one is caught
    cases = json.loads(J.REPLAY_FILE.read_text())
    them = cases[0]
    good = {"steps": [{"command": f"invoice {n}"} for n in them["clients"][:3]], "team": False}
    assert J.replay_ok(them, good)
    assert not J.replay_ok(them, {"steps": [{"command": "invoice Joan Fisher"}, {"command": "invoice Sandy"}], "team": False})
    assert not J.replay_ok(them, {"steps": good["steps"] + [{"command": "invoice Sandy"}], "team": False})
    keep_fn = s.sb.fn
    async def always_team(name, body=None, *a, **k):
        assert name == "bot-route"
        return {"steps": [], "question": None, "team": True}
    s.sb.fn = always_team
    passed, total, wrong, unreachable = await s.replay()
    s.sb.fn = keep_fn
    assert total == len(cases) and passed == sum(bool(c.get("team") or wording.them_commands(c["text"], c.get("last_answer", ""))) for c in cases) and len(wrong) == total - passed and not unreachable
    assert "for those people" in J.replay_text((passed, total, wrong, unreachable))
    out.clear()

    # everyday questions answered straight away, without the team
    asked = []
    real_fn = s.sb.fn
    async def no_team(name, body=None, *a, **k):
        if name == "team" and (body or {}).get("action") == "send":
            asked.append(body["text"])
        return await real_fn(name, body, *a, **k)
    s.sb.fn = no_team
    for said, expect in [("what's on tomorrow", "Tomorrow"), ("am I free on Thursday", "Thursday"),
                         ("when's my next free day", "Free working days"), ("who owes me money", "Owed"),
                         ("what's not invoiced", "invoiced"), ("when am I next at Hazel's", "Hazel Brooks"),
                         ("Hazel's address", "Oakwood"), ("help", "secretary"), ("what are my reminders", ""),
                         ("I didn't go to Hazel's today", "missed"), ("chase Tom Fisher", "Tom Fisher"),
                         ("I start at 8", "Got it")]:
        out.clear()
        await s.on_text(upd(Msg(said)), ctx)
        assert out and expect in out[0][0], (said, out[:1])
    assert not asked, asked
    assert wording.parse_hours("logged 4 hrs at Sunny today, cut hedges")["who"] == "Sunny"
    assert wording.parse_hours("did 2.5h at Tom's yesterday")["who"] == "Tom"
    assert wording.parse_materials("add £20 green waste to Hazel")["who"] == "Hazel"
    s.sb.fn = real_fn
    show("everyday questions answered without the team")

    # a new client, a new rate, a repeating booking: each confirmed, each undoable
    out.clear()
    await s.on_text(upd(Msg("add a new client Jane Smith, 12 High St, Chesham, HP5 1AA, 07700 900123, £35 an hour")), ctx)
    await press(buttons()[0][1], Msg(out[-1][0]))
    jane = next(c for c in DB["clients"] if c["name"] == "Jane Smith")
    assert jane["phone"] == "07700 900123" and jane["hourly_rate"] == 35 and "HP5 1AA" in jane["address"]
    await s.on_text(upd(Msg("change Jane Smith's rate to £270 a visit")), ctx)
    await press(buttons()[0][1], Msg(out[-1][0]))
    assert jane["billing_mode"] == "fixed" and jane["fixed_price"] == 270
    await s.on_text(upd(Msg("book Jane Smith every 2 weeks on Mondays at 10 for 2 hours")), ctx)
    assert out[-1][0].startswith("🔁 Book Jane Smith every 2 weeks at 10:00 for 2h"), out[-1][0]
    await press(buttons()[0][1], Msg(out[-1][0]))
    runs = [j for j in DB["scheduled_jobs"] if j["client_id"] == jane["id"]]
    assert len(runs) == wording.SERIES_COUNT and len({j["series_id"] for j in runs}) == 1 and DB["job_series"][-1]["frequency"] == "fortnightly"
    show("new client, rate and repeat booking")
    assert J.drop_briefing_repeats("Morning. 1 new enquiry: Jan. 5 emails waiting for a reply. Today: 1 job, first at 13:00. "
                                   "£70.00 overdue on 1 invoice. £1,160.00 of finished work still to invoice.") == \
        "1 new enquiry: Jan. 5 emails waiting for a reply."; show("briefing repeats dropped")

    s.briefing = f"{now.hour:02d}:00"
    s.state.kv("briefed", "")
    await s.tick_briefing(ctx); show("briefing (may be skipped if run late in the day)")

    with s.state.db() as c:
        c.execute("UPDATE reminders SET due_at='2000-01-01T00:00'")
    await s.tick_reminders(ctx); await s.tick_reminders(ctx); show("reminder fires once")

    # shared reminders: sent once when due, then Done ticks it off
    DB["owner_reminders"].append({"id": "due1", "text": "charge the batteries", "due_at": "2000-01-01T18:00:00+00:00",
                                  "repeat": "daily", "notified_at": None, "done_at": None})
    out.clear()
    await s.tick_shared_reminders(ctx); await s.tick_shared_reminders(ctx)
    sent = [o for o in out if "charge the batteries" in o[0]]
    assert len(sent) == 1 and "every day" in sent[0][0], out; show("shared reminder sent once")

    # invoices
    for t in ["Invoice all visits to Tom Hale", "invoice everything for Tom Hale", "bill all the work for Tom Hale"]:
        m = wording.INVOICE_RE.match(t)
        assert m and m.group("who") == "Tom Hale", (t, m and m.groupdict())
    show("'invoice all visits to X' is an invoice, not a question for the team")
    for t in ["invoice Tom Hale", "can you make an invoice for Tom Hale for last month", "invoice Zebedee",
              "invoice Tom was paid?"]:
        print("   ", t, "->", wording.INVOICE_RE.match(t) and wording.INVOICE_RE.match(t).groupdict())
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m9", "speaker": "basil", "content": "Tom paid on Monday.", "actions": []}]})
    await s.on_text(upd(Msg("invoice Tom was paid?")), ctx); show("question about invoices goes to the team")
    await s.on_text(upd(Msg("invoice Tom Hale for last month")), ctx); show("nothing last month")
    await s.on_text(upd(Msg("invoice Tom")), ctx)
    pick = dict(buttons())["Tom Hale"]; show("invoice: which Tom")
    await press(pick, Msg("Invoice which client?"))
    preview = out[-1]; make = dict(buttons())["Create draft"]; show("invoice preview")
    m = Msg(preview[0])
    await press(make, m)
    assert INVOICES and INVOICES[-1]["clientId"] == "c3" and all(v["billed"] for v in DB["visits"] if v["client_id"] == "c3")
    show("invoice created")
    await press(make, m); show("double tap is harmless")
    await s.on_text(upd(Msg("invoice Tom Hale")), ctx); show("nothing left to invoice")

    # ---- materials ----
    await s.on_text(upd(Msg("£42 bark for Hazel")), ctx)
    hv = [v for v in DB["visits"] if v["client_id"] == "c1"][-1]
    assert hv["hours"] == 0 and hv["materials_cost"] == 42 and hv["amount"] == 42
    mu = buttons()[0][1]; show("materials, new visit")
    await press(mu, Msg("🧾")); assert hv not in DB["visits"]; show("materials undo")
    await s.on_text(upd(Msg("log 3 hours at Hazel")), ctx); out.clear()
    await s.on_text(upd(Msg("spent £18.50 on compost for Hazel")), ctx)
    hv = [v for v in DB["visits"] if v["client_id"] == "c1"][-1]
    assert hv["amount"] == 93.5 and hv["materials_cost"] == 18.5 and hv["materials_note"] == "compost"
    mu = buttons()[0][1]; show("materials on today's visit")
    await press(mu, Msg("🧾")); assert hv["amount"] == 75 and hv["materials_cost"] == 0; show("undo restores")
    await s.on_photo(upd(Msg(photo=[NS(file_id="r1")], caption="£42 bark for Hazel")), ctx)
    assert DB["job_photos"][-1]["caption"] == "Receipt: £42.00 bark" and hv["materials_cost"] == 42; show("receipt photo")

    # ---- payments ----
    await s.on_text(upd(Msg("Tom Fisher paid £120")), ctx)
    pay = dict(buttons())["Record it"]; show("payment exact match")
    m = Msg(out and "" or "💷"); await press(pay, Msg("💷 Record"))
    assert DB["invoices"][0]["status"] == "paid"; show("payment recorded")
    await s.on_text(upd(Msg("Tom Fisher paid £20")), ctx)
    pay = dict(buttons())["Record it"]; show("part payment goes on the only open invoice")
    await press(pay, Msg("💷")); assert DB["invoices"][1]["received"] == 50; show("part recorded")
    await s.on_text(upd(Msg("Tom Fisher paid £500")), ctx); show("too much")
    await s.on_text(upd(Msg("Tom Hale paid")), ctx); show("no invoices")
    await s.on_text(upd(Msg("Tom paid")), ctx); show("which Tom")
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m10", "speaker": "basil", "content": "Who's Zed?", "actions": []}]})
    await s.on_text(upd(Msg("Zed paid £10")), ctx); show("not a client -> team")

    # ---- bookings ----
    await s.on_text(upd(Msg("book Hazel tomorrow at 8am for 3 hours - hedge")), ctx)
    # "Book anyway" on days when it clashes with another test job (Sundays).
    bk = next(v for k, v in buttons() if k in ("Book it", "Book anyway")); show("booking preview with weather")
    await press(bk, Msg("📅")); nj = DB["scheduled_jobs"][-1]
    assert nj["client_id"] == "c1" and nj["duration_minutes"] == 180 and nj["notes"] == "hedge"
    und = dict(buttons())["Undo"]; show("booked")
    await press(und, Msg("📅")); assert nj not in DB["scheduled_jobs"]; show("unbooked")
    await s.on_text(upd(Msg(f"book Tom Hale today at {(now + timedelta(hours=1)).hour if now.hour < 22 else 23}:00")), ctx); show("clash / usual length")
    await s.on_text(upd(Msg("book Hazel")), ctx); show("no day")
    await s.on_text(upd(Msg("book a skip for Friday")), ctx); show("not a client -> team")

    # ---- end of day ----
    s.eod = f"{now.hour:02d}:00"; s.state.kv("eod", "")
    DB["scheduled_jobs"][0].update(status="scheduled", visit_id=None)
    await s.tick_end_of_day(ctx)
    log_btn = [b.callback_data for t, mk in out if mk for row in mk.inline_keyboard for b in row if b.text.startswith("Log")]
    show("end of day")
    j2 = DB["scheduled_jobs"][1]
    await press(log_btn[-1], Msg("🕕")); show("logged from end of day")
    await s.tick_end_of_day(ctx); assert not out  # once a day

    # ---- health ----
    real = s.sb.select
    async def broken(*a, **k): raise crm.CrmError("Sign-in failed (400): invalid_grant")
    s.sb.select = broken
    await s.tick_health(ctx); assert not out
    await s.tick_health(ctx); await s.tick_health(ctx)
    s.sb.select = real
    await s.tick_health(ctx); show("health warning once, then recovery")

    # ---- loose phrasings ----
    n_before = len(DB["visits"])
    await s.on_text(upd(Msg("put Hazel down for 2")), ctx); assert len(DB["visits"]) == n_before + 1; show("put Hazel down for 2")
    await s.on_text(upd(Msg("Tom Hale 1.5h yesterday")), ctx); assert DB["visits"][-1]["visit_date"] == str(today - timedelta(days=1)); show("Tom Hale 1.5h yesterday")
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m11", "speaker": "sage", "content": "(team answered)", "actions": []}]})
    n_before = len(DB["visits"])
    await s.on_text(upd(Msg("can you check the last 3 hours")), ctx); assert len(DB["visits"]) == n_before; show("chat that looks like hours -> team")
    await s.on_text(upd(Msg("Hazel note: lawn needs scarifying in spring")), ctx); assert "scarifying" in DB["garden_notes"][-1]["note"]; show("Hazel note:")
    await s.on_text(upd(Msg("bill Tom Fisher")), ctx); show("bill = invoice")

    # ---- move / cancel ----
    tomorrow9 = (now + timedelta(days=1)).replace(hour=9, minute=0, second=0, microsecond=0)
    DB["scheduled_jobs"].append({"id": "jt", "client_id": "c1", "starts_at": crm.utc(tomorrow9), "duration_minutes": 120,
                                 "status": "scheduled", "notes": None, "visit_id": None, "series_id": "s1"})
    await s.on_text(upd(Msg("move Hazel to the day after tomorrow")), ctx); show("move: unclear target")
    target = (now + timedelta(days=3))
    await s.on_text(upd(Msg(f"move Hazel to {wording.WEEKDAYS[target.weekday()]} at 10")), ctx)
    mvk = dict(buttons()).get("Move it") or dict(buttons()).get("Move anyway"); show("move preview")
    await press(mvk, Msg("📅")); jt = next(j for j in DB["scheduled_jobs"] if j["id"] == "jt")
    assert crm.job_start(jt).hour == 10 and crm.job_start(jt).date() == target.date()
    und = dict(buttons())["Undo"]; show("moved")
    await press(und, Msg("📅")); assert crm.job_start(jt) == tomorrow9; show("moved back")
    await s.on_text(upd(Msg("Hazel cancelled tomorrow")), ctx)
    cxk = dict(buttons())["Cancel the job"]; show("cancel preview")
    await press(cxk, Msg("❌")); assert jt["status"] == "cancelled"
    und = dict(buttons())["Undo"]; show("cancelled")
    await press(und, Msg("❌")); assert jt["status"] == "scheduled"; show("uncancelled")
    await s.on_text(upd(Msg("cancel Zebedee")), ctx); show("cancel non-client -> team")

    # ---- evening: tomorrow's wet job gets dry-day buttons ----
    s.eod = f"{now.hour:02d}:00"; s.state.kv("eod", "")
    await s.tick_end_of_day(ctx)
    slot = [(b.text, b.callback_data) for t, mk in out if mk and "dry and free" in t for row in mk.inline_keyboard for b in row]
    show("evening with move buttons")
    assert slot, "expected dry-day buttons"
    await press(slot[0][1], Msg("🌧"))
    mv = dict(buttons()); show("picked a dry day")
    await press(mv.get("Move it") or mv.get("Move anyway"), Msg("📅")); assert crm.job_start(jt).date() != tomorrow9.date(); show("moved to dry day")

    # ---- Friday summary ----
    s.weekly = f"{now.hour:02d}:00"; s.state.kv("weekly", "")
    real_now = J.datetime
    class FakeDT(J.datetime):
        @classmethod
        def now(cls, tz=None):
            d = real_now.now(tz)
            return d + timedelta(days=(4 - d.weekday()) % 7)
    patch("datetime", FakeDT)
    try:
        await s.tick_weekly(ctx)
    finally:
        patch("datetime", real_now)
    show("friday summary")

    # ---- chasers ----
    DB["invoices"].append({"id": "i9", "client_id": "c3", "number": "INV-9", "total": 90, "received": 0,
                           "due_date": str(today - timedelta(days=10)), "issue_date": str(today - timedelta(days=24)), "status": "sent"})
    s.briefing = "00:00"; s.state.kv("chased", "")
    await s.tick_chasers(ctx)
    wa = [b.url for t, mk in out if mk for row in mk.inline_keyboard for b in row if b.url]
    show("chaser")
    assert wa and wa[0].startswith("https://wa.me/447700900123?text=Hi%20Tommy")
    s.state.kv("chased", ""); await s.tick_chasers(ctx); assert not out  # not again within a week

    # ---- sent as a link days ago and never opened: one nudge ----
    utc = J.timezone.utc
    DB["invoices"].append({"id": "i10", "client_id": "c3", "number": "INV-10", "total": 60, "received": 0,
                           "due_date": str(today + timedelta(days=9)), "issue_date": str(today - timedelta(days=5)),
                           "status": "sent", "sent_at": (datetime.now(utc) - timedelta(days=5)).isoformat(),
                           "link_created": True, "link_opened_at": None})
    s.state.kv("chased", ""); await s.tick_chasers(ctx)
    assert any("haven't opened the link" in t for t, _ in out), out
    show("unopened nudge")
    s.state.kv("chased", ""); await s.tick_chasers(ctx); assert not out  # only once
    seen_at = (datetime.now(utc) - timedelta(hours=2, minutes=5)).isoformat()
    assert crm.seen_label({"link_created": True, "link_last_opened_at": seen_at, "link_open_count": 2}) == \
        "👀 seen 2h ago, opened 2 times"
    assert crm.seen_label({"link_created": True}) == "📭 not opened yet"
    assert crm.seen_label({"link_created": False}) == ""

    # ---- tidy post ideas ----
    post = crm.social_post_html("Instagram", {"title": "Garden tidy up", "caption": "Cleared a garden in Bierton.\n\nThanks Josh",
                                            "hashtags": ["#bierton", "gardener"], "photoIdea": "Bags of leaves <ready>"}, 2, 3)
    print(post)
    assert post.startswith("📣 <b>Instagram post 2 of 3</b> · Garden tidy up\n📷 <i>Bags of leaves &lt;ready&gt;</i>")
    assert "<blockquote expandable>#bierton #gardener</blockquote>" in post

    # ---- talk to one teammate ----
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m20", "helper": "ivy", "speaker": None, "content": "Two emails need a reply.", "actions": []}]})
    await s.on_text(upd(Msg("Ivy, any emails I need to answer?")), ctx)
    sent = [c for c in CALLS if c[1] == "/functions/v1/team" and c[3]["action"] == "send"][-1][3]
    assert sent["helper"] == "ivy" and sent["text"] == "any emails I need to answer?"; show("Ivy, ...")
    await s.on_text(upd(Msg("@fern write a post about the hedge")), ctx)
    assert [c for c in CALLS if c[1] == "/functions/v1/team"][-1][3]["helper"] == "fern"; out.clear()
    await s.on_text(upd(Msg("Ivy")), ctx)
    assert [c for c in CALLS if c[1] == "/functions/v1/team"][-1][3]["helper"] == "room"; out.clear()

    # ---- posts folded with View posts / Sign off ----
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m21", "speaker": "fern", "content": "Two for Instagram.", "actions": [
        {"type": "social_posts", "platform": "instagram", "posts": [
            {"title": "Garden tidy up", "caption": "Cleared out a back garden.", "hashtags": ["#bierton"], "photoIdea": "Bagged leaves"},
            {"title": "Hedge trim", "caption": "Trimmed back a hedge.", "hashtags": ["#aylesbury"]}]}]}]})
    await s.on_text(upd(Msg("Fern: posts please")), ctx)
    summary = out[-1]; bt = dict(buttons()); show("posts folded")
    assert "2 Instagram posts ready" in summary[0] and "Cleared out" not in summary[0]
    m = Msg(summary[0]); await press(bt["View posts"], m)
    so = dict(buttons(-3)); show("posts opened")
    await press(so["Sign off"], m)
    assert any(isinstance(c[3], dict) and c[3].get("action") == "done" and c[3].get("id") == "m21" for c in CALLS); show("signed off")

    # ================= assistant features =================
    # ---- memory ----
    off = wording.WEEKDAYS[(now + timedelta(days=2)).weekday()]
    await s.on_text(upd(Msg(f"remember I don't work {off}s")), ctx)
    assert DB["team_notes"][-1]["content"].lower().startswith("josh: i don't work"); show("remember day off")
    await s.on_text(upd(Msg("remember Hazel likes afternoons")), ctx); show("remember client time")
    await s.on_text(upd(Msg("remember I start at 8")), ctx); out.clear()
    await s.on_text(upd(Msg("remember the side gate at Mill Lane sticks")), ctx); show("remember a plain fact")
    await s.on_text(upd(Msg(f"book Hazel {off}")), ctx)
    assert "13:00" in out[-1][0] and "day off" in out[-1][0]; show("booking respects memory")
    await s.on_text(upd(Msg(f"book Tom Fisher {wording.WEEKDAYS[(now + timedelta(days=3)).weekday()]}")), ctx)
    assert "08:00" in out[-1][0]; show("start time used")
    await s.on_text(upd(Msg("remember to ring the skip firm at 3")), ctx)
    assert "remind you" in out[-1][0]; show("remember to... is a reminder")
    await s.cmd_memory(upd(Msg("/memory")), ctx); show("/memory")
    notes_before = len(DB["team_notes"])
    await s.on_text(upd(Msg("forget the side gate")), ctx)
    assert len(DB["team_notes"]) == notes_before - 1; show("forget")
    p = s.prefs(); assert (now + timedelta(days=2)).weekday() in p["days_off"] and p["start"] == (8, 0) and p["client_time"]["c1"] == (13, 0)

    # ---- persona ----
    await s.on_text(upd(Msg("call yourself Mia")), ctx); show("name")
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m30", "helper": "room", "speaker": "basil", "content": "You're owed £80.", "actions": []}]})
    await s.on_text(upd(Msg("how is the business doing?")), ctx); assert out[-1][0].startswith("<b>Mia</b>\n"); show("room speaks as Mia")
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m31", "helper": "ivy", "speaker": None, "content": "Inbox is clear.", "actions": []}]})
    await s.on_text(upd(Msg("Ivy, anything new?")), ctx); assert out[-1][0].startswith("<b>Ivy</b> · Office\n"); show("teammate keeps name")
    await s.on_text(upd(Msg("use the team names")), ctx); out.clear()

    # ---- activity log ----
    await s.on_text(upd(Msg("what did you do today?")), ctx)
    logged = [t for t, mk in out]; undo_btns = [b.callback_data for t, mk in out if mk for row in mk.inline_keyboard for b in row]
    show("what did you do today")
    assert any("Logged" in t for t in logged) and undo_btns
    await asyncio.sleep(0)
    shared = [r["content"] for r in DB["assistant_activity"]]
    assert any(c.startswith("Logged") for c in shared), shared
    assert all(r.get("source") == "telegram" for r in DB["assistant_activity"]); show("activity copied to the CRM")
    v_before = len(DB["visits"])
    first_logged = next(i for i, (t, mk) in enumerate([(x, None) for x in logged]) if "Logged" in t)

    # ---- goals ----
    month = J.MONTH_NAMES[(now.month % 12)]
    for g in [f"goal: fill {month}", "my goal is to get 3 new hedge clients by March", "goal: take £2k this month",
              "goal: chase all the unpaid invoices by Friday", "goal: post on Instagram every week", "goalkeeper gloves"]:
        out.clear(); await s.on_text(upd(Msg(g)), ctx); print("   ", g, "->", out[-1][0].replace("\n", " | ") if out else None)
    await s.cmd_goals(upd(Msg("/goals")), ctx)
    end = dict(buttons()); show("/goals")
    await press(end["Done ✓"], Msg("🎯")); show("goal done")

    # ---- suggestions ----
    DB["garden_notes"].append({"id": "g1", "client_id": "c1", "note": "Prune the hydrangea", "due_on": str(today - timedelta(days=1)), "done": False})
    DB["clients"].append({"id": "c4", "user_id": UID, "name": "Rose Patel", "address": "2 Elm Way", "billing_mode": "hourly",
                          "hourly_rate": 25, "fixed_price": 0, "active": True, "email": None})
    s.crm._clients_at = 0
    DB["visits"] += [{"id": f"q{i}", "client_id": "c4", "visit_date": str(today - timedelta(days=60 + 14 * i)), "hours": 1, "amount": 25,
                      "billed": True, "missed": False, "invoice_id": "x"} for i in range(4)]
    await s.suggestions(ctx, 42, monday=True)
    bk = [b.callback_data for t, mk in out if mk and "hydrangea" in t for row in mk.inline_keyboard for b in row]
    sug_text = " ".join(t for t, mk in out)
    show("suggestions")
    await press(bk[0], Msg("🌱"))
    slots = dict(buttons()); show("free days")
    await press(list(slots.values())[0], Msg("Free days"))
    assert "Book it" in dict(buttons()) or "Book anyway" in dict(buttons()); show("booking from suggestion")
    await press(bk[1], Msg("🌱")); assert DB["garden_notes"][-1]["done"] is True; show("note done")
    assert "Rose Patel" in sug_text, "quiet regular not suggested"

    # ---- disk ----
    J.shutil.disk_usage = lambda path: (100 * 1024**3, 88 * 1024**3, 12 * 1024**3)
    s.state.kv("disk_checked", ""); await s.tick_disk(ctx); show("disk warning at 88%")
    s.state.kv("disk_checked", ""); await s.tick_disk(ctx); assert not out  # same level: no repeat
    J.shutil.disk_usage = lambda path: (100 * 1024**3, 96 * 1024**3, 4 * 1024**3)
    s.state.kv("disk_checked", ""); await s.tick_disk(ctx); assert "Nearly full" in out[-1][0]; out.clear()
    J.shutil.disk_usage = lambda path: (100 * 1024**3, 50 * 1024**3, 50 * 1024**3)
    s.state.kv("disk_checked", ""); await s.tick_disk(ctx); assert not out
    await s.cmd_disk(upd(Msg("/disk")), ctx); show("/disk")

    # ---- preferences move into the CRM once it has the columns ----
    await s.refresh_prefs(); assert s._crm_prefs is None  # before the migration: bot memory
    DB["settings"][0].update(working_days="1,2,3,4,5,6", day_start="09:00")
    for c in DB["clients"]: c.setdefault("preferred_start", None)
    await s.refresh_prefs()
    st = DB["settings"][0]
    print("    moved:", st["working_days"], st["day_start"], DB["clients"][0]["preferred_start"])
    off_iso = str((now + timedelta(days=2)).weekday() + 1)
    assert off_iso not in st["working_days"].split(",") and st["day_start"] == "08:00" and DB["clients"][0]["preferred_start"] == "13:00"
    await s.refresh_prefs(); assert s.state.kv("prefs_moved") == "1"
    # the app changes a client's time: the bot follows
    DB["clients"][2]["preferred_start"] = "10:30"; await s.refresh_prefs()
    assert s.prefs()["client_time"]["c3"] == (10, 30)
    # remembering now writes to the CRM
    # Any working day will do, but never Sunday: it isn't a working day to start
    # with (this failed on Saturdays, when "tomorrow" was Sunday).
    # Nor the day off set up above (two days on), so the two don't clash.
    day = next(now + timedelta(days=n) for n in range(1, 8)
               if (now + timedelta(days=n)).weekday() != 6 and str((now + timedelta(days=n)).weekday() + 1) != off_iso)
    wd, iso = wording.WEEKDAYS[day.weekday()], str(day.weekday() + 1)
    await s.on_text(upd(Msg(f"remember I don't work {wd}s")), ctx)
    assert iso not in DB["settings"][0]["working_days"].split(","); show("remember into the CRM")
    await s.on_text(upd(Msg(f"forget I don't work {wd}s")), ctx)
    assert iso in DB["settings"][0]["working_days"].split(","); show("forget restores the CRM")
    await s.on_text(upd(Msg("remember Tom Fisher likes mornings")), ctx)
    assert DB["clients"][1]["preferred_start"] == "09:00"; out.clear()
    await s.on_text(upd(Msg("forget Tom Fisher likes mornings")), ctx)
    assert DB["clients"][1]["preferred_start"] == ""; out.clear()

    # ---- the interpreter: any wording, several jobs, figures, and checks ----
    DB.setdefault("running_costs", []).append({"id": "rc1", "amount": 30, "frequency": "monthly"})
    for v in DB["visits"]:
        v.setdefault("materials_cost", 0); v.setdefault("missed", False)
    out.clear(); before = len(DB["visits"])
    ROUTE.append({"steps": [{"command": "log 2 hours at Hazel Brooks"}, {"command": "invoice Tom Fisher"}],
                  "question": None, "team": False})
    await s.on_text(upd(Msg("did 2hrs at hazels and then invoice tom fisher pls")), ctx)
    assert out[-1][0].startswith("🧠 Reading that as:") and "• invoice Tom Fisher" in out[-1][0], out
    # A guess that would change the CRM waits for Do it.
    assert len(DB["visits"]) == before and [b[0] for b in buttons()] == ["✓ Do it", "✗ Not that"], out
    await press(dict(buttons())["✓ Do it"], Msg(out[-1][0]))
    texts = [o[0] for o in out]
    assert len(DB["visits"]) == before + 1 and any("Logged 2h" in t or "Logged 2 h" in t for t in texts), texts
    assert any("Draft invoice for Tom Fisher" in t or "Tom Fisher has no work" in t for t in texts), texts
    sent = [c for c in CALLS if c[1] == "/functions/v1/bot-route"][-1][3]
    assert "Hazel Brooks" in sent["clients"] and sent["today"] == today.isoformat(), sent
    show("two jobs in one message, reworded, confirmed and run")
    # Confirmed once: the same wording runs straight away, without asking the model.
    assert s.learned_for("did 2hrs at hazels and then invoice tom fisher pls") == ["log 2 hours at Hazel Brooks", "invoice Tom Fisher"]
    calls = len([c for c in CALLS if c[1] == "/functions/v1/bot-route"])
    await s.on_text(upd(Msg("Did 2hrs at Hazels and then invoice Tom Fisher pls")), ctx)
    assert out[0][0].startswith("🧠 Like last time:") and len(DB["visits"]) == before + 2, out
    assert len([c for c in CALLS if c[1] == "/functions/v1/bot-route"]) == calls  # no model call
    DB["visits"].pop(); show("learned wording runs straight away")
    # The interpreter is shown what he's taught it.
    ROUTE.append({"steps": [], "question": None, "team": True})
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": []})
    await s.on_text(upd(Msg("something else entirely")), ctx)
    sent = [c for c in CALLS if c[1] == "/functions/v1/bot-route"][-1][3]
    assert sent["examples"][-1]["text"].startswith("did 2hrs"), sent; out.clear()

    # Not that: what he says next, the usual way, is learned for that wording.
    ROUTE.append({"steps": [{"command": "log 4 hours at Tom Fisher"}], "question": None, "team": False})
    await s.on_text(upd(Msg("tom 4")), ctx)
    await press(dict(buttons())["✗ Not that"], Msg(out[-1][0]))
    assert "What did you mean?" in out[-1][0]; n = len(DB["visits"])
    await s.on_text(upd(Msg("log 4 hours at Tom Hale")), ctx)
    assert len(DB["visits"]) == n + 1 and DB["visits"][-1]["client_id"] == "c3", DB["visits"][-1]
    assert "Next time “tom 4” means that" in out[-1][0] and s.learned_for("tom 4") == ["log 4 hours at Tom Hale"]
    DB["visits"].pop(); show("corrected and learned")

    # Read-only or self-confirming commands don't need Do it.
    assert not wording.needs_ok("invoice Sunny") and not wording.needs_ok("Tom paid £120") and not wording.needs_ok("what's on tomorrow")
    assert not wording.needs_ok("who owes me") and not wording.needs_ok("Hazel's phone number") and not wording.needs_ok("chase Peter")
    assert wording.needs_ok("log 3 hours at Hazel") and wording.needs_ok("book Hazel Tuesday 9am for 3 hours") and wording.needs_ok("Hazel cancelled")

    # A double: the same client again that day is flagged, with Undo to hand.
    ROUTE.append({"steps": [{"command": "log 2 hours at Hazel Brooks"}], "question": None, "team": False})
    await s.on_text(upd(Msg("hazel again 2hrs")), ctx)
    await press(dict(buttons())["✓ Do it"], Msg(out[-1][0]))
    assert any("already a visit logged that day" in o[0] for o in out), out; show("double logging flagged")

    # A figures question: answered from the CRM, not by the model.
    ROUTE.append({"steps": [{"stats": {"metric": "earned", "from": None, "to": None, "client": "Hazel Brooks"}}],
                  "question": None, "team": False})
    await s.on_text(upd(Msg("how much have i made at hazels this month")), ctx)
    assert "Work done at Hazel Brooks this month so far" in out[-1][0], out[-1]; show("earned at a client")
    first = today.replace(day=1)
    for metric in ("hours", "visits", "top_clients", "profit", "costs", "invoiced", "received", "owed", "unbilled"):
        ROUTE.append({"steps": [{"stats": {"metric": metric, "from": str(first), "to": str(today), "client": None}}]})
        await s.on_text(upd(Msg(f"tell me {metric} please")), ctx)
        assert out[-1][0] and "can't work" not in out[-1][0], (metric, out[-1])
    print("   ", out[-4][0].splitlines()[0])
    show("every figures question answers")

    # Something essential missing: the interpreter's question goes back.
    ROUTE.append({"steps": [], "question": "How many hours at Hazel's?", "team": False})
    out.clear(); await s.on_text(upd(Msg("sort hazel out for today")), ctx)
    assert out[-1][0] == "How many hours at Hazel's?"; out.clear()

    # Not for the bot (or the interpreter is down): the team gets it, as before.
    TEAM_REPLY.clear(); TEAM_REPLY.update({"replies": [{"id": "m10", "speaker": "ivy", "content": "Drafted.", "actions": []}]})
    ROUTE.append({"steps": [], "question": None, "team": True})
    await s.on_text(upd(Msg("draft a nice reply to the new enquiry")), ctx)
    assert [c for c in CALLS if c[1] == "/functions/v1/team"][-1][3]["text"] == "draft a nice reply to the new enquiry"
    await s.on_text(upd(Msg("write me a poem about hedges")), ctx)  # ROUTE empty: interpreter down
    assert [c for c in CALLS if c[1] == "/functions/v1/team"][-1][3]["text"] == "write me a poem about hedges"
    show("chat still reaches the team")
    assert wording.looks_multi("log 3 hours at Hazel and invoice Sunny") and wording.looks_multi("Tom paid £120. Also chase Peter")
    assert not wording.looks_multi("Can you add a hedge cutting visit for sunny, Full day £350. Plus waste removed at £60. 4th December")
    assert not wording.looks_multi("note for Hazel: cut back the laurel and add mulch")

    # Invoice checks: two visits the same day, cheap work, and a booked day never logged.
    out.clear()
    hz = next(c for c in DB["clients"] if c["id"] == "c1")
    day = (today - timedelta(days=3)).isoformat()
    for vid in ("chk1", "chk2"):
        DB["visits"].append({"id": vid, "user_id": UID, "client_id": "c1", "visit_date": day, "hours": 4,
                             "description": None, "materials_cost": 0, "amount": 40, "billed": False,
                             "invoice_id": None, "missed": False})
    DB["scheduled_jobs"].append({"id": "jchk", "client_id": "c1", "starts_at": crm.utc(now - timedelta(days=5)),
                                 "duration_minutes": 120, "status": "scheduled", "notes": None, "visit_id": None})
    notes = await s.crm.invoice_checks(hz, [v for v in DB["visits"] if v["id"] in ("chk1", "chk2")])
    print("   ", notes)
    assert any("2 visits on" in n for n in notes) and any("At £25.00/h" in n for n in notes)
    assert any("no visit logged" in n for n in notes), notes
    show("invoice checks")

    # ---- quotes: priced from his rate, never invented, saved as a draft ----
    DB.setdefault("quotes", []); DB.setdefault("quote_items", [])
    ROUTE.append({"steps": [{"quote": {"client": "Hazel Brooks", "notes": None, "items": [
        {"description": "Turf (m²)", "quantity": 20, "unit": "item", "unit_price": None, "labour": False},
        {"description": "Topsoil bags", "quantity": 4, "unit": "item", "unit_price": 6.5, "labour": False},
        {"description": "Labour", "quantity": 1, "unit": "day", "unit_price": None, "labour": True}]}}],
        "question": None, "team": False})
    await s.on_text(upd(Msg("quote hazel for 20 sq m turf, 4 bags topsoil at 6.50 and a days labour")), ctx)
    q = out[-1][0]
    assert "Turf (m²) × 20: price?" in q and "Topsoil bags × 4 at £6.50 = £26.00" in q, q
    assert "Labour (days) × 1 at £200.00 (8 h at £25.00) = £200.00" in q and "No price yet for: Turf (m²)" in q, q
    await press(dict(buttons())["Save draft"], Msg(q))
    qt = DB["quotes"][-1]
    assert qt["number"] == "Q-0007" and qt["client_id"] == "c1" and qt["status"] == "draft" and qt["subtotal"] == 226, qt
    assert [i["unit_price"] for i in DB["quote_items"]] == [0, 6.5, 200.0] and "Saved as draft quote Q-0007" in out[-1][0]
    show("quote drafted and saved")

    # ---- a one-off invoice for someone new, from the message itself ----
    text = "Can you add a invoice for Jo Euston Moore, Bunstrux, Tring.\n4 hours at £30 per hour over 2 visits General maintenance"
    ROUTE.append({"steps": [{"one_off": {"client": "Jo Euston Moore", "address": "Bunstrux, Tring", "lines": [
        {"description": "General maintenance (2 visits)", "quantity": 4, "unit_price": 30, "date": None}]}}],
        "question": None, "team": False})
    n_clients = len(DB["clients"])
    await s.on_text(upd(Msg(text)), ctx)
    pv = out[-1][0]
    assert "One-off invoice for Jo Euston Moore" in pv and "Not a client yet" in pv and "Bunstrux, Tring" in pv, pv
    assert "General maintenance (2 visits): 4 × £30.00 = £120.00" in pv and "Total £144.00 incl. VAT £24.00" in pv, pv
    await press(dict(buttons())["Create draft"], Msg(pv))
    jo = DB["clients"][-1]
    assert len(DB["clients"]) == n_clients + 1 and jo["name"] == "Jo Euston Moore" and jo["hourly_rate"] == 30, jo
    made = INVOICES[-1]
    assert made["clientId"] == jo["id"] and made["visitIds"] == [] and made["expectedTotal"] == 144, made
    assert made["lines"] == [{"description": "General maintenance (2 visits)", "quantity": 4.0, "unitPrice": 30.0, "date": None}]
    assert "Draft invoice INV-8 made. Jo Euston Moore is in Clients now." in out[-2][0], out[-2]
    assert "📄 Check the PDF" in dict(buttons()), out[-1]  # and it can go straight out
    show("one-off invoice for someone new")
    # "invoice Tom Hale, £250 for the fence": an existing client, but not his logged visits.
    assert wording.INVOICE_RE.match("invoice Tom Hale £250 for the fence")
    ROUTE.append({"steps": [{"one_off": {"client": "Tom Hale", "address": None, "lines": [
        {"description": "Fence", "quantity": 1, "unit_price": 250, "date": None}]}}]})
    await s.on_text(upd(Msg("invoice Tom Hale £250 for the fence")), ctx)
    assert "One-off invoice for Tom Hale" in out[-1][0] and "Not a client yet" not in out[-1][0], out[-1]
    out.clear()

    # ---- sending an invoice from here: check the PDF, email, WhatsApp ----
    th = next(c for c in DB["clients"] if c["id"] == "c3"); th["email"] = "tom@example.com"; s.crm._clients_at = 0
    jo_inv = DB["invoices"][-1]
    assert jo_inv["status"] == "draft"
    await s.on_text(upd(Msg("send Tom Hale's invoice")), ctx)
    tom_inv = next(i for i in reversed(DB["invoices"]) if i["client_id"] == "c3" and i["status"] in ("draft", "sent"))
    panel = dict(buttons())
    assert {"📄 Check the PDF", "📧 Email it to tom@example.com", "💬 Send on WhatsApp"} <= set(panel), panel
    await press(panel["📄 Check the PDF"], Msg("Send it now"))
    assert any(o[0].startswith("DOC ") and o[0].endswith("Happy with it?") for o in out), out
    await press(dict(buttons())["💬 Send on WhatsApp"], Msg("Send it now"))
    wa = [b for row in out[-1][1].inline_keyboard for b in row if b.text == "💬 Open WhatsApp"][0]
    assert wa.url.startswith("https://wa.me/447700900123?text=") and "invoice.example.co.uk" in out[-1][0], out[-1]
    await press(dict(buttons())["✓ I've sent it"], Msg(out[-1][0]))
    assert tom_inv["status"] == "sent" and "Marked as sent" in out[-1][0], (tom_inv, out[-1])
    show("send on WhatsApp")
    # The draft made for Jo earlier: email straight from here.
    jo = next(c for c in DB["clients"] if c["id"] == jo_inv["client_id"]); jo["email"] = "jo@example.com"; s.crm._clients_at = 0
    await s.send_panel(Msg("x"), jo_inv["id"], jo["id"])
    await press(dict(buttons())["📧 Email it to jo@example.com"], Msg("Send it now"))
    assert jo_inv["status"] == "sent" and "emailed to jo@example.com and marked as sent" in out[-1][0], out[-1]
    show("email from here")
    assert not wording.needs_ok("send Hazel's invoice")

    # ---- quotes waiting a week: nudge, then yes → find a day ----
    DB["quotes"].append({"id": "qw1", "client_id": "c1", "number": "Q-0003", "contact_name": "Hazel Brooks",
                         "contact_phone": "07700 900456", "total": 480, "status": "sent", "issue_date": str(today - timedelta(days=9)),
                         "sent_at": f"{today - timedelta(days=9)}T10:00:00+00:00", "valid_until": str(today + timedelta(days=20)),
                         "decided_at": None})
    await s.quote_followups(BOT, 42)
    card = next(o for o in out if "Quote Q-0003 for Hazel Brooks" in o[0])
    names = {b.text: b for row in card[1].inline_keyboard for b in row}
    assert names["💬 Nudge on WhatsApp"].url.startswith("https://wa.me/447700900456") and "Sent 9 days ago" in card[0]
    out.clear(); await s.quote_followups(BOT, 42); assert not [o for o in out if "Q-0003" in o[0]]  # once a week
    await press(names["✓ They said yes"].callback_data, Msg(card[0]))
    assert DB["quotes"][-1]["status"] == "accepted" and any("Free days for Hazel Brooks" in o[0] for o in out), out
    show("quote nudged, accepted, booking offered")

    # ---- rates check ----
    going, low = await s.crm.rates_check()
    print("    going:", going, [(r["client"]["name"], r["rate"], r["new"]) for r in low])
    assert going == 30 and any(r["client"]["name"] == "Hazel Brooks" and r["new"] == 27 for r in low), low
    await s.on_text(upd(Msg("rates check")), ctx)
    row = next(o for o in out if o[0].startswith("• Hazel Brooks: £25.00/h → £27.00/h"))
    btn = {b.text: b.callback_data for r in row[1].inline_keyboard for b in r}
    await press(btn["Message them"], Msg(row[0]))
    assert "my hourly rate will be £27.00" in out[-1][0], out[-1]
    await press(btn["Set £27.00"], Msg(row[0]))
    assert "Change Hazel Brooks from £25.00/h to £27.00/h?" in out[-1][0], out[-1]
    show("rates check")
    assert wording.gap_words(14) == "every 2 weeks" and wording.gap_words(30) == "every month" and wording.gap_words(10) == "every 10 days"

    # ---- receipts: a photo with no caption is read, then he picks the client ----
    ROUTE.append({"receipt": True, "total": 42.5, "what": "bark mulch", "supplier": "B&Q"})
    mats_before = sum(float(v.get("materials_cost") or 0) for v in DB["visits"] if v["client_id"] == "c1")
    await s.on_photo(upd(Msg(photo=[NS(file_id="rc1")])), ctx)
    assert "Looks like a receipt: £42.50 for bark mulch (B&Q)" in out[-1][0], out[-1]
    assert "Not a receipt, just a photo" in dict(buttons())
    await s.on_text(upd(Msg("Hazel")), ctx)  # typed instead of tapped
    mats_after = sum(float(v.get("materials_cost") or 0) for v in DB["visits"] if v["client_id"] == "c1")
    assert round(mats_after - mats_before, 2) == 42.5 and "Added £42.50 of bark mulch" in out[-1][0], out
    show("receipt read and added")
    ROUTE.append({"receipt": True, "total": 9.99, "what": "gloves", "supplier": None})
    await s.on_photo(upd(Msg(photo=[NS(file_id="rc2")])), ctx)
    await press(dict(buttons())["Not a receipt, just a photo"], Msg(out[-1][0]))
    assert out[-2][0] == "EDIT Just a photo, then." and out[-1][0].startswith("Which client is this for?"), out
    s.state.kv("photo_waiting", ""); show("not a receipt after all")

    # ---- the monthly money check-in ----
    text = await s.crm.month_text(today)
    print("   ", text.replace("\n", "\n    "))
    assert "£-" not in text and text.startswith("📅 ") and "Work done:" in text and "Still to invoice:" in text and "Running costs" in text
    await s.cmd_month(upd(Msg("/month")), ctx); assert out[-1][0].startswith("📅 "); out.clear()
    s.monthly = "08:00"; s.state.kv("monthly", "")
    class FirstOfMonth(J.datetime):
        @classmethod
        def now(cls, tz=None):
            return J.datetime(2027, 1, 1, 9, 0, tzinfo=tz)
    real = J.datetime; patch("datetime", FirstOfMonth)
    try:
        await s.tick_monthly(ctx); await s.tick_monthly(ctx)
    finally:
        patch("datetime", real)
    pushed = [o for o in out if o[0].startswith("PUSH") and "December 2026 in money" in o[0]]
    assert len(pushed) == 1, out; show("monthly check-in, once")

    await dropped_connections(show)
    await updates_and_backups(show)
    await after_tax(show)
    await coming_in(show)

    print("\nALL CHECKS PASSED")

asyncio.run(main())
