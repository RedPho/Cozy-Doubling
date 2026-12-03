"""Café hours, called "Shared focus hour" in the app ([CAFE-08]; "The Long Table" in 2.1.0): a few
fixed daily times when anyone can drop into the room and focus at the same time as others.

The room never closes. Café hours drive the countdown in the app, "I'll be there" (a saved seat),
two calm pushes without head counts (a heads-up to everyone shortly before it starts, and "it has
started" to the people who said they'd be there), and the rewards in `long_table.py`: 3× Leaves and
a stamp card. Code names keep "cafe"; only what people read says "Shared focus hour".

All datetimes here are naive UTC, like the rest of the backend.
"""
import datetime as dt
import logging
from dataclasses import dataclass
from typing import Callable, Iterable, Optional

from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.config import settings
from app.models.cafe import CafePush, CafeSeat
from app.models.profile import Profile
from app.services.notification import PushOutcome, forget_unregistered_tokens

logger = logging.getLogger("cafe_hours")

HEADS_UP = "heads_up"
OPENING = "opening"

# A late "café hour has started" push (server was down at opening) still goes out this long after opening.
OPENING_PUSH_GRACE = dt.timedelta(minutes=10)
# Seats are personal data about someone's plans; they are deleted this long after their hour ends.
SEAT_RETENTION_AFTER_HOUR = dt.timedelta(days=1)

MAX_HOUR_MINUTES = 12 * 60
MAX_HEADS_UP_MINUTES = 3 * 60
MAX_LEAF_MULTIPLIER = 10
MAX_STAMPS_PER_CARD = 100
MAX_CARD_LEAVES = 100_000
# Sessions longer than this are not searched for café hours (the 12 h cap makes them impossible anyway).
MAX_OVERLAP_SPAN = dt.timedelta(days=3)
# The first app (versionCode) with The Long Table. Older apps would show its pushes as plain notifications
# for a screen they don't have, so they never get them; a phone gets them from its first start on 2.1.0.
LONG_TABLE_MIN_APP_VERSION = 11


def utcnow() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc).replace(tzinfo=None)


def to_naive_utc(value: dt.datetime) -> dt.datetime:
    if value.tzinfo is not None:
        value = value.astimezone(dt.timezone.utc).replace(tzinfo=None)
    return value


def iso_utc(value: dt.datetime) -> str:
    """'2026-12-02T18:00:00Z' for a naive UTC datetime."""
    return value.replace(tzinfo=dt.timezone.utc).isoformat().replace("+00:00", "Z")


def epoch_ms(value: dt.datetime) -> int:
    return int(value.replace(tzinfo=dt.timezone.utc).timestamp() * 1000)


@dataclass(frozen=True)
class CafeHour:
    starts_at: dt.datetime
    ends_at: dt.datetime

    def contains(self, now: dt.datetime) -> bool:
        return self.starts_at <= now < self.ends_at


@dataclass(frozen=True)
class CafeSchedule:
    times: tuple[tuple[int, int], ...]  # sorted (hour, minute) pairs in UTC
    minutes: int
    heads_up_minutes: int

    @classmethod
    def parse(cls, raw_times: str, minutes: int, heads_up_minutes: int) -> "CafeSchedule":
        """Validates the configuration; raises ValueError with a readable reason."""
        times: list[tuple[int, int]] = []
        for part in (raw_times or "").split(","):
            part = part.strip()
            if not part:
                continue
            hh, sep, mm = part.partition(":")
            if not sep or not hh.isdigit() or not mm.isdigit() or len(mm) != 2 or len(hh) > 2:
                raise ValueError(f"CAFE_HOURS_UTC: '{part}' is not HH:MM")
            hour, minute = int(hh), int(mm)
            if not (0 <= hour < 24 and 0 <= minute < 60):
                raise ValueError(f"CAFE_HOURS_UTC: '{part}' is not a valid time of day")
            if (hour, minute) in times:
                raise ValueError(f"CAFE_HOURS_UTC: '{part}' is listed twice")
            times.append((hour, minute))
        if not times:
            raise ValueError("CAFE_HOURS_UTC must list at least one HH:MM time")
        if not 1 <= minutes <= MAX_HOUR_MINUTES:
            raise ValueError(f"CAFE_HOUR_MINUTES must be between 1 and {MAX_HOUR_MINUTES}")
        if not 1 <= heads_up_minutes <= MAX_HEADS_UP_MINUTES:
            raise ValueError(f"CAFE_HEADS_UP_MINUTES must be between 1 and {MAX_HEADS_UP_MINUTES}")
        times.sort()
        starts = [h * 60 + m for h, m in times]
        for i, start in enumerate(starts):
            following = starts[(i + 1) % len(starts)] + (24 * 60 if i + 1 == len(starts) else 0)
            if following - start < minutes:
                raise ValueError("Café hours overlap: CAFE_HOUR_MINUTES is longer than the gap between two hours")
        return cls(times=tuple(times), minutes=minutes, heads_up_minutes=heads_up_minutes)

    @classmethod
    def from_settings(cls) -> "CafeSchedule":
        return cls.parse(settings.CAFE_HOURS_UTC, settings.CAFE_HOUR_MINUTES, settings.CAFE_HEADS_UP_MINUTES)

    @property
    def heads_up(self) -> dt.timedelta:
        return dt.timedelta(minutes=self.heads_up_minutes)

    def hours_around(self, now: dt.datetime) -> list[CafeHour]:
        """Every café hour starting yesterday, today or tomorrow (UTC), in order."""
        now = to_naive_utc(now)
        duration = dt.timedelta(minutes=self.minutes)
        hours = []
        for day_offset in (-1, 0, 1):
            day = now.date() + dt.timedelta(days=day_offset)
            for hour, minute in self.times:
                start = dt.datetime.combine(day, dt.time(hour, minute))
                hours.append(CafeHour(starts_at=start, ends_at=start + duration))
        return hours

    def current_hour(self, now: dt.datetime) -> Optional[CafeHour]:
        now = to_naive_utc(now)
        return next((h for h in self.hours_around(now) if h.contains(now)), None)

    def next_hour(self, now: dt.datetime) -> CafeHour:
        """The first café hour that starts strictly after `now`."""
        now = to_naive_utc(now)
        return next(h for h in self.hours_around(now) if h.starts_at > now)

    def seat_hour(self, now: dt.datetime) -> CafeHour:
        """The hour "Save me a seat" refers to: the open one, else the next one."""
        return self.current_hour(now) or self.next_hour(now)

    def overlaps(self, start: dt.datetime, end: dt.datetime) -> list[tuple[CafeHour, float]]:
        """Every café hour that [start, end) touches, with the seconds they share, in order."""
        start, end = to_naive_utc(start), to_naive_utc(end)
        if end <= start:
            return []
        start = max(start, end - MAX_OVERLAP_SPAN)
        duration = dt.timedelta(minutes=self.minutes)
        found: list[tuple[CafeHour, float]] = []
        day = start.date() - dt.timedelta(days=1)
        while day <= end.date():
            for hour, minute in self.times:
                opens = dt.datetime.combine(day, dt.time(hour, minute))
                shared = (min(end, opens + duration) - max(start, opens)).total_seconds()
                if shared > 0:
                    found.append((CafeHour(starts_at=opens, ends_at=opens + duration), shared))
            day += dt.timedelta(days=1)
        return found

    def due_pushes(self, now: dt.datetime) -> list[tuple[str, CafeHour]]:
        """Pushes whose time window contains `now`. The caller still has to claim each one."""
        now = to_naive_utc(now)
        due: list[tuple[str, CafeHour]] = []
        upcoming = self.next_hour(now)
        if upcoming.starts_at - self.heads_up <= now:
            due.append((HEADS_UP, upcoming))
        current = self.current_hour(now)
        if current is not None and now < current.starts_at + OPENING_PUSH_GRACE:
            due.append((OPENING, current))
        return due


@dataclass(frozen=True)
class LongTableRules:
    """The Long Table rewards ([CAFE-06], [CAFE-07])."""
    leaf_multiplier: int
    stamp_minutes: int
    stamps_per_card: int
    card_leaves: int

    @classmethod
    def parse(cls, leaf_multiplier: int, stamp_minutes: int, stamps_per_card: int, card_leaves: int,
              hour_minutes: int) -> "LongTableRules":
        """Validates the configuration; raises ValueError with a readable reason."""
        if not 1 <= leaf_multiplier <= MAX_LEAF_MULTIPLIER:
            raise ValueError(f"CAFE_LEAF_MULTIPLIER must be between 1 and {MAX_LEAF_MULTIPLIER}")
        if not 1 <= stamp_minutes <= hour_minutes:
            raise ValueError("CAFE_STAMP_MINUTES must be between 1 and CAFE_HOUR_MINUTES")
        if not 1 <= stamps_per_card <= MAX_STAMPS_PER_CARD:
            raise ValueError(f"CAFE_STAMPS_PER_CARD must be between 1 and {MAX_STAMPS_PER_CARD}")
        if not 0 <= card_leaves <= MAX_CARD_LEAVES:
            raise ValueError(f"CAFE_CARD_LEAVES must be between 0 and {MAX_CARD_LEAVES}")
        return cls(leaf_multiplier, stamp_minutes, stamps_per_card, card_leaves)

    @classmethod
    def from_settings(cls) -> "LongTableRules":
        return cls.parse(settings.CAFE_LEAF_MULTIPLIER, settings.CAFE_STAMP_MINUTES, settings.CAFE_STAMPS_PER_CARD,
                         settings.CAFE_CARD_LEAVES, settings.CAFE_HOUR_MINUTES)


# ── Messages ─────────────────────────────────────────────────────────────────
# English fallback only: the app words café pushes itself, in the phone's language.
# No head counts: the pushes go out before most people sit down (many join *because* of the push),
# so a count would nearly always read "1 person" and make the table look empty. The live count is
# on the Home card instead, where it refreshes while people arrive.

def build_heads_up_message(heads_up_minutes: int, multiplier: int = 1) -> tuple[str, str]:
    title = f"Shared focus hour starts in {heads_up_minutes} minutes"
    body = f"{multiplier}× Leaves for every focus minute during the hour." if multiplier > 1 else "Anyone can drop in."
    return title, body


def build_opening_message(multiplier: int = 1) -> tuple[str, str]:
    title = "Shared focus hour has started"
    # The app says "3× Leaves until 22:00" in the phone's own time zone (from `hour_end_ms`). The
    # server does not know that time zone, so its fallback names no clock time.
    body = "Drop in when you're ready."
    if multiplier > 1:
        body += f" {multiplier}× Leaves for every focus minute during the hour."
    return title, body


# ── Seats ────────────────────────────────────────────────────────────────────

def seat_count(db: Session, hour: CafeHour) -> int:
    return db.query(CafeSeat).filter(CafeSeat.hour_start == hour.starts_at).count()


def has_seat(db: Session, user_id: str, hour: CafeHour) -> bool:
    return db.query(CafeSeat).filter(
        (CafeSeat.user_id == user_id) & (CafeSeat.hour_start == hour.starts_at)
    ).first() is not None


def save_seat(db: Session, user_id: str, hour: CafeHour, now: dt.datetime) -> None:
    """Idempotent: saving twice (or from two requests at once) keeps one seat."""
    if has_seat(db, user_id, hour):
        return
    db.add(CafeSeat(user_id=user_id, hour_start=hour.starts_at, created_at=now))
    try:
        db.commit()
    except IntegrityError:
        db.rollback()


def cancel_seat(db: Session, user_id: str, hour: CafeHour) -> None:
    db.query(CafeSeat).filter(
        (CafeSeat.user_id == user_id) & (CafeSeat.hour_start == hour.starts_at)
    ).delete(synchronize_session=False)
    db.commit()


def delete_old_seats(db: Session, now: dt.datetime, schedule: CafeSchedule) -> int:
    cutoff = now - dt.timedelta(minutes=schedule.minutes) - SEAT_RETENTION_AFTER_HOUR
    deleted = db.query(CafeSeat).filter(CafeSeat.hour_start < cutoff).delete(synchronize_session=False)
    db.commit()
    return deleted


# ── Pushes ───────────────────────────────────────────────────────────────────

def claim_push(db: Session, hour: CafeHour, kind: str, now: dt.datetime) -> bool:
    """True for exactly one caller per (hour, kind), across restarts and workers.

    The row is written *before* sending: if the server dies mid-send the push is lost rather than
    sent twice. A calm app would rather skip one reminder than buzz someone twice.
    """
    db.add(CafePush(hour_start=hour.starts_at, kind=kind, claimed_at=now))
    try:
        db.commit()
        return True
    except IntegrityError:
        db.rollback()
        return False


def _push_tokens(rows: Iterable[tuple[str, Optional[str]]], exclude_user_ids: set[str]) -> list[str]:
    tokens: list[str] = []
    seen: set[str] = set()
    for user_id, token in rows:
        if not token or user_id in exclude_user_ids or token in seen:
            continue
        seen.add(token)
        tokens.append(token)
    return tokens


def heads_up_tokens(db: Session, exclude_user_ids: set[str]) -> list[str]:
    rows = db.query(Profile.id, Profile.fcm_token).filter(
        Profile.cafe_push_enabled.is_(True) & Profile.fcm_token.isnot(None)
        & (Profile.fcm_app_version >= LONG_TABLE_MIN_APP_VERSION)
    ).all()
    return _push_tokens(rows, exclude_user_ids)


def opening_tokens(db: Session, hour: CafeHour, exclude_user_ids: set[str]) -> list[str]:
    rows = db.query(Profile.id, Profile.fcm_token).join(
        CafeSeat, CafeSeat.user_id == Profile.id
    ).filter(
        (CafeSeat.hour_start == hour.starts_at)
        & Profile.cafe_push_enabled.is_(True)
        & Profile.fcm_token.isnot(None)
        & (Profile.fcm_app_version >= LONG_TABLE_MIN_APP_VERSION)
    ).all()
    return _push_tokens(rows, exclude_user_ids)


PushSender = Callable[[list[str], dict[str, str], int], PushOutcome]


def _default_sender(tokens: list[str], data: dict[str, str], ttl_seconds: int) -> PushOutcome:
    from app.services.notification import send_cafe_push
    return send_cafe_push(tokens, data, ttl_seconds)


def run_cafe_tick(
    db: Session,
    now: dt.datetime,
    in_room_user_ids: set[str],
    send: Optional[PushSender] = None,
    schedule: Optional[CafeSchedule] = None,
) -> list[tuple[str, int]]:
    """One scheduler step: sends whatever push is due (at most once ever) and tidies old seats.

    Returns (kind, devices) for every push this call sent.
    """
    schedule = schedule or CafeSchedule.from_settings()
    multiplier = settings.CAFE_LEAF_MULTIPLIER
    send = send or _default_sender
    now = to_naive_utc(now)
    sent: list[tuple[str, int]] = []

    for kind, hour in schedule.due_pushes(now):
        if not claim_push(db, hour, kind, now):
            continue
        if kind == HEADS_UP:
            tokens = heads_up_tokens(db, in_room_user_ids)
            title, body = build_heads_up_message(schedule.heads_up_minutes, multiplier)
            # The app words the push in the phone's language from these; title/body are the fallback.
            # No "seats": apps that predate the shared focus hour then fall back to their count-free wording.
            counts = {"minutes": str(schedule.heads_up_minutes), "multiplier": str(multiplier)}
            # Undelivered after opening, "starts in 15 minutes" would be wrong: let FCM drop it.
            expires_at = hour.starts_at
        else:
            tokens = opening_tokens(db, hour, in_room_user_ids)
            title, body = build_opening_message(multiplier)
            counts = {"multiplier": str(multiplier)}
            expires_at = hour.ends_at

        delivered = 0
        forgotten = 0
        if tokens:
            data = {
                "type": f"cafe_{kind}",
                "title": title,
                "body": body,
                "hour_start": iso_utc(hour.starts_at),
                # So the app can say "until 22:00" in the phone's own time zone ([CAFE-08]).
                "hour_end_ms": str(epoch_ms(hour.ends_at)),
                # Same tag on the device replaces instead of stacking, a last guard against doubles.
                "tag": f"cafe-{kind}-{iso_utc(hour.starts_at)}",
                **counts,
            }
            ttl_seconds = max(60, int((expires_at - now).total_seconds()))
            try:
                outcome = send(tokens, data, ttl_seconds)
                delivered = outcome.accepted
                # A dead token would fail every push from now on; the app re-sends its current one.
                forgotten = forget_unregistered_tokens(db, outcome.unregistered)
            except Exception as exc:  # pragma: no cover - the sender already swallows FCM errors
                logger.warning(f"Café {kind} push failed: {exc}")

        db.query(CafePush).filter(
            (CafePush.hour_start == hour.starts_at) & (CafePush.kind == kind)
        ).update({CafePush.recipients: delivered}, synchronize_session=False)
        db.commit()
        note = f", {forgotten} unregistered token(s) forgotten" if forgotten else ""
        logger.info(f"Café {kind} push for {iso_utc(hour.starts_at)}: {delivered}/{len(tokens)} device(s){note}")
        sent.append((kind, delivered))

    delete_old_seats(db, now, schedule)
    return sent
