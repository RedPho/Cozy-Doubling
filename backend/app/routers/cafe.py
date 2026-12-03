"""Café hours API ("Shared focus hour" in the app): when it starts, how many people are in it,
"I'll be there" (a saved seat), and the caller's own stamp card with what filling it gives.

Counts only, apart from `faces`: the initials of up to 4 people in the room (the people anyone
opening the room would see), with a colour seed. Never a name, user id or anything else about them.
"""
import hashlib
from typing import Optional

from fastapi import APIRouter, Depends
from pydantic import BaseModel
from sqlalchemy.orm import Session

from app.database import get_db
from app.models.profile import Profile
from app.models.safety import UserBlock
from app.models.user import User
from app.services.auth import get_current_user_and_profile
from app.services.cafe_hours import (
    CafeHour,
    CafeSchedule,
    LongTableRules,
    cancel_seat,
    epoch_ms,
    has_seat,
    iso_utc,
    save_seat,
    seat_count,
    utcnow,
)
from app.models.shop import ThemeDetails
from app.schemas.shop import ThemePaletteSchema
from app.seed import COLOR_ROLES, LONG_TABLE_THEME_ID
from app.services.long_table import CARD_REWARD_THEME, next_card_reward, stamps_on_card, total_stamps
from app.websockets.room_manager import focus_room_manager

router = APIRouter(prefix="/api/cafe", tags=["cafe"])

# How many people's initials the Home card shows while the hour is on ([CAFE-08]).
MAX_FACES = 4
# Colour seeds run 0..FACE_COLOURS-1: enough for neighbours to differ, too few to tell anyone apart.
FACE_COLOURS = 8


class CafeFaceOut(BaseModel):
    initials: str
    color_seed: int


def initials_of(name: str) -> str:
    """'Ada Lovelace' -> 'AL', 'ada' -> 'A', '' -> '?'. At most two letters, first two words."""
    words = [w for w in (name or "").split() if w]
    letters = "".join(w[0] for w in words[:2]).upper()
    return letters or "?"


def color_seed_of(user_id: str) -> int:
    return int(hashlib.sha256(user_id.encode("utf-8")).hexdigest(), 16) % FACE_COLOURS


def _blocked_either_way(db: Session, user_id: str) -> set[str]:
    blocks = db.query(UserBlock).filter(
        (UserBlock.blocker_id == user_id) | (UserBlock.blocked_id == user_id)
    ).all()
    return {b.blocked_id if b.blocker_id == user_id else b.blocker_id for b in blocks}


def room_faces(db: Session, viewer_id: str) -> list[CafeFaceOut]:
    """Up to MAX_FACES people in the room now, after blocks in both directions ([SAFE-01], [SAFE-02])."""
    people = focus_room_manager.visible_people(viewer_id, _blocked_either_way(db, viewer_id), MAX_FACES)
    return [CafeFaceOut(initials=initials_of(name), color_seed=color_seed_of(uid)) for uid, name in people]


class CafeHourOut(BaseModel):
    starts_at: str
    ends_at: str
    starts_at_ms: int
    ends_at_ms: int

    @classmethod
    def of(cls, hour: CafeHour) -> "CafeHourOut":
        return cls(
            starts_at=iso_utc(hour.starts_at),
            ends_at=iso_utc(hour.ends_at),
            starts_at_ms=epoch_ms(hour.starts_at),
            ends_at_ms=epoch_ms(hour.ends_at),
        )


class CafeStatusResponse(BaseModel):
    # The phone uses this to correct its countdown when its own clock is off.
    server_time_ms: int
    is_open: bool
    current: Optional[CafeHourOut] = None
    next: CafeHourOut
    heads_up_minutes: int
    # Distinct people in the room right now (including the caller if they are in it).
    people_in_room: int
    # The hour seats refer to: the open one, else the next one.
    seat_hour: CafeHourOut
    seats_saved: int
    my_seat: bool
    # Shared focus hour rewards ([CAFE-06], [CAFE-07]): the caller's own card only.
    leaf_multiplier: int
    stamp_minutes: int
    stamps_on_card: int
    stamps_per_card: int
    # What filling this card gives, shown ahead of time: "theme" (with its colours, for a preview)
    # or "leaves" (card_leaves of them).
    next_card_reward: str
    card_leaves: int
    reward_theme_palette: Optional[ThemePaletteSchema] = None
    # [CAFE-08]: initials of up to 4 people in the room, for the Home card while the hour is on.
    faces: list[CafeFaceOut] = []


def _status(db: Session, profile: Profile) -> CafeStatusResponse:
    schedule = CafeSchedule.from_settings()
    rules = LongTableRules.from_settings()
    now = utcnow()
    current = schedule.current_hour(now)
    seat_hour = current or schedule.next_hour(now)
    stamps = total_stamps(db, profile.id)
    reward = next_card_reward(db, profile.id, stamps // rules.stamps_per_card)
    palette = None
    if reward == CARD_REWARD_THEME:
        details = db.get(ThemeDetails, LONG_TABLE_THEME_ID)
        if details is not None:
            palette = ThemePaletteSchema(**{role: getattr(details, role) for role in COLOR_ROLES})
    return CafeStatusResponse(
        server_time_ms=epoch_ms(now),
        is_open=current is not None,
        current=CafeHourOut.of(current) if current else None,
        next=CafeHourOut.of(schedule.next_hour(now)),
        heads_up_minutes=schedule.heads_up_minutes,
        people_in_room=focus_room_manager.people_count(),
        seat_hour=CafeHourOut.of(seat_hour),
        seats_saved=seat_count(db, seat_hour),
        my_seat=has_seat(db, profile.id, seat_hour),
        leaf_multiplier=rules.leaf_multiplier,
        stamp_minutes=rules.stamp_minutes,
        stamps_on_card=stamps_on_card(stamps, rules.stamps_per_card),
        stamps_per_card=rules.stamps_per_card,
        next_card_reward=reward,
        card_leaves=rules.card_leaves,
        reward_theme_palette=palette,
        # Only while the hour is on: the card shows them then and nothing else needs them.
        faces=room_faces(db, profile.id) if current else [],
    )


@router.get("/status", response_model=CafeStatusResponse)
def get_cafe_status(
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db),
):
    _, profile = user_and_profile
    return _status(db, profile)


@router.post("/seat", response_model=CafeStatusResponse)
def save_my_seat(
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db),
):
    _, profile = user_and_profile
    now = utcnow()
    save_seat(db, profile.id, CafeSchedule.from_settings().seat_hour(now), now)
    return _status(db, profile)


@router.delete("/seat", response_model=CafeStatusResponse)
def cancel_my_seat(
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db),
):
    _, profile = user_and_profile
    cancel_seat(db, profile.id, CafeSchedule.from_settings().seat_hour(utcnow()))
    return _status(db, profile)
