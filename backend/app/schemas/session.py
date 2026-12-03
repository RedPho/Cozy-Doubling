from typing import Optional
import datetime
from pydantic import BaseModel, Field, field_validator

class StartSessionResponse(BaseModel):
    session_id: str

class FinishSessionRequest(BaseModel):
    tasks_completed: int = Field(..., ge=0, le=1000)
    last_task_text: str = ""
    end_reason: Optional[str] = None

    @field_validator("last_task_text")
    @classmethod
    def clamp_task_text(cls, v: str) -> str:
        return v.strip()[:120]

class FocusSessionResponse(BaseModel):
    id: str
    user_id: str
    start_time: str
    end_time: Optional[str] = None
    tasks_completed: int = 0
    earned_leaves: int = 0
    is_processed: bool = False
    duration_minutes: int = 0
    last_task_text: Optional[str] = None
    end_reason: Optional[str] = None
    was_capped: bool = False
    # Shared focus hour rewards ([CAFE-06], [CAFE-07]). cafe_bonus_leaves is already part of earned_leaves.
    cafe_bonus_leaves: int = 0
    stamp_earned: bool = False
    # "theme" (first full card) or "leaves" (every later card), when this session completed a card.
    card_reward: Optional[str] = None
    card_reward_leaves: int = 0
    # Stamps on the card right after this session (a card it completed counts as full), when known.
    stamps_on_card: Optional[int] = None
    stamps_per_card: Optional[int] = None
    # [CAFE-08]: a new account's first finished session; its summary says when the shared focus hour is.
    first_session: bool = False

    @classmethod
    def from_orm_model(cls, s, stamps_on_card: Optional[int] = None, stamps_per_card: Optional[int] = None,
                       card_leaves: int = 0):
        card_reward = getattr(s, "cafe_card_reward", None)
        return cls(
            id=s.id,
            user_id=s.user_id,
            start_time=s.start_time.isoformat() if isinstance(s.start_time, datetime.datetime) else str(s.start_time),
            end_time=s.end_time.isoformat() if isinstance(s.end_time, datetime.datetime) else str(s.end_time) if s.end_time else None,
            tasks_completed=s.tasks_completed,
            earned_leaves=s.earned_leaves,
            is_processed=s.is_processed,
            duration_minutes=s.duration_minutes,
            last_task_text=s.last_task_text,
            end_reason=getattr(s, "end_reason", None),
            was_capped=bool(getattr(s, "was_capped", False)),
            cafe_bonus_leaves=getattr(s, "cafe_bonus_leaves", 0) or 0,
            stamp_earned=(getattr(s, "cafe_stamps_earned", 0) or 0) > 0,
            card_reward=card_reward,
            card_reward_leaves=card_leaves if card_reward == "leaves" else 0,
            stamps_on_card=stamps_on_card,
            stamps_per_card=stamps_per_card,
        )
