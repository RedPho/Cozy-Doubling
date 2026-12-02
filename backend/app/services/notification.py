import json
import logging
from collections import Counter
from dataclasses import dataclass, field
from typing import Iterable, List, Optional, Union

from app.config import settings

logger = logging.getLogger("notifications")

_firebase_app = None
_firebase_init_failed = False


def _firebase_credential_source() -> Union[dict, str, None]:
    """The service account as parsed JSON (FIREBASE_CREDENTIALS_JSON) or a file path, else None."""
    if settings.FIREBASE_CREDENTIALS_JSON.strip():
        return json.loads(settings.FIREBASE_CREDENTIALS_JSON)
    return settings.FIREBASE_CREDENTIALS_FILE or None


def _get_firebase_app():
    """Lazily initialises firebase-admin (None when no credentials are configured)."""
    global _firebase_app, _firebase_init_failed
    if _firebase_app is not None or _firebase_init_failed:
        return _firebase_app
    if not (settings.FIREBASE_CREDENTIALS_JSON.strip() or settings.FIREBASE_CREDENTIALS_FILE):
        return None
    try:
        import firebase_admin
        from firebase_admin import credentials

        _firebase_app = firebase_admin.initialize_app(
            credentials.Certificate(_firebase_credential_source()),
            name="cozy-doubling-push",
        )
    except Exception as exc:  # pragma: no cover - depends on deployment credentials
        _firebase_init_failed = True
        logger.error(f"Firebase initialisation failed; push notifications disabled: {exc}")
    return _firebase_app


@dataclass
class PushOutcome:
    """What FCM made of one push."""
    accepted: int = 0
    # Tokens FCM says no longer exist (app uninstalled, data cleared, token rotated). Safe to forget:
    # the app sends its current token again on its next start.
    unregistered: List[str] = field(default_factory=list)


def classify_failures(tokens: Iterable[str], responses: Iterable) -> tuple[List[str], Counter]:
    """Splits FCM's per-token answers into tokens to forget and a count of failure reasons.

    Only "this token is gone" answers mark a token dead. Anything else (bad payload, quota, FCM
    down) leaves tokens alone, so a server-side mistake can never wipe everyone's tokens.
    """
    from firebase_admin import messaging

    dead: List[str] = []
    reasons: Counter = Counter()
    for token, response in zip(tokens, responses):
        if response.success:
            continue
        exc = response.exception
        reasons[type(exc).__name__ if exc is not None else "Unknown"] += 1
        if isinstance(exc, (messaging.UnregisteredError, messaging.SenderIdMismatchError)):
            dead.append(token)
    return dead, reasons


def _reasons_text(reasons: Counter) -> str:
    return ", ".join(f"{name} x{count}" for name, count in sorted(reasons.items()))


def build_friend_focus_message(sender_name: Optional[str]) -> tuple[str, str]:
    title = "Friend Focusing!"
    body = f"{sender_name} just entered the focus room." if sender_name else "A friend just entered the focus room."
    return title, body


def send_friend_focus_notification(sender_name: Optional[str], friend_fcm_tokens: List[str]) -> int:
    """
    Dispatches push notifications to accepted friends upon entering the focus room ([ROOM-05]).
    Runs as a FastAPI background task. Returns the number of messages accepted by FCM.
    """
    if not friend_fcm_tokens:
        return 0

    title, body = build_friend_focus_message(sender_name)
    app = _get_firebase_app()
    if app is None:
        logger.info(f"FCM not configured; would push '{title}' to {len(friend_fcm_tokens)} device(s)")
        return 0

    from firebase_admin import messaging

    message = messaging.MulticastMessage(
        tokens=list(friend_fcm_tokens)[:500],
        notification=messaging.Notification(title=title, body=body),
        android=messaging.AndroidConfig(priority="high"),
    )
    try:
        result = messaging.send_each_for_multicast(message, app=app)
    except Exception as exc:  # pragma: no cover - network/credential failures
        logger.warning(f"FCM dispatch failed: {exc}")
        return 0
    if result.failure_count:
        _, reasons = classify_failures(message.tokens, result.responses)
        logger.info(f"FCM: {result.success_count} sent, {result.failure_count} failed ({_reasons_text(reasons)})")
    return result.success_count


FCM_MULTICAST_LIMIT = 500


def send_data_push(tokens: List[str], data: dict, ttl_seconds: int, label: str) -> PushOutcome:
    """Sends a data message, so the app shows it on its own channel in the phone's language (older
    app versions fall back to the title/body fields in the data).

    Tokens go out in batches of 500. Returns how many FCM accepted and which tokens it says no
    longer exist. `label` only names the push in the log; tokens are never logged.
    """
    outcome = PushOutcome()
    if not tokens:
        return outcome
    app = _get_firebase_app()
    if app is None:
        logger.info(f"FCM not configured; would push '{data.get('title')}' to {len(tokens)} device(s)")
        return outcome

    import datetime
    from firebase_admin import messaging

    for i in range(0, len(tokens), FCM_MULTICAST_LIMIT):
        batch = tokens[i:i + FCM_MULTICAST_LIMIT]
        message = messaging.MulticastMessage(
            tokens=batch,
            data={k: str(v) for k, v in data.items()},
            android=messaging.AndroidConfig(
                priority="high",
                ttl=datetime.timedelta(seconds=max(0, ttl_seconds)),
                collapse_key=data.get("tag"),
            ),
        )
        try:
            result = messaging.send_each_for_multicast(message, app=app)
        except Exception as exc:  # pragma: no cover - network/credential failures
            logger.warning(f"FCM {label} dispatch failed: {exc}")
            continue
        if result.failure_count:
            dead, reasons = classify_failures(batch, result.responses)
            outcome.unregistered.extend(dead)
            logger.info(
                f"FCM {label} push: {result.success_count} sent, {result.failure_count} failed ({_reasons_text(reasons)})"
            )
        outcome.accepted += result.success_count
    return outcome


def send_cafe_push(tokens: List[str], data: dict, ttl_seconds: int) -> PushOutcome:
    """A café hour push ([CAFE-03]). Unlike the friend push this can reach every user."""
    return send_data_push(tokens, data, ttl_seconds, label="café")


def forget_unregistered_tokens(db, tokens: Iterable[str]) -> int:
    """Clears push tokens FCM says no longer exist, so nothing keeps failing on them.
    Returns how many profiles were changed."""
    from app.models.profile import Profile

    dead = [t for t in set(tokens) if t]
    if not dead:
        return 0
    changed = db.query(Profile).filter(Profile.fcm_token.in_(dead)).update(
        {Profile.fcm_token: None}, synchronize_session=False
    )
    db.commit()
    return changed
