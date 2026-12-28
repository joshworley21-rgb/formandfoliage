"""
What the owner's messages mean: the wordings the bot knows, turned into figures,
dates and names. Only reads text: nothing here talks to the CRM or Telegram.
"""

import re
from datetime import date, datetime, timedelta

from crm import (
    norm, TZ,
)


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
# His own takings, however he puts it: "profit this month", "How much have I earnt this
# month after tax", "what did we make last week?". Rather than list the phrasings, every
# word must be one of these, so a client's name or anything else sends it elsewhere.
_MONTH_WORDS = set(MONTHS) | {"january", "february", "march", "april", "june", "july", "august", "september", "sept",
                              "october", "november", "december"}
_PROFIT_WORDS = {"profit", "profits", "takehome"}
_WORK_WORDS = {"revenue", "turnover", "earnings", "income", "takings"}
_EARN_WORDS = {"earn", "earned", "earnt", "earning", "made", "make", "making", "take", "taken"}
_MONEY_FILLER = set("""how much money whats what is was were are am have has had ive weve did do does will i we me my our the
    a an and in for from of on to so far been be it all that show tell give get got please hi hey work figure figures number
    total overall roughly about business ill home pay put set after before less minus without tax taxes taxed net gross
    once taking off out with over now actually really just this last past month week year months weeks today yesterday
    current currently""".split())


_COMING_WORDS = _MONEY_FILLER | set("""should would come comes coming due expect expects expected expecting when if assuming
    every everyone everybody everything outstanding open unpaid invoice invoices paid pays cleared settled cash income
    altogether plus including drafts draft sent owed left""".split())


def coming_in_question(text):
    """"What should come in this month once all outstanding invoices are paid?" """
    words = set(re.findall(r"[a-z]+", re.sub(r"['’]", "", text.lower())))
    if re.search(r"[\d£]", text) or not words <= _COMING_WORDS or words & {"last", "past", "yesterday", "week", "weeks", "year", "today"}:
        return False
    if not words & {"how", "what", "whats", "total", "expected", "money"}:
        return False
    coming = words & {"come", "comes", "coming", "expect", "expected", "expecting"}
    once_paid = words & {"once", "when", "if", "assuming", "after"} and words & {"paid", "pays", "pay", "cleared", "settled"}
    return bool(coming and words & {"much", "money", "cash", "income", "month", "invoice", "invoices", "paid"} or once_paid)


def money_question(text, today):
    """A question about his own earnings or profit, as (figure, first day, last day); else None."""
    said = re.sub(r"take[- ]home", "takehome", re.sub(r"['’]", "", text.lower()))
    if re.search(r"[^a-z\s?.,!&-]", said):
        return None
    words = re.findall(r"[a-z]+", said)
    # "September" as "sep" or in full; "may" and "march" only after "in", "for" or "last".
    months = [i for i, w in enumerate(words) if w[:3] in MONTHS and w in _MONTH_WORDS
              and (w not in ("may", "march", "mar") or i and words[i - 1] in ("in", "for", "last", "during"))]
    known = _PROFIT_WORDS | _WORK_WORDS | _EARN_WORDS | _MONEY_FILLER | {"during", "left", "keep", "aside"}
    if len(months) > 1 or any(w not in known for i, w in enumerate(words) if i not in months):
        return None
    has = set(words)
    taxed = bool(has & {"tax", "taxes", "taxed"}) and "tax year" not in said
    after = taxed and bool(has & {"aside", "after", "before", "less", "minus", "without", "once"})
    span = bool(months or has & {"today", "yesterday", "week", "month", "year"})
    whose = bool(has & {"i", "ive", "ill", "we", "weve", "my", "our"})
    if not (has & (_PROFIT_WORDS | _WORK_WORDS) or after or has & _EARN_WORDS and whose):
        return None
    # "What is income tax" and "what's turnover" aren't about his month.
    if not (span or whose or after or len(words) <= 2 and not taxed):
        return None
    if has & {"months", "weeks"}:
        return None
    # Asked about tax without saying work or revenue: the profit answer gives both.
    metric = "profit" if has & _PROFIT_WORDS or taxed and not has & _WORK_WORDS else "earned"
    last = bool(has & {"last", "past"})
    start, end = today.replace(day=1), today
    if months:
        n = MONTHS.index(words[months[0]][:3]) + 1
        start = date(today.year - (n > today.month or last and n == today.month), n, 1)
        end = min(today, (start + timedelta(days=31)).replace(day=1) - timedelta(days=1))
    elif "today" in has:
        start = today
    elif "yesterday" in has:
        start = end = today - timedelta(days=1)
    elif "week" in has:
        start = today - timedelta(days=today.weekday() + 7 * last)
        end = min(today, start + timedelta(days=6))
    elif "year" in has:
        first = (4, 6) if "tax year" in said else (1, 1)
        start = date(today.year, *first)
        if start > today:
            start = date(today.year - 1, *first)
        if last:
            start, end = date(start.year - 1, *first), start - timedelta(days=1)
    elif last:
        end = start - timedelta(days=1)
        start = end.replace(day=1)
    return metric, start.isoformat(), end.isoformat()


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
