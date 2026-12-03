import datetime as dt
import threading

import pytest
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker
from starlette.testclient import TestClient

from app.config import settings
from app.database import Base, get_db
from app.main import app
from app.models.cafe import CafePush, CafeSeat
from app.models.profile import Profile
from app.services import cafe_hours
from app.services.notification import PushOutcome
from app.services.cafe_hours import (
    HEADS_UP,
    LONG_TABLE_MIN_APP_VERSION,
    OPENING,
    CafeSchedule,
    build_heads_up_message,
    build_opening_message,
    run_cafe_tick,
)
from app.websockets.room_manager import RoomParticipantEntry, focus_room_manager
from tests.conftest import create_user_helper

SCHEDULE = CafeSchedule.parse("18:00", 60, 15)
DAY = dt.date(2026, 12, 2)


def at(hh: int, mm: int = 0, ss: int = 0, day: dt.date = DAY) -> dt.datetime:
    return dt.datetime.combine(day, dt.time(hh, mm, ss))


def _db():
    gen = app.dependency_overrides[get_db]()
    return gen, next(gen)


class Recorder:
    """Stands in for FCM: records every push and accepts all tokens."""

    def __init__(self):
        self.calls: list[tuple[list[str], dict, int]] = []

    def __call__(self, tokens, data, ttl_seconds):
        self.calls.append((list(tokens), dict(data), ttl_seconds))
        return PushOutcome(accepted=len(tokens))

    def of_type(self, kind):
        return [c for c in self.calls if c[1]["type"] == f"cafe_{kind}"]


@pytest.fixture
def room():
    focus_room_manager.clear()
    yield focus_room_manager
    focus_room_manager.clear()


def put_in_room(user_id: str, suffix: str = "s1", name: str = "Cozy Doubler"):
    key = f"{user_id}:{suffix}"
    focus_room_manager.active_participants[key] = RoomParticipantEntry(
        user_id=user_id, presence_key=key, websocket=None, presence_data={"id": key, "name": name}, blocked_ids=set()
    )


def user_with_token(client, email, token, push_enabled=True, app_version=LONG_TABLE_MIN_APP_VERSION):
    """A signed-in phone; app_version=None is an app from before 2.1.0, which doesn't send one."""
    user = create_user_helper(client, email, name=email.split("@")[0])
    body = {"fcm_token": token} if app_version is None else {"fcm_token": token, "app_version": app_version}
    assert client.post("/api/profile/fcm-token", headers=user["headers"], json=body).status_code == 200
    if not push_enabled:
        resp = client.patch("/api/profile/notification-preferences", headers=user["headers"],
                            json={"cafe_reminders": False})
        assert resp.status_code == 200
    return user


# ── Schedule maths ───────────────────────────────────────────────────────────

def test_next_and_current_hour_on_an_ordinary_day():
    assert SCHEDULE.current_hour(at(12)) is None
    nxt = SCHEDULE.next_hour(at(12))
    assert (nxt.starts_at, nxt.ends_at) == (at(18), at(19))

    current = SCHEDULE.current_hour(at(18, 30))
    assert current is not None and current.starts_at == at(18)
    # While open, "next" is tomorrow's hour and seats refer to the open one.
    assert SCHEDULE.next_hour(at(18, 30)).starts_at == at(18, day=DAY + dt.timedelta(days=1))
    assert SCHEDULE.seat_hour(at(18, 30)).starts_at == at(18)


def test_hour_boundaries_are_start_inclusive_end_exclusive():
    assert SCHEDULE.current_hour(at(18)).starts_at == at(18)
    assert SCHEDULE.current_hour(at(17, 59, 59)) is None
    assert SCHEDULE.current_hour(at(19)) is None
    assert SCHEDULE.next_hour(at(19)).starts_at == at(18, day=DAY + dt.timedelta(days=1))


def test_hour_that_crosses_midnight():
    late = CafeSchedule.parse("23:30", 60, 15)
    current = late.current_hour(at(0, 15))
    assert current is not None
    assert current.starts_at == at(23, 30, day=DAY - dt.timedelta(days=1))
    assert current.ends_at == at(0, 30)
    assert late.next_hour(at(0, 15)).starts_at == at(23, 30)


def test_several_hours_are_sorted_and_used_in_order():
    multi = CafeSchedule.parse(" 18:00,07:30 ", 60, 15)
    assert multi.times == ((7, 30), (18, 0))
    assert multi.next_hour(at(3)).starts_at == at(7, 30)
    assert multi.next_hour(at(8)).starts_at == at(18)
    assert multi.next_hour(at(20)).starts_at == at(7, 30, day=DAY + dt.timedelta(days=1))


def test_timezone_aware_now_is_treated_as_utc():
    istanbul = dt.timezone(dt.timedelta(hours=3))
    aware = dt.datetime(2026, 12, 2, 21, 30, tzinfo=istanbul)  # 18:30 UTC
    assert SCHEDULE.current_hour(aware).starts_at == at(18)


@pytest.mark.parametrize("raw, minutes, heads_up", [
    ("", 60, 15),
    ("25:00", 60, 15),
    ("18:60", 60, 15),
    ("1800", 60, 15),
    ("18:0", 60, 15),
    ("18:00,18:00", 60, 15),
    ("18:00,18:30", 60, 15),   # overlapping hours
    ("23:30,00:00", 60, 15),   # overlap across midnight
    ("18:00", 0, 15),
    ("18:00", 60, 0),
    ("18:00", 60, 999),
])
def test_invalid_configuration_is_rejected(raw, minutes, heads_up):
    with pytest.raises(ValueError):
        CafeSchedule.parse(raw, minutes, heads_up)


def test_bad_configuration_blocks_startup(monkeypatch):
    monkeypatch.setattr(settings, "CAFE_HOURS_UTC", "tea time")
    with pytest.raises(RuntimeError, match="CAFE_HOURS_UTC"):
        with TestClient(app):
            pass


# ── When pushes are due ──────────────────────────────────────────────────────

@pytest.mark.parametrize("now, expected", [
    (at(17, 44, 59), []),
    (at(17, 45), [HEADS_UP]),
    (at(17, 59, 59), [HEADS_UP]),
    (at(18), [OPENING]),
    (at(18, 9, 59), [OPENING]),
    (at(18, 10), []),           # too late for "it's open" pings
    (at(18, 40), []),
])
def test_due_pushes_windows(now, expected):
    assert [kind for kind, _ in SCHEDULE.due_pushes(now)] == expected


def test_message_wording():
    # [CAFE-08]: the event is "Shared focus hour"; copy never claims everyone takes part.
    assert build_heads_up_message(15) == ("Shared focus hour starts in 15 minutes", "Anyone can drop in.")
    assert build_opening_message() == ("Shared focus hour has started", "Drop in when you're ready.")


def test_message_wording_names_the_leaf_multiplier_and_never_a_head_count():
    assert build_heads_up_message(15, multiplier=3)[1] == "3× Leaves for every focus minute during the hour."
    # The app says "until 22:00" in the phone's time zone; the server's fallback names no clock time.
    assert build_opening_message(multiplier=3)[1] == (
        "Drop in when you're ready. 3× Leaves for every focus minute during the hour."
    )
    for title, body in (build_heads_up_message(15, 3), build_opening_message(3)):
        assert "Long Table" not in title + body
        assert "chair" not in body


# ── Scheduler: who gets what, and never twice ───────────────────────────────

def test_heads_up_goes_to_opted_in_users_not_in_room(client, room):
    alice = user_with_token(client, "alice@cozy.com", "tok-alice")
    user_with_token(client, "bob@cozy.com", "tok-bob", push_enabled=False)
    carol = user_with_token(client, "carol@cozy.com", "tok-carol")
    create_user_helper(client, "dave@cozy.com")  # no device token
    put_in_room(carol["profile"]["id"])

    gen, db = _db()
    try:
        # Alice saved a seat; the count shows up in the heads-up.
        db.add(CafeSeat(user_id=alice["profile"]["id"], hour_start=at(18), created_at=at(12)))
        db.commit()
        send = Recorder()
        sent = run_cafe_tick(db, at(17, 46), {carol["profile"]["id"]}, send=send, schedule=SCHEDULE)
    finally:
        gen.close()

    assert sent == [(HEADS_UP, 1)]
    tokens, data, ttl = send.calls[0]
    assert tokens == ["tok-alice"]
    assert data["type"] == "cafe_heads_up"
    assert data["title"] == "Shared focus hour starts in 15 minutes"
    assert data["body"] == "Anyone can drop in."
    assert data["hour_start"] == "2026-12-02T18:00:00Z"
    assert data["tag"] == "cafe-heads_up-2026-12-02T18:00:00Z"
    assert (data["minutes"], data["multiplier"]) == ("15", "1")
    # Head counts would mostly read "1 person": most people join after the push.
    assert "seats" not in data and "people" not in data
    assert all(isinstance(v, str) for v in data.values())
    # Undelivered heads-ups expire at opening (14 minutes from 17:46).
    assert ttl == 14 * 60


def test_opening_push_only_reaches_seat_holders(client, room):
    alice = user_with_token(client, "alice@cozy.com", "tok-alice")
    bob = user_with_token(client, "bob@cozy.com", "tok-bob")  # no seat
    carol = user_with_token(client, "carol@cozy.com", "tok-carol")  # seat, but already in the room
    dave = user_with_token(client, "dave@cozy.com", "tok-dave", push_enabled=False)  # seat, pushes off
    eve = user_with_token(client, "eve@cozy.com", "tok-eve")  # seat for tomorrow only

    gen, db = _db()
    try:
        for user, hour in ((alice, at(18)), (carol, at(18)), (dave, at(18)),
                           (eve, at(18, day=DAY + dt.timedelta(days=1)))):
            db.add(CafeSeat(user_id=user["profile"]["id"], hour_start=hour, created_at=at(12)))
        db.commit()
        send = Recorder()
        in_room = {carol["profile"]["id"], "someone-else"}
        sent = run_cafe_tick(db, at(18, 1), in_room, send=send, schedule=SCHEDULE)
    finally:
        gen.close()

    assert sent == [(OPENING, 1)]
    tokens, data, ttl = send.calls[0]
    assert tokens == ["tok-alice"]
    assert bob["profile"]["id"] not in tokens
    assert data["type"] == "cafe_opening"
    assert data["body"] == "Drop in when you're ready."
    assert data["multiplier"] == "1"
    # The phone words "until 22:00" in its own time zone from this.
    assert data["hour_end_ms"] == str(int(dt.datetime(2026, 12, 2, 19, tzinfo=dt.timezone.utc).timestamp() * 1000))
    assert "people" not in data and "seats" not in data
    assert ttl == 59 * 60  # expires when the hour ends


# ── Apps from before The Long Table never get its pushes ────────────────────

def test_long_table_pushes_skip_apps_that_predate_it(client, room):
    """2.0.0 shows any push as a plain notification, for a table it doesn't have: those phones are
    left out until they start 2.1.0 once. Both pushes, the heads-up and "your chair is ready"."""
    current = user_with_token(client, "current@cozy.com", "tok-current")
    newer = user_with_token(client, "newer@cozy.com", "tok-newer", app_version=LONG_TABLE_MIN_APP_VERSION + 3)
    old = user_with_token(client, "old@cozy.com", "tok-old", app_version=None)
    older = user_with_token(client, "older@cozy.com", "tok-older", app_version=LONG_TABLE_MIN_APP_VERSION - 1)

    gen, db = _db()
    try:
        for user in (current, newer, old, older):
            db.add(CafeSeat(user_id=user["profile"]["id"], hour_start=at(18), created_at=at(12)))
        db.commit()
        send = Recorder()
        run_cafe_tick(db, at(17, 46), set(), send=send, schedule=SCHEDULE)
        run_cafe_tick(db, at(18, 1), set(), send=send, schedule=SCHEDULE)
    finally:
        gen.close()

    assert [(data["type"], sorted(tokens)) for tokens, data, _ in send.calls] == [
        ("cafe_heads_up", ["tok-current", "tok-newer"]),
        ("cafe_opening", ["tok-current", "tok-newer"]),
    ]


def test_a_phone_gets_long_table_pushes_from_its_first_start_on_the_new_app(client, room):
    """The app sends its token on every signed-in start, so updating is enough."""
    user = user_with_token(client, "updater@cozy.com", "tok-phone", app_version=None)
    send = Recorder()
    gen, db = _db()
    try:
        run_cafe_tick(db, at(17, 46), set(), send=send, schedule=SCHEDULE)
        assert send.calls == []  # still on 2.0.0 (claimed with nobody to reach)

        body = {"fcm_token": "tok-phone", "app_version": LONG_TABLE_MIN_APP_VERSION}
        assert client.post("/api/profile/fcm-token", headers=user["headers"], json=body).status_code == 200
        run_cafe_tick(db, at(17, 46, day=DAY + dt.timedelta(days=1)), set(), send=send, schedule=SCHEDULE)
    finally:
        gen.close()
    assert [tokens for tokens, _, _ in send.calls] == [["tok-phone"]]


def test_token_update_keeps_the_version_of_the_app_that_sent_it(client):
    user = create_user_helper(client, "phone@cozy.com", name="phone")
    pid = user["profile"]["id"]

    def version_after(body):
        assert client.post("/api/profile/fcm-token", headers=user["headers"], json=body).status_code == 200
        gen, db = _db()
        try:
            return db.query(Profile).filter(Profile.id == pid).one().fcm_app_version
        finally:
            gen.close()

    assert version_after({"fcm_token": "tok", "app_version": 11}) == 11
    # The same token from an app that doesn't say its version (back on 2.0.0): no Long Table pushes.
    assert version_after({"fcm_token": "tok"}) is None
    assert version_after({"fcm_token": "tok", "app_version": 12}) == 12
    # No token, no version: a later token must say its own.
    assert version_after({"fcm_token": None, "app_version": 12}) is None
    for bad in (0, -1, "eleven", 2**40):
        resp = client.post("/api/profile/fcm-token", headers=user["headers"], json={"fcm_token": "tok", "app_version": bad})
        assert resp.status_code == 422, bad


def test_each_push_is_sent_once_however_often_the_tick_runs(client, room):
    user_with_token(client, "alice@cozy.com", "tok-alice")
    gen, db = _db()
    try:
        send = Recorder()
        profile = db.query(Profile).first()
        db.add(CafeSeat(user_id=profile.id, hour_start=at(18), created_at=at(12)))
        db.commit()
        # Every 30 seconds from 17:40 to 18:20, like the real scheduler.
        now = at(17, 40)
        while now <= at(18, 20):
            run_cafe_tick(db, now, set(), send=send, schedule=SCHEDULE)
            now += dt.timedelta(seconds=30)
        rows = db.query(CafePush).order_by(CafePush.kind).all()
    finally:
        gen.close()

    assert len(send.of_type(HEADS_UP)) == 1
    assert len(send.of_type(OPENING)) == 1
    assert [(r.kind, r.hour_start, r.recipients) for r in rows] == [
        (HEADS_UP, at(18), 1),
        (OPENING, at(18), 1),
    ]


def test_restart_does_not_resend(client, room):
    """A fresh process (new session, nothing in memory) must not repeat a push already claimed."""
    user_with_token(client, "alice@cozy.com", "tok-alice")
    send = Recorder()
    gen, db = _db()
    try:
        run_cafe_tick(db, at(17, 50), set(), send=send, schedule=SCHEDULE)
    finally:
        gen.close()
    gen, db = _db()
    try:
        run_cafe_tick(db, at(17, 51), set(), send=send, schedule=SCHEDULE)
    finally:
        gen.close()
    assert len(send.calls) == 1


def test_push_with_nobody_to_reach_is_still_claimed(client, room):
    send = Recorder()
    gen, db = _db()
    try:
        assert run_cafe_tick(db, at(17, 50), set(), send=send, schedule=SCHEDULE) == [(HEADS_UP, 0)]
        assert run_cafe_tick(db, at(17, 51), set(), send=send, schedule=SCHEDULE) == []
        assert db.query(CafePush).one().recipients == 0
    finally:
        gen.close()
    assert send.calls == []


def test_server_down_through_heads_up_sends_late_heads_up_then_opening(client, room):
    user_with_token(client, "alice@cozy.com", "tok-alice")
    send = Recorder()
    gen, db = _db()
    try:
        assert [k for k, _ in run_cafe_tick(db, at(17, 58), set(), send=send, schedule=SCHEDULE)] == [HEADS_UP]
        # Down again until well after opening: no stale "it's open" ping.
        assert run_cafe_tick(db, at(18, 30), set(), send=send, schedule=SCHEDULE) == []
    finally:
        gen.close()


def test_concurrent_workers_send_each_push_once(tmp_path):
    """Several workers ticking at the same moment against one database: one push in total."""
    engine = create_engine(f"sqlite:///{(tmp_path / 'cafe.db').as_posix()}",
                           connect_args={"check_same_thread": False, "timeout": 30})
    Base.metadata.create_all(engine)
    Session = sessionmaker(bind=engine)
    with Session() as db:
        from app.models.user import User
        db.add(User(id="u1", email="u1@cozy.test", hashed_password=None))
        db.flush()
        db.add(Profile(id="u1", display_name="U1", player_tag="U1XXXXXX", fcm_token="tok-u1",
                       fcm_app_version=LONG_TABLE_MIN_APP_VERSION))
        db.commit()

    send = Recorder()
    lock = threading.Lock()

    def locked_send(tokens, data, ttl):
        with lock:
            return send(tokens, data, ttl)

    workers = 8
    barrier = threading.Barrier(workers)
    errors: list[BaseException] = []

    def worker():
        try:
            with Session() as db:
                barrier.wait()
                run_cafe_tick(db, at(17, 50), set(), send=locked_send, schedule=SCHEDULE)
        except BaseException as exc:  # pragma: no cover - surfaced below
            errors.append(exc)

    threads = [threading.Thread(target=worker) for _ in range(workers)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    engine.dispose()

    assert errors == []
    assert len(send.calls) == 1


def test_old_seats_are_deleted_a_day_after_their_hour(client, room):
    create_user_helper(client, "alice@cozy.com")
    gen, db = _db()
    try:
        user = db.query(Profile).one()
        two_days_ago = at(18, day=DAY - dt.timedelta(days=2))
        yesterday = at(18, day=DAY - dt.timedelta(days=1))
        db.add(CafeSeat(user_id=user.id, hour_start=two_days_ago, created_at=two_days_ago))
        db.add(CafeSeat(user_id=user.id, hour_start=yesterday, created_at=yesterday))
        db.commit()
        run_cafe_tick(db, at(12), set(), send=Recorder(), schedule=SCHEDULE)
        assert [s.hour_start for s in db.query(CafeSeat).all()] == [yesterday]
    finally:
        gen.close()


# ── API ──────────────────────────────────────────────────────────────────────

@pytest.fixture
def frozen(monkeypatch):
    """Pins the API's clock; returns a setter."""
    current = {"now": at(12)}
    monkeypatch.setattr("app.routers.cafe.utcnow", lambda: current["now"])

    def set_now(value):
        current["now"] = value
    return set_now


def test_status_requires_sign_in(client):
    assert client.get("/api/cafe/status").status_code in (401, 403)


def test_status_before_opening(client, room, frozen):
    frozen(at(15, 45))
    alice = create_user_helper(client, "alice@cozy.com")
    put_in_room("someone", "a")
    put_in_room("someone", "b")  # same person on two devices counts once
    put_in_room("another")

    body = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert body["server_time_ms"] == int(dt.datetime(2026, 12, 2, 15, 45, tzinfo=dt.timezone.utc).timestamp() * 1000)
    assert body["is_open"] is False
    assert body["current"] is None
    assert body["next"]["starts_at"] == "2026-12-02T18:00:00Z"
    assert body["next"]["ends_at"] == "2026-12-02T19:00:00Z"
    assert body["next"]["ends_at_ms"] - body["next"]["starts_at_ms"] == 60 * 60 * 1000
    assert body["heads_up_minutes"] == 15
    assert body["people_in_room"] == 2
    assert body["seat_hour"]["starts_at"] == "2026-12-02T18:00:00Z"
    assert body["seats_saved"] == 0
    assert body["my_seat"] is False
    # Preferences live in /api/profile/notification-preferences, not in the café status.
    assert "push_enabled" not in body


def test_status_while_open(client, room, frozen):
    frozen(at(18, 20))
    alice = create_user_helper(client, "alice@cozy.com")
    body = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert body["is_open"] is True
    assert body["current"]["starts_at"] == "2026-12-02T18:00:00Z"
    assert body["next"]["starts_at"] == "2026-12-03T18:00:00Z"
    assert body["seat_hour"]["starts_at"] == "2026-12-02T18:00:00Z"


def test_save_and_cancel_seat_is_idempotent_and_counts_only(client, room, frozen):
    frozen(at(12))
    alice = create_user_helper(client, "alice@cozy.com")
    bob = create_user_helper(client, "bob@cozy.com")

    first = client.post("/api/cafe/seat", headers=alice["headers"]).json()
    again = client.post("/api/cafe/seat", headers=alice["headers"]).json()
    assert (first["my_seat"], first["seats_saved"]) == (True, 1)
    assert (again["my_seat"], again["seats_saved"]) == (True, 1)

    bob_view = client.post("/api/cafe/seat", headers=bob["headers"]).json()
    assert (bob_view["my_seat"], bob_view["seats_saved"]) == (True, 2)
    # Nothing in the response identifies who saved a seat.
    assert "alice" not in str(bob_view).lower()

    cancelled = client.delete("/api/cafe/seat", headers=alice["headers"]).json()
    assert (cancelled["my_seat"], cancelled["seats_saved"]) == (False, 1)
    cancelled_again = client.delete("/api/cafe/seat", headers=alice["headers"])
    assert cancelled_again.status_code == 200
    assert cancelled_again.json()["seats_saved"] == 1


def test_seat_rolls_over_to_the_next_hour(client, room, frozen):
    frozen(at(12))
    alice = create_user_helper(client, "alice@cozy.com")
    client.post("/api/cafe/seat", headers=alice["headers"])

    frozen(at(19, 5))  # today's hour is over; seats now refer to tomorrow
    body = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert body["seat_hour"]["starts_at"] == "2026-12-03T18:00:00Z"
    assert (body["my_seat"], body["seats_saved"]) == (False, 0)


def test_deleting_account_removes_seats(client, room, frozen):
    alice = create_user_helper(client, "alice@cozy.com")
    client.post("/api/cafe/seat", headers=alice["headers"])
    assert client.delete("/api/auth/account", headers=alice["headers"]).status_code == 200
    gen, db = _db()
    try:
        assert db.query(CafeSeat).count() == 0
    finally:
        gen.close()


# ── Friend pushes are never muted by café hour ───────────────────────────────

def _make_friends(client, a, b):
    client.post("/api/friends/request", headers=a["headers"], json={"player_tag": b["profile"]["player_tag"]})
    resp = client.post("/api/friends/request", headers=b["headers"], json={"player_tag": a["profile"]["player_tag"]})
    assert resp.status_code == 200


def _friend_push_tokens(client, monkeypatch, starter, hours_utc):
    monkeypatch.setattr(settings, "CAFE_HOURS_UTC", hours_utc)
    pushed: list[list[str]] = []
    monkeypatch.setattr("app.routers.sessions.send_friend_focus_notification",
                        lambda name, tokens: pushed.append(sorted(tokens)))
    assert client.post("/api/sessions/start", headers=starter["headers"]).status_code == 200
    return pushed


def _hhmm(delta: dt.timedelta) -> str:
    t = dt.datetime.utcnow() + delta
    return f"{t.hour:02d}:{t.minute:02d}"


@pytest.mark.parametrize("starts_in", [
    dt.timedelta(minutes=5),     # between the heads-up and the start
    dt.timedelta(minutes=-3),    # café hour just started
    dt.timedelta(hours=6),       # nowhere near café hour
])
def test_friend_push_reaches_every_friend_whatever_the_cafe_hour(client, monkeypatch, room, starts_in):
    starter = create_user_helper(client, "starter@cozy.com")
    cafe_fan = user_with_token(client, "fan@cozy.com", "tok-fan")
    no_cafe = user_with_token(client, "nocafe@cozy.com", "tok-nocafe", push_enabled=False)
    _make_friends(client, starter, cafe_fan)
    _make_friends(client, starter, no_cafe)

    pushed = _friend_push_tokens(client, monkeypatch, starter, _hhmm(starts_in))
    assert pushed == [["tok-fan", "tok-nocafe"]]


# ── Dead push tokens ─────────────────────────────────────────────────────────

class _Answer:
    """Stands in for one FCM SendResponse."""

    def __init__(self, exception=None):
        self.success = exception is None
        self.exception = exception


def test_only_gone_tokens_are_marked_dead():
    from firebase_admin import messaging
    from app.services.notification import classify_failures

    tokens = ["ok", "gone", "other-project", "bad-payload", "quota"]
    answers = [
        _Answer(),
        _Answer(messaging.UnregisteredError("NotRegistered")),
        _Answer(messaging.SenderIdMismatchError("mismatch")),
        _Answer(messaging.exceptions.InvalidArgumentError("bad")),
        _Answer(messaging.QuotaExceededError("slow down")),
    ]
    dead, reasons = classify_failures(tokens, answers)
    assert dead == ["gone", "other-project"]
    # A payload or quota problem is ours, not the phone's: those tokens are kept.
    assert reasons["UnregisteredError"] == 1 and reasons["InvalidArgumentError"] == 1
    assert sum(reasons.values()) == 4


def test_seat_ping_to_a_dead_token_forgets_it_and_still_counts_the_rest(client, room):
    alive = user_with_token(client, "alive@cozy.com", "tok-alive")
    gone = user_with_token(client, "gone@cozy.com", "tok-gone")

    def send(tokens, data, ttl):
        return PushOutcome(accepted=len([t for t in tokens if t != "tok-gone"]), unregistered=["tok-gone"])

    gen, db = _db()
    try:
        for u in (alive, gone):
            db.add(CafeSeat(user_id=u["profile"]["id"], hour_start=at(18), created_at=at(12)))
        db.commit()
        assert run_cafe_tick(db, at(18, 1), set(), send=send, schedule=SCHEDULE) == [(OPENING, 1)]
        tokens = {p.id: p.fcm_token for p in db.query(Profile).all()}
        assert tokens[alive["profile"]["id"]] == "tok-alive"
        # Forgotten, so it stops failing; the app sends its current token on its next start.
        assert tokens[gone["profile"]["id"]] is None
        row = db.query(CafePush).filter(CafePush.kind == OPENING).one()
        assert row.recipients == 1
    finally:
        gen.close()

    # The app comes back with a fresh token and is reachable again.
    assert client.post("/api/profile/fcm-token", headers=gone["headers"], json={"fcm_token": "tok-new"}).status_code == 200
    gen, db = _db()
    try:
        assert db.query(Profile).filter(Profile.id == gone["profile"]["id"]).one().fcm_token == "tok-new"
    finally:
        gen.close()


def test_forgetting_never_touches_other_accounts(client):
    from app.services.notification import forget_unregistered_tokens

    a = user_with_token(client, "a@cozy.com", "tok-a")
    user_with_token(client, "b@cozy.com", "tok-b")
    gen, db = _db()
    try:
        assert forget_unregistered_tokens(db, []) == 0
        assert forget_unregistered_tokens(db, ["tok-a", "tok-unknown"]) == 1
        left = {p.fcm_token for p in db.query(Profile).all()}
        assert left == {None, "tok-b"}
        assert db.query(Profile).filter(Profile.id == a["profile"]["id"]).one().fcm_token is None
    finally:
        gen.close()


# ── Faces during the hour ([CAFE-08]) ──────────────────────────────────────

def test_faces_show_up_to_four_initials_only_while_the_hour_is_on(client, room, frozen):
    alice = create_user_helper(client, "alice@cozy.com")
    put_in_room("u1", "a", "Ada Lovelace")
    put_in_room("u1", "b", "Ada Lovelace")  # same person on two devices shows once
    put_in_room("u2", name="grace")
    put_in_room("u3", name="  Alan   Mathison Turing ")
    put_in_room("u4", name="")
    put_in_room("u5", name="Barbara Liskov")
    put_in_room(alice["profile"]["id"], name="Alice")  # never shown to herself

    frozen(at(15, 45))
    before = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert before["faces"] == []

    frozen(at(18, 20))
    body = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert body["people_in_room"] == 6
    assert [f["initials"] for f in body["faces"]] == ["AL", "G", "AM", "?"]
    for face in body["faces"]:
        # Initials and a small colour seed only: no names, ids or anything else.
        assert set(face) == {"initials", "color_seed"}
        assert 0 <= face["color_seed"] < 8
    text = str(body["faces"])
    assert "Ada" not in text and "u1" not in text
    # The same person keeps the same colour from one refresh to the next.
    assert client.get("/api/cafe/status", headers=alice["headers"]).json()["faces"] == body["faces"]


def test_faces_never_include_people_blocked_either_way(client, room, frozen):
    frozen(at(18, 20))
    alice = create_user_helper(client, "alice@cozy.com", name="Alice")
    bob = create_user_helper(client, "bob@cozy.com", name="Bob Blocked")
    carol = create_user_helper(client, "carol@cozy.com", name="Carol Blocker")
    dave = create_user_helper(client, "dave@cozy.com", name="Dave")
    # Alice blocks Bob; Carol blocks Alice. Both blocks are older than their room visits, so only
    # the database knows them.
    assert client.post("/api/safety/block", headers=alice["headers"],
                       json={"target_id": bob["profile"]["id"]}).status_code == 200
    assert client.post("/api/safety/block", headers=carol["headers"],
                       json={"target_id": alice["profile"]["id"]}).status_code == 200
    for user in (bob, carol, dave):
        put_in_room(user["profile"]["id"], name=user["profile"]["display_name"])

    alice_view = client.get("/api/cafe/status", headers=alice["headers"]).json()
    assert [f["initials"] for f in alice_view["faces"]] == ["D"]
    # The count stays a plain count of people in the room.
    assert alice_view["people_in_room"] == 3

    # Dave blocked nobody and sees both of the others.
    dave_view = client.get("/api/cafe/status", headers=dave["headers"]).json()
    assert [f["initials"] for f in dave_view["faces"]] == ["BB", "CB"]


def test_faces_respect_a_block_made_while_sitting_in_the_room(client, room, frozen):
    """The room's own block sets count too, before the database is read again."""
    frozen(at(18, 20))
    alice = create_user_helper(client, "alice@cozy.com")
    put_in_room("u-erin", name="Erin")
    focus_room_manager.active_participants["u-erin:s1"].blocked_ids.add(alice["profile"]["id"])
    assert client.get("/api/cafe/status", headers=alice["headers"]).json()["faces"] == []
