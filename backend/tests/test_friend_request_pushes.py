"""[SOC-09] Phone pushes for friend requests: sent, accepted, never for a decline."""
import contextlib

import pytest

from app.database import get_db
from app.main import app
from app.models.profile import Profile
from app.services.friend_request_pushes import (
    FRIEND_ACCEPTED,
    FRIEND_REQUEST,
    REQUEST_TTL_SECONDS,
    build_friend_request_push,
    push_friend_request_event,
)
from app.services.notification import PushOutcome
from tests.conftest import create_user_helper


def user(client, email, name, token=None):
    u = create_user_helper(client, email, name=name)
    if token:
        assert client.post("/api/profile/fcm-token", headers=u["headers"], json={"fcm_token": token}).status_code == 200
    return u


@pytest.fixture
def pushes(monkeypatch):
    """Every push the friends router queues, as (kind, token, sender name)."""
    sent: list[tuple[str, str, str]] = []

    def record(kind, token, sender_id, sender_name, session_factory):
        sent.append((kind, token, sender_name))
        return 1

    monkeypatch.setattr("app.routers.friends.push_friend_request_event", record)
    return sent


def send_request(client, sender, target):
    return client.post("/api/friends/request", headers=sender["headers"],
                       json={"player_tag": target["profile"]["player_tag"]})


# ── Who gets which push ──────────────────────────────────────────────────────

def test_a_new_request_pushes_the_person_it_is_for(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")

    assert send_request(client, alice, bob).json()["message"] == "Friend request sent!"
    assert pushes == [(FRIEND_REQUEST, "tok-bob", "Alice")]


def test_no_token_means_no_push_and_the_request_still_works(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice")
    bob = user(client, "bob@cozy.com", "Bob")

    assert send_request(client, alice, bob).status_code == 200
    assert pushes == []


def test_accepting_pushes_only_the_person_who_asked(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    send_request(client, alice, bob)
    pushes.clear()

    resp = client.post(f"/api/friends/{alice['profile']['id']}/accept", headers=bob["headers"])
    assert resp.status_code == 200
    assert pushes == [(FRIEND_ACCEPTED, "tok-alice", "Bob")]


def test_asking_back_accepts_and_pushes_the_first_asker(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    send_request(client, alice, bob)
    pushes.clear()

    assert send_request(client, bob, alice).json()["message"] == "Friend request accepted!"
    assert pushes == [(FRIEND_ACCEPTED, "tok-alice", "Bob")]


def test_a_decline_is_never_pushed(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    send_request(client, alice, bob)
    pushes.clear()

    assert client.post(f"/api/friends/{alice['profile']['id']}/reject", headers=bob["headers"]).status_code == 200
    assert pushes == []


def test_a_repeated_request_does_not_push_again(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    send_request(client, alice, bob)

    assert send_request(client, alice, bob).status_code == 400  # "Request already sent!"
    assert pushes == [(FRIEND_REQUEST, "tok-bob", "Alice")]


def test_blocked_people_cannot_push_a_request(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    resp = client.post("/api/safety/block", headers=bob["headers"], json={"target_id": alice["profile"]["id"]})
    assert resp.status_code in (200, 201), resp.text

    assert send_request(client, alice, bob).status_code == 403
    assert pushes == []


def test_friend_activity_switch_does_not_silence_requests(client, pushes):
    alice = user(client, "alice@cozy.com", "Alice", token="tok-alice")
    bob = user(client, "bob@cozy.com", "Bob", token="tok-bob")
    client.patch("/api/profile/notification-preferences", headers=bob["headers"], json={"friend_activity": False})

    send_request(client, alice, bob)
    assert pushes == [(FRIEND_REQUEST, "tok-bob", "Alice")]


# ── Payload ──────────────────────────────────────────────────────────────────

def test_payload_names_the_sender_and_replaces_per_sender():
    assert build_friend_request_push(FRIEND_REQUEST, "id-a", " Alice ") == {
        "type": "friend_request", "name": "Alice", "title": "New friend request",
        "body": "Alice wants to focus with you.", "tag": "friend:id-a",
    }
    accepted = build_friend_request_push(FRIEND_ACCEPTED, "id-a", "Alice")
    assert (accepted["title"], accepted["body"], accepted["tag"]) == (
        "Friend request accepted", "Alice is now your friend.", "friend:id-a")


def test_payload_without_a_name_still_reads_well():
    assert build_friend_request_push(FRIEND_REQUEST, "x", None)["body"] == "Someone wants to focus with you."
    assert build_friend_request_push(FRIEND_ACCEPTED, "x", "  ")["body"] == "You have a new friend."
    with pytest.raises(ValueError):
        build_friend_request_push("friend_declined", "x", "Alice")


# ── Sending and dead tokens ──────────────────────────────────────────────────

@contextlib.contextmanager
def db_session():
    gen = app.dependency_overrides[get_db]()
    try:
        yield next(gen)
    finally:
        gen.close()


def test_send_uses_one_token_and_a_few_days_ttl(client):
    calls = []

    def fake_send(tokens, data, ttl, label):
        calls.append((tokens, data["type"], ttl))
        return PushOutcome(accepted=1)

    assert push_friend_request_event(FRIEND_REQUEST, "tok-bob", "id-a", "Alice", db_session, send=fake_send) == 1
    assert calls == [(["tok-bob"], "friend_request", REQUEST_TTL_SECONDS)]
    assert push_friend_request_event(FRIEND_REQUEST, None, "id-a", "Alice", db_session, send=fake_send) == 0
    assert len(calls) == 1


def test_a_gone_token_is_forgotten_and_nobody_else_is_touched(client):
    user(client, "alice@cozy.com", "Alice", token="tok-alice")
    user(client, "bob@cozy.com", "Bob", token="tok-bob")

    gone = lambda tokens, data, ttl, label: PushOutcome(accepted=0, unregistered=list(tokens))
    assert push_friend_request_event(FRIEND_REQUEST, "tok-bob", "id-a", "Alice", db_session, send=gone) == 0

    with db_session() as db:
        tokens = {p.display_name: p.fcm_token for p in db.query(Profile).all()}
    assert tokens == {"Alice": "tok-alice", "Bob": None}
