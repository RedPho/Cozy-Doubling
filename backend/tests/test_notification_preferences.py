"""[NOTIF-01] Settings > Notifications: café hour reminders ([CAFE-03]) and friend activity ([SOC-07])."""
import datetime as dt

from sqlalchemy import create_engine, inspect, text

from app.config import settings
from app.database import ensure_schema_migrations
from tests.conftest import create_user_helper

URL = "/api/profile/notification-preferences"


def _with_token(client, email, token):
    user = create_user_helper(client, email, name=email.split("@")[0])
    assert client.post("/api/profile/fcm-token", headers=user["headers"], json={"fcm_token": token}).status_code == 200
    return user


def _make_friends(client, a, b):
    client.post("/api/friends/request", headers=a["headers"], json={"player_tag": b["profile"]["player_tag"]})
    resp = client.post("/api/friends/request", headers=b["headers"], json={"player_tag": a["profile"]["player_tag"]})
    assert resp.status_code == 200


def _far_from_cafe_hour(monkeypatch):
    """Keeps the café quiet window out of the way, so only the friend switch decides."""
    t = dt.datetime.utcnow() + dt.timedelta(hours=6)
    monkeypatch.setattr(settings, "CAFE_HOURS_UTC", f"{t.hour:02d}:{t.minute:02d}")


def _friend_push_tokens(client, monkeypatch, starter):
    pushed: list[list[str]] = []
    monkeypatch.setattr("app.routers.sessions.send_friend_focus_notification",
                        lambda name, tokens: pushed.append(sorted(tokens)))
    assert client.post("/api/sessions/start", headers=starter["headers"]).status_code == 200
    return pushed


def test_both_switches_are_on_by_default(client):
    alice = create_user_helper(client, "alice@cozy.com")
    resp = client.get(URL, headers=alice["headers"])
    assert resp.status_code == 200
    assert resp.json() == {"cafe_reminders": True, "friend_activity": True}


def test_patch_changes_only_the_switch_that_was_sent(client):
    alice = create_user_helper(client, "alice@cozy.com")

    off = client.patch(URL, headers=alice["headers"], json={"friend_activity": False})
    assert off.status_code == 200
    assert off.json() == {"cafe_reminders": True, "friend_activity": False}

    cafe_off = client.patch(URL, headers=alice["headers"], json={"cafe_reminders": False})
    assert cafe_off.json() == {"cafe_reminders": False, "friend_activity": False}

    both_on = client.patch(URL, headers=alice["headers"], json={"cafe_reminders": True, "friend_activity": True})
    assert both_on.json() == {"cafe_reminders": True, "friend_activity": True}
    assert client.get(URL, headers=alice["headers"]).json() == {"cafe_reminders": True, "friend_activity": True}


def test_preferences_are_per_account(client):
    alice = create_user_helper(client, "alice@cozy.com")
    bob = create_user_helper(client, "bob@cozy.com")
    client.patch(URL, headers=alice["headers"], json={"cafe_reminders": False, "friend_activity": False})
    assert client.get(URL, headers=bob["headers"]).json() == {"cafe_reminders": True, "friend_activity": True}


def test_empty_or_wrong_patch_is_rejected(client):
    alice = create_user_helper(client, "alice@cozy.com")
    assert client.patch(URL, headers=alice["headers"], json={}).status_code == 422
    assert client.patch(URL, headers=alice["headers"], json={"cafe_reminders": None}).status_code == 422
    assert client.patch(URL, headers=alice["headers"], json={"friend_activity": "maybe"}).status_code == 422
    assert client.get(URL, headers=alice["headers"]).json() == {"cafe_reminders": True, "friend_activity": True}


def test_preferences_need_sign_in(client):
    assert client.get(URL).status_code in (401, 403)
    assert client.patch(URL, json={"cafe_reminders": False}).status_code in (401, 403)


def test_old_cafe_preferences_endpoint_is_gone(client):
    alice = create_user_helper(client, "alice@cozy.com")
    resp = client.put("/api/cafe/preferences", headers=alice["headers"], json={"push_enabled": False})
    assert resp.status_code in (404, 405)


def test_friend_activity_off_skips_friend_pushes(client, monkeypatch):
    _far_from_cafe_hour(monkeypatch)
    starter = create_user_helper(client, "starter@cozy.com")
    keen = _with_token(client, "keen@cozy.com", "tok-keen")
    muted = _with_token(client, "muted@cozy.com", "tok-muted")
    _make_friends(client, starter, keen)
    _make_friends(client, starter, muted)
    assert client.patch(URL, headers=muted["headers"], json={"friend_activity": False}).status_code == 200

    assert _friend_push_tokens(client, monkeypatch, starter) == [["tok-keen"]]


def test_turning_friend_activity_back_on_resumes_friend_pushes(client, monkeypatch):
    _far_from_cafe_hour(monkeypatch)
    starter = create_user_helper(client, "starter@cozy.com")
    muted = _with_token(client, "muted@cozy.com", "tok-muted")
    _make_friends(client, starter, muted)
    client.patch(URL, headers=muted["headers"], json={"friend_activity": False})
    client.patch(URL, headers=muted["headers"], json={"friend_activity": True})

    assert _friend_push_tokens(client, monkeypatch, starter) == [["tok-muted"]]


def test_nobody_wants_friend_pushes_means_no_send(client, monkeypatch):
    _far_from_cafe_hour(monkeypatch)
    starter = create_user_helper(client, "starter@cozy.com")
    muted = _with_token(client, "muted@cozy.com", "tok-muted")
    _make_friends(client, starter, muted)
    client.patch(URL, headers=muted["headers"], json={"friend_activity": False})

    assert _friend_push_tokens(client, monkeypatch, starter) == []


def test_cafe_reminders_switch_does_not_touch_friend_pushes(client, monkeypatch):
    _far_from_cafe_hour(monkeypatch)
    starter = create_user_helper(client, "starter@cozy.com")
    friend = _with_token(client, "friend@cozy.com", "tok-friend")
    _make_friends(client, starter, friend)
    client.patch(URL, headers=friend["headers"], json={"cafe_reminders": False})

    assert _friend_push_tokens(client, monkeypatch, starter) == [["tok-friend"]]


def test_migration_adds_both_switches_to_existing_profiles(tmp_path):
    engine = create_engine(f"sqlite:///{(tmp_path / 'old.db').as_posix()}")
    with engine.begin() as conn:
        conn.execute(text("CREATE TABLE profiles (id VARCHAR PRIMARY KEY, display_name VARCHAR)"))
        conn.execute(text("INSERT INTO profiles (id, display_name) VALUES ('p1', 'Old Friend')"))

    ensure_schema_migrations(engine)
    ensure_schema_migrations(engine)  # idempotent

    cols = {c["name"] for c in inspect(engine).get_columns("profiles")}
    assert {"cafe_push_enabled", "friend_push_enabled", "fcm_app_version"} <= cols
    with engine.connect() as conn:
        row = conn.execute(text(
            "SELECT cafe_push_enabled, friend_push_enabled, fcm_app_version FROM profiles WHERE id = 'p1'"
        )).one()
    # An existing phone counts as 2.0.0 (no version) until it sends its token from a newer app.
    assert (bool(row[0]), bool(row[1]), row[2]) == (True, True, None)
    engine.dispose()


def test_migration_adds_friend_switch_when_cafe_switch_already_exists(tmp_path):
    """The state a server is in if it ran the first café hours build before this one."""
    engine = create_engine(f"sqlite:///{(tmp_path / 'mid.db').as_posix()}")
    with engine.begin() as conn:
        conn.execute(text(
            "CREATE TABLE profiles (id VARCHAR PRIMARY KEY, cafe_push_enabled BOOLEAN NOT NULL DEFAULT TRUE)"
        ))
        conn.execute(text("INSERT INTO profiles (id, cafe_push_enabled) VALUES ('p1', FALSE)"))

    ensure_schema_migrations(engine)

    with engine.connect() as conn:
        row = conn.execute(text("SELECT cafe_push_enabled, friend_push_enabled FROM profiles WHERE id = 'p1'")).one()
    # The existing choice is kept; the new switch starts on.
    assert (bool(row[0]), bool(row[1])) == (False, True)
    engine.dispose()
