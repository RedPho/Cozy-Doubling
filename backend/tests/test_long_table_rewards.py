"""[CAFE-06] 3× Leaves at The Long Table and [CAFE-07] its loyalty stamp card."""
import datetime as dt
import threading

import pytest
from sqlalchemy import create_engine, inspect, text
from sqlalchemy.orm import sessionmaker

from app.config import settings
from app.database import Base, ensure_schema_migrations, get_db
from app.main import app
from app.models.cafe import CafeStamp
from app.models.profile import Profile
from app.models.session import FocusSession
from app.models.shop import UserInventory
from app.models.user import User
from app.seed import LONG_TABLE_THEME_ID, sync_catalog
from app.services import long_table
from app.services.cafe_hours import CafeSchedule, LongTableRules
from app.services.long_table import (
    CARD_REWARD_LEAVES,
    CARD_REWARD_THEME,
    cafe_bonus_minutes,
    grant_stamps,
    stamps_on_card,
)
from app.services.session_lifecycle import finalize_session, record_ws_connect
from tests.conftest import create_user_helper

SCHEDULE = CafeSchedule.parse("18:00", 60, 15)
RULES = LongTableRules.parse(leaf_multiplier=3, stamp_minutes=15, stamps_per_card=10, card_leaves=500,
                             hour_minutes=60)
DAY = dt.date(2026, 12, 2)


def at(hh: int, mm: int = 0, day: dt.date = DAY) -> dt.datetime:
    return dt.datetime.combine(day, dt.time(hh, mm))


@pytest.fixture
def long_table_on(monkeypatch):
    """Production rules, with the table at 18:00 UTC for an hour."""
    for name, value in (("CAFE_HOURS_UTC", "18:00"), ("CAFE_HOUR_MINUTES", 60), ("CAFE_LEAF_MULTIPLIER", 3),
                        ("CAFE_STAMP_MINUTES", 15), ("CAFE_STAMPS_PER_CARD", 10), ("CAFE_CARD_LEAVES", 500)):
        monkeypatch.setattr(settings, name, value)


def _db():
    gen = app.dependency_overrides[get_db]()
    return gen, next(gen)


def focus(db, user_id: str, start: dt.datetime, end: dt.datetime, tasks: int = 0) -> FocusSession:
    """A session connected to the room the whole time from `start` to `end`, then finished."""
    session = FocusSession(user_id=user_id, start_time=start, last_seen_at=start, last_activity_at=start)
    db.add(session)
    db.commit()
    assert record_ws_connect(db, user_id, session.id, now=start) == "ok"
    return finalize_session(db, session, tasks_completed=tasks, last_task_text="Thesis", now=end)


def leaves_of(db, user_id: str) -> int:
    db.expire_all()
    return db.query(Profile).filter(Profile.id == user_id).one().leaves


# ── How many minutes were at the table ───────────────────────────────────────

@pytest.mark.parametrize("start, end, verified_minutes, expected", [
    (at(18, 10), at(18, 40), 30, 30),       # all inside
    (at(17, 30), at(18, 30), 60, 30),       # half inside
    (at(18, 45), at(19, 15), 30, 15),       # runs past closing
    (at(16, 0), at(17, 59), 119, 0),        # before
    (at(19, 0), at(20, 0), 60, 0),          # closing time is exclusive
    (at(17, 0), at(20, 0), 180, 60),        # spans the whole hour
    (at(18, 0), at(19, 0), 30, 30),         # offline half the hour: only verified minutes count
    (at(18, 0), at(18, 0), 0, 0),           # empty
])
def test_minutes_at_the_table(start, end, verified_minutes, expected):
    assert cafe_bonus_minutes(SCHEDULE, start, end, verified_minutes) == expected


def test_across_midnight_and_two_hours():
    late = CafeSchedule.parse("23:30,12:00", 60, 15)
    # 23:00 → 00:45: the 23:30 hour, half of it after midnight.
    assert cafe_bonus_minutes(late, at(23, 0), at(0, 45, day=DAY + dt.timedelta(days=1)), 105) == 60
    # 11:30 → 00:00 at full attention: the noon hour and the first half of the 23:30 one.
    assert cafe_bonus_minutes(late, at(11, 30), at(0, 0, day=DAY + dt.timedelta(days=1)), 750) == 90


def test_minutes_at_the_table_never_exceed_verified_minutes():
    # A rounding gap where the verified minutes exceed wall time must not pay extra.
    assert cafe_bonus_minutes(SCHEDULE, at(18, 0), at(18, 20), 25) == 20


# ── 3× Leaves on the finished session ────────────────────────────────────────

def test_focus_at_the_table_earns_three_leaves_a_minute(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        before = leaves_of(db, uid)
        done = focus(db, uid, at(17, 30), at(18, 30), tasks=2)
        # 60 minutes × 1 + 2 tasks × 3, plus 30 minutes at the table × (3 − 1).
        assert done.duration_minutes == 60
        assert done.cafe_bonus_leaves == 60
        assert done.earned_leaves == 60 + 6 + 60
        assert leaves_of(db, uid) == before + 126
    finally:
        gen.close()


def test_away_from_the_table_nothing_changes(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    gen, db = _db()
    try:
        done = focus(db, alice["profile"]["id"], at(10), at(11))
        assert (done.cafe_bonus_leaves, done.earned_leaves, done.cafe_stamps_earned) == (0, 60, 0)
    finally:
        gen.close()


def test_multiplier_comes_from_config(client, long_table_on, monkeypatch):
    monkeypatch.setattr(settings, "CAFE_LEAF_MULTIPLIER", 1)
    alice = create_user_helper(client, "alice@cozy.com")
    gen, db = _db()
    try:
        done = focus(db, alice["profile"]["id"], at(18, 0), at(18, 30))
        assert (done.cafe_bonus_leaves, done.earned_leaves) == (0, 30)
    finally:
        gen.close()


def test_twelve_hour_cap_also_caps_the_bonus(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    gen, db = _db()
    try:
        # 14 h wall time, capped to 720 verified minutes, spread evenly: the hour gets 720/840 of it.
        done = focus(db, alice["profile"]["id"], at(8), at(22))
        assert done.duration_minutes == 720
        assert done.cafe_bonus_leaves == 2 * int(60 * 720 / 840)
    finally:
        gen.close()


def test_abandoned_session_without_verified_time_earns_no_bonus(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        session = FocusSession(user_id=uid, start_time=at(18, 0), last_seen_at=at(18, 0))
        db.add(session)
        db.commit()
        done = finalize_session(db, session, 0, "", now=at(18, 50), forced_end_reason="abandoned_disconnect")
        assert (done.cafe_bonus_leaves, done.earned_leaves, done.cafe_stamps_earned) == (0, 0, 0)
    finally:
        gen.close()


# ── Stamps ───────────────────────────────────────────────────────────────────

def test_fifteen_minutes_at_the_table_earns_a_stamp_fewer_does_not(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    bob = create_user_helper(client, "bob@cozy.com")
    gen, db = _db()
    try:
        assert focus(db, alice["profile"]["id"], at(18, 0), at(18, 14)).cafe_stamps_earned == 0
        assert focus(db, bob["profile"]["id"], at(18, 0), at(18, 15)).cafe_stamps_earned == 1
        assert long_table.total_stamps(db, alice["profile"]["id"]) == 0
        assert long_table.total_stamps(db, bob["profile"]["id"]) == 1
    finally:
        gen.close()


def test_two_sessions_in_one_hour_give_one_stamp(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        assert focus(db, uid, at(18, 0), at(18, 20)).cafe_stamps_earned == 1
        second = focus(db, uid, at(18, 25), at(18, 50))
        assert second.cafe_stamps_earned == 0
        assert second.cafe_bonus_leaves == 50  # the Leaves still count, only the stamp is once per hour
        assert long_table.total_stamps(db, uid) == 1
    finally:
        gen.close()


def test_first_full_card_unlocks_the_theme_once_later_cards_give_leaves(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        rewards = []
        for i in range(25):
            day = DAY + dt.timedelta(days=i)
            rewards.append(focus(db, uid, at(18, 0, day), at(18, 20, day)).cafe_card_reward)
        assert [i + 1 for i, r in enumerate(rewards) if r] == [10, 20]
        assert rewards[9] == CARD_REWARD_THEME
        assert rewards[19] == CARD_REWARD_LEAVES
        owned = db.query(UserInventory).filter(
            (UserInventory.user_id == uid) & (UserInventory.item_id == LONG_TABLE_THEME_ID)).count()
        assert owned == 1
        # 25 sessions × (20 + 40 bonus) Leaves, plus one card's 500.
        assert leaves_of(db, uid) == 25 * 60 + 500
        assert stamps_on_card(long_table.total_stamps(db, uid), 10) == 5
    finally:
        gen.close()


def test_eight_racing_finalizes_in_one_hour_give_one_stamp(tmp_path):
    """Two devices, two workers, the sweeper: however sessions in one hour race, one stamp."""
    engine = create_engine(f"sqlite:///{(tmp_path / 'stamps.db').as_posix()}",
                           connect_args={"check_same_thread": False, "timeout": 30})
    Base.metadata.create_all(engine)
    Session = sessionmaker(bind=engine)
    workers = 8
    with Session() as db:
        sync_catalog(db)
        db.add(User(id="u1", email="u1@cozy.test", hashed_password=None))
        db.flush()
        db.add(Profile(id="u1", display_name="U1", player_tag="U1XXXXXX"))
        for i in range(workers):
            db.add(FocusSession(id=f"s{i}", user_id="u1", start_time=at(18, 0), end_time=at(18, 30),
                                duration_minutes=30, is_processed=True))
        db.commit()

    barrier = threading.Barrier(workers)
    results: list[int] = []
    errors: list[BaseException] = []

    def worker(i: int):
        try:
            with Session() as db:
                session = db.get(FocusSession, f"s{i}")
                barrier.wait()
                results.append(grant_stamps(db, session, at(18, 30), SCHEDULE, RULES).stamps_earned)
        except BaseException as exc:  # pragma: no cover - surfaced below
            errors.append(exc)

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(workers)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    with Session() as db:
        stamps = db.query(CafeStamp).count()
    engine.dispose()

    assert errors == []
    assert sorted(results) == [0] * (workers - 1) + [1]
    assert stamps == 1


def test_deleting_the_account_removes_stamps(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        focus(db, uid, at(18, 0), at(18, 30))
    finally:
        gen.close()
    assert client.delete("/api/auth/account", headers=alice["headers"]).status_code == 200
    gen, db = _db()
    try:
        assert db.query(CafeStamp).count() == 0
    finally:
        gen.close()


# ── The Long Table theme: earned, never sold ────────────────────────────────

def test_reward_theme_is_hidden_and_cannot_be_bought(client):
    alice = create_user_helper(client, "alice@cozy.com")
    ids = {item["id"] for item in client.get("/api/shop/items", headers=alice["headers"]).json()}
    assert LONG_TABLE_THEME_ID not in ids
    resp = client.post("/api/shop/buy", headers=alice["headers"], json={"item_id": LONG_TABLE_THEME_ID})
    assert resp.status_code == 403
    assert client.post("/api/inventory/equip", headers=alice["headers"],
                       json={"theme_id": LONG_TABLE_THEME_ID}).status_code == 400


def test_earned_reward_theme_is_listed_as_owned_and_can_be_used(client, long_table_on, monkeypatch):
    monkeypatch.setattr(settings, "CAFE_STAMPS_PER_CARD", 1)
    alice = create_user_helper(client, "alice@cozy.com")
    gen, db = _db()
    try:
        assert focus(db, alice["profile"]["id"], at(18, 0), at(18, 30)).cafe_card_reward == CARD_REWARD_THEME
    finally:
        gen.close()
    items = {item["id"]: item for item in client.get("/api/shop/items", headers=alice["headers"]).json()}
    assert items[LONG_TABLE_THEME_ID]["is_owned"] is True
    assert items[LONG_TABLE_THEME_ID]["palette"]["primary"] == "#8B5A2B"
    assert client.post("/api/inventory/equip", headers=alice["headers"],
                       json={"theme_id": LONG_TABLE_THEME_ID}).status_code == 200


# ── API: finish response and status ─────────────────────────────────────────

def _table_open_now(monkeypatch) -> dt.datetime:
    """Sets the table to have opened 30 minutes ago (the finish endpoint uses the real clock)."""
    now = dt.datetime.utcnow()
    opened = now - dt.timedelta(minutes=30)
    monkeypatch.setattr(settings, "CAFE_HOURS_UTC", opened.strftime("%H:%M"))
    return now


def test_finish_response_reports_bonus_and_stamp(client, long_table_on, monkeypatch):
    now = _table_open_now(monkeypatch)
    alice = create_user_helper(client, "alice@cozy.com")
    sid = client.post("/api/sessions/start", headers=alice["headers"]).json()["session_id"]
    gen, db = _db()
    try:
        session = db.get(FocusSession, sid)
        session.start_time = now - dt.timedelta(minutes=20)
        db.commit()
        record_ws_connect(db, alice["profile"]["id"], sid, now=session.start_time)
    finally:
        gen.close()

    body = client.post(f"/api/sessions/{sid}/finish", headers=alice["headers"],
                       json={"tasks_completed": 0, "last_task_text": "Thesis"}).json()
    assert body["duration_minutes"] in (20, 21)
    assert body["cafe_bonus_leaves"] == 2 * body["duration_minutes"]
    assert body["earned_leaves"] == 3 * body["duration_minutes"]
    assert body["stamp_earned"] is True
    assert (body["stamps_on_card"], body["stamps_per_card"]) == (1, 10)
    assert (body["card_reward"], body["card_reward_leaves"]) == (None, 0)
    # The summary screen reads the same numbers back.
    again = client.get(f"/api/sessions/{sid}", headers=alice["headers"]).json()
    assert {k: again[k] for k in ("cafe_bonus_leaves", "stamp_earned", "stamps_on_card", "stamps_per_card")} == {
        k: body[k] for k in ("cafe_bonus_leaves", "stamp_earned", "stamps_on_card", "stamps_per_card")}


def test_an_open_session_has_no_card_numbers(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    sid = client.post("/api/sessions/start", headers=alice["headers"]).json()["session_id"]
    body = client.get(f"/api/sessions/{sid}", headers=alice["headers"]).json()
    assert (body["stamps_on_card"], body["stamp_earned"], body["cafe_bonus_leaves"]) == (None, False, 0)


def test_finish_response_shows_a_completed_card_as_full(client, long_table_on, monkeypatch):
    now = _table_open_now(monkeypatch)
    monkeypatch.setattr(settings, "CAFE_STAMPS_PER_CARD", 1)
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        db.add(UserInventory(user_id=uid, item_id=LONG_TABLE_THEME_ID))  # theme already earned
        db.commit()
    finally:
        gen.close()
    sid = client.post("/api/sessions/start", headers=alice["headers"]).json()["session_id"]
    gen, db = _db()
    try:
        session = db.get(FocusSession, sid)
        session.start_time = now - dt.timedelta(minutes=20)
        db.commit()
        record_ws_connect(db, uid, sid, now=session.start_time)
    finally:
        gen.close()

    body = client.post(f"/api/sessions/{sid}/finish", headers=alice["headers"],
                       json={"tasks_completed": 0, "last_task_text": ""}).json()
    assert (body["card_reward"], body["card_reward_leaves"]) == ("leaves", 500)
    assert (body["stamps_on_card"], body["stamps_per_card"]) == (1, 1)


def test_status_shows_the_theme_ahead_of_time_then_leaves_once_it_is_earned(client, long_table_on, monkeypatch):
    monkeypatch.setattr(settings, "CAFE_STAMPS_PER_CARD", 2)
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]

    def status():
        return client.get("/api/cafe/status", headers=alice["headers"]).json()

    fresh = status()
    # A new person sees what they are collecting for before their first stamp.
    assert (fresh["next_card_reward"], fresh["card_leaves"]) == ("theme", 500)
    assert fresh["reward_theme_palette"]["primary"] == "#8B5A2B"
    assert fresh["reward_theme_palette"]["background"] == "#FAF3E8"

    gen, db = _db()
    try:
        focus(db, uid, at(18, 0), at(18, 30))
        assert status()["next_card_reward"] == "theme"  # half-way: still the theme
        assert focus(db, uid, at(18, 0, DAY + dt.timedelta(days=1)),
                     at(18, 30, DAY + dt.timedelta(days=1))).cafe_card_reward == CARD_REWARD_THEME
    finally:
        gen.close()

    after = status()
    assert (after["next_card_reward"], after["reward_theme_palette"]) == ("leaves", None)


def test_the_promise_and_the_reward_follow_one_rule(client, long_table_on):
    """Whatever the card shows ahead of time is what filling it gives."""
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        assert long_table.next_card_reward(db, uid, 0) == CARD_REWARD_THEME
        assert long_table.next_card_reward(db, uid, 1) == CARD_REWARD_LEAVES
        db.add(UserInventory(user_id=uid, item_id=LONG_TABLE_THEME_ID))
        db.commit()
        assert long_table.next_card_reward(db, uid, 0) == CARD_REWARD_LEAVES
    finally:
        gen.close()


def test_status_reports_the_callers_card_only(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    bob = create_user_helper(client, "bob@cozy.com")
    gen, db = _db()
    try:
        for i in range(3):
            day = DAY + dt.timedelta(days=i)
            focus(db, alice["profile"]["id"], at(18, 0, day), at(18, 30, day))
    finally:
        gen.close()
    mine = client.get("/api/cafe/status", headers=alice["headers"]).json()
    theirs = client.get("/api/cafe/status", headers=bob["headers"]).json()
    assert (mine["leaf_multiplier"], mine["stamp_minutes"], mine["stamps_on_card"], mine["stamps_per_card"]) == (
        3, 15, 3, 10)
    assert theirs["stamps_on_card"] == 0


# ── Configuration and migration ─────────────────────────────────────────────

@pytest.mark.parametrize("kwargs", [
    dict(leaf_multiplier=0), dict(leaf_multiplier=11), dict(stamp_minutes=0), dict(stamp_minutes=61),
    dict(stamps_per_card=0), dict(card_leaves=-1),
])
def test_invalid_rules_are_rejected(kwargs):
    values = dict(leaf_multiplier=3, stamp_minutes=15, stamps_per_card=10, card_leaves=500, hour_minutes=60)
    values.update(kwargs)
    with pytest.raises(ValueError):
        LongTableRules.parse(**values)


def test_bad_rules_block_startup(monkeypatch):
    from starlette.testclient import TestClient
    monkeypatch.setattr(settings, "CAFE_STAMP_MINUTES", 90)
    with pytest.raises(RuntimeError, match="CAFE_STAMP_MINUTES"):
        with TestClient(app):
            pass


def test_migration_adds_the_new_columns_to_an_existing_database(tmp_path):
    engine = create_engine(f"sqlite:///{(tmp_path / 'old.db').as_posix()}")
    with engine.begin() as conn:
        conn.execute(text("CREATE TABLE items (id VARCHAR PRIMARY KEY, name VARCHAR)"))
        conn.execute(text("INSERT INTO items (id, name) VALUES ('theme_x', 'Old Theme')"))
        conn.execute(text("CREATE TABLE focus_sessions (id VARCHAR PRIMARY KEY, earned_leaves INTEGER)"))
        conn.execute(text("INSERT INTO focus_sessions (id, earned_leaves) VALUES ('s1', 42)"))

    ensure_schema_migrations(engine)
    ensure_schema_migrations(engine)  # idempotent

    cols = {c["name"] for c in inspect(engine).get_columns("focus_sessions")}
    assert {"cafe_bonus_leaves", "cafe_stamps_earned", "cafe_card_reward"} <= cols
    with engine.connect() as conn:
        assert tuple(conn.execute(text(
            "SELECT earned_leaves, cafe_bonus_leaves, cafe_stamps_earned, cafe_card_reward FROM focus_sessions"
        )).one()) == (42, 0, 0, None)
        assert bool(conn.execute(text("SELECT reward_only FROM items WHERE id = 'theme_x'")).scalar()) is False
    engine.dispose()


# ── First session of a new account ([CAFE-08]) ──────────────────────────────

def test_only_the_first_finished_session_is_marked_first(client, long_table_on):
    alice = create_user_helper(client, "alice@cozy.com")
    uid = alice["profile"]["id"]
    gen, db = _db()
    try:
        first = focus(db, uid, at(9), at(9, 30))
        second = focus(db, uid, at(10), at(10, 30))
        assert long_table.session_response(db, first).first_session is True
        assert long_table.session_response(db, second).first_session is False
    finally:
        gen.close()
    # Through the API too: the summary reads it from GET /api/sessions/{id}.
    body = client.get(f"/api/sessions/{first.id}", headers=alice["headers"]).json()
    assert body["first_session"] is True
    assert client.get(f"/api/sessions/{second.id}", headers=alice["headers"]).json()["first_session"] is False
