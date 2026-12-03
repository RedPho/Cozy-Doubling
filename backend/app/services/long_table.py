"""The Long Table rewards: 3× Leaves for focus minutes at the table ([CAFE-06]) and a loyalty stamp
card ([CAFE-07]).

Both are worked out on the server from verified focus time only, when a session is finalized.
A session's verified time is spread evenly over its wall-clock time: the share of the session that
fell inside a café hour is the share of its verified minutes that were "at the table". That never
pays more than the verified minutes, and a session that was mostly offline earns little.
"""
import datetime as dt
import logging
from dataclasses import dataclass
from typing import Optional

from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.cafe import CafeStamp
from app.models.profile import Profile
from app.models.session import FocusSession
from app.models.shop import Item, UserInventory
from app.seed import LONG_TABLE_THEME_ID
from app.services.cafe_hours import CafeHour, CafeSchedule, LongTableRules

logger = logging.getLogger("long_table")

CARD_REWARD_THEME = "theme"
CARD_REWARD_LEAVES = "leaves"


def seconds_at_table(
    schedule: CafeSchedule, start: dt.datetime, end: dt.datetime, verified_seconds: int
) -> list[tuple[CafeHour, float]]:
    """Verified seconds that fell inside each café hour the session touched."""
    wall = (end - start).total_seconds()
    if wall <= 0 or verified_seconds <= 0:
        return []
    # Verified time can't exceed the wall time it happened in; the cap keeps a rounding gap from paying extra.
    share = min(1.0, verified_seconds / wall)
    return [(hour, shared * share) for hour, shared in schedule.overlaps(start, end)]


def cafe_bonus_minutes(
    schedule: CafeSchedule, start: dt.datetime, end: dt.datetime, verified_minutes: int
) -> int:
    """Whole verified minutes at the table, never more than the session's verified minutes."""
    at_table = sum(seconds for _, seconds in seconds_at_table(schedule, start, end, verified_minutes * 60))
    return min(verified_minutes, int(at_table // 60))


def bonus_leaves(start: dt.datetime, end: dt.datetime, verified_minutes: int,
                 schedule: Optional[CafeSchedule] = None, rules: Optional[LongTableRules] = None) -> int:
    """The extra Leaves on top of the usual 1 per minute: minutes at the table × (multiplier − 1)."""
    try:
        schedule = schedule or CafeSchedule.from_settings()
        rules = rules or LongTableRules.from_settings()
    except ValueError as exc:  # pragma: no cover - startup refuses a bad configuration
        logger.warning(f"Long Table bonus skipped: {exc}")
        return 0
    return cafe_bonus_minutes(schedule, start, end, verified_minutes) * (rules.leaf_multiplier - 1)


def stamp_hours(schedule: CafeSchedule, rules: LongTableRules, start: dt.datetime, end: dt.datetime,
                verified_minutes: int) -> list[CafeHour]:
    """The café hours this session spent at least `stamp_minutes` of verified focus in."""
    needed = rules.stamp_minutes * 60
    return [hour for hour, seconds in seconds_at_table(schedule, start, end, verified_minutes * 60)
            if seconds >= needed]


def total_stamps(db: Session, user_id: str) -> int:
    return db.query(CafeStamp).filter(CafeStamp.user_id == user_id).count()


def stamps_on_card(total: int, per_card: int) -> int:
    """Stamps on the card in use: a full card starts a fresh one."""
    return total % per_card


def session_response(db: Session, session: FocusSession):
    """A session for the API; once finished, with where the stamp card stands (the summary shows it)."""
    from app.schemas.session import FocusSessionResponse
    if not session.is_processed:
        return FocusSessionResponse.from_orm_model(session)
    try:
        rules = LongTableRules.from_settings()
    except ValueError:  # pragma: no cover - startup refuses a bad configuration
        return FocusSessionResponse.from_orm_model(session)
    on_card = stamps_on_card(total_stamps(db, session.user_id), rules.stamps_per_card)
    if session.cafe_card_reward and on_card == 0:
        on_card = rules.stamps_per_card  # show the full card this session completed, not the fresh one
    response = FocusSessionResponse.from_orm_model(session, stamps_on_card=on_card,
                                                   stamps_per_card=rules.stamps_per_card,
                                                   card_leaves=rules.card_leaves)
    response.first_session = is_first_session(db, session)
    return response


def is_first_session(db: Session, session: FocusSession) -> bool:
    """True for a new account's first finished session: its summary mentions the shared focus hour ([CAFE-08])."""
    earlier = db.query(FocusSession.id).filter(
        (FocusSession.user_id == session.user_id)
        & (FocusSession.is_processed.is_(True))
        & (FocusSession.id != session.id)
        & (FocusSession.start_time <= session.start_time)
    ).first()
    return earlier is None


@dataclass(frozen=True)
class StampResult:
    stamps_earned: int = 0
    card_reward: Optional[str] = None  # CARD_REWARD_THEME, CARD_REWARD_LEAVES or None


def next_card_reward(db: Session, user_id: str, cards_completed_before: int) -> str:
    """What filling the next card gives: the first card unlocks The Long Table theme (once), every
    other card gives Leaves. The Home card shows this ahead of time, so people know what they are
    collecting for; granting uses the very same rule."""
    if cards_completed_before != 0 or db.get(Item, LONG_TABLE_THEME_ID) is None:
        return CARD_REWARD_LEAVES
    owns_theme = db.query(UserInventory).filter(
        (UserInventory.user_id == user_id) & (UserInventory.item_id == LONG_TABLE_THEME_ID)
    ).first() is not None
    return CARD_REWARD_LEAVES if owns_theme else CARD_REWARD_THEME


def _give_card_reward(db: Session, user_id: str, cards_done: int, rules: LongTableRules) -> str:
    """Gives what `next_card_reward` promised for the card just filled."""
    if next_card_reward(db, user_id, cards_done - 1) == CARD_REWARD_THEME:
        db.add(UserInventory(user_id=user_id, item_id=LONG_TABLE_THEME_ID))
        return CARD_REWARD_THEME
    profile = db.query(Profile).filter(Profile.id == user_id).first()
    if profile is not None:
        profile.leaves += rules.card_leaves
    return CARD_REWARD_LEAVES


def grant_stamps(db: Session, session: FocusSession, now: dt.datetime,
                 schedule: Optional[CafeSchedule] = None, rules: Optional[LongTableRules] = None) -> StampResult:
    """Stamps for a finalized session, each with its card reward, in its own transaction.

    The stamp's primary key decides: when two sessions (or two workers) claim the same hour, only the
    first insert counts, and the loser's transaction (stamp and reward) is rolled back whole.
    Never raises: a stamp is a bonus, finishing the session must not fail because of it.
    """
    try:
        schedule = schedule or CafeSchedule.from_settings()
        rules = rules or LongTableRules.from_settings()
    except ValueError as exc:  # pragma: no cover - startup refuses a bad configuration
        logger.warning(f"Long Table stamps skipped: {exc}")
        return StampResult()
    if session.end_time is None:
        return StampResult()

    earned = 0
    reward: Optional[str] = None
    for hour in stamp_hours(schedule, rules, session.start_time, session.end_time, session.duration_minutes or 0):
        try:
            db.add(CafeStamp(user_id=session.user_id, hour_start=hour.starts_at, created_at=now))
            db.flush()
            total = total_stamps(db, session.user_id)
            this_reward = None
            if total % rules.stamps_per_card == 0:
                this_reward = _give_card_reward(db, session.user_id, total // rules.stamps_per_card, rules)
            db.commit()
        except IntegrityError:
            db.rollback()  # that hour's stamp is already someone else's insert: one stamp per hour
            continue
        earned += 1
        reward = this_reward or reward
    return StampResult(stamps_earned=earned, card_reward=reward)
