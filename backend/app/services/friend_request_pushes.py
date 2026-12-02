"""Pushes for friend requests ([SOC-09]): "X sent you a friend request" and "X accepted".

Data messages, so the phone shows them on its own "Friend requests" channel in its own language.
A decline is never pushed ([SOC-03]). Blocks are already enforced by the friends router: a
blocked pair can neither send nor accept.
"""
import logging
from typing import Callable, Optional

from sqlalchemy.orm import Session

from app.services.notification import PushOutcome, forget_unregistered_tokens, send_data_push

logger = logging.getLogger("friend_request_pushes")

FRIEND_REQUEST = "friend_request"
FRIEND_ACCEPTED = "friend_accepted"

# A request is still worth knowing about after a few days with the phone off; FCM keeps it that long.
REQUEST_TTL_SECONDS = 3 * 24 * 60 * 60


def build_friend_request_push(kind: str, sender_id: str, sender_name: Optional[str]) -> dict:
    """The data payload. `title`/`body` are the English fallback for app versions that predate it.

    The tag is per sender, so a request and then its acceptance (or a resend) replace each other on
    the phone instead of stacking.
    """
    name = (sender_name or "").strip()
    if kind == FRIEND_REQUEST:
        title = "New friend request"
        body = f"{name} wants to focus with you." if name else "Someone wants to focus with you."
    elif kind == FRIEND_ACCEPTED:
        title = "Friend request accepted"
        body = f"{name} is now your friend." if name else "You have a new friend."
    else:
        raise ValueError(f"unknown friend push kind: {kind}")
    return {"type": kind, "name": name, "title": title, "body": body, "tag": f"friend:{sender_id}"}


def push_friend_request_event(
    kind: str,
    recipient_token: Optional[str],
    sender_id: str,
    sender_name: Optional[str],
    session_factory: Callable[[], Session],
    send: Callable[..., PushOutcome] = send_data_push,
) -> int:
    """Runs as a background task after the response. Returns how many devices FCM accepted.

    A token FCM says is gone is forgotten, as for café pushes, using a fresh database session
    (the request's session is closed by then).
    """
    if not recipient_token:
        return 0
    data = build_friend_request_push(kind, sender_id, sender_name)
    outcome = send([recipient_token], data, REQUEST_TTL_SECONDS, label=kind.replace("_", " "))
    if outcome.unregistered:
        with session_factory() as db:
            forget_unregistered_tokens(db, outcome.unregistered)
    return outcome.accepted
