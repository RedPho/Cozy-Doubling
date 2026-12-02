from typing import Optional
import datetime
from pydantic import BaseModel, Field, field_validator, model_validator

class ProfileResponse(BaseModel):
    id: str
    display_name: str
    player_tag: str
    equipped_theme_id: Optional[str] = None
    leaves: int = 0
    total_minutes_focused: int = 0
    is_supporter: bool = False
    fcm_token: Optional[str] = None
    created_at: Optional[str] = None

    class Config:
        from_attributes = True

    @classmethod
    def from_orm_model(cls, p):
        return cls(
            id=p.id,
            display_name=p.display_name,
            player_tag=p.player_tag,
            equipped_theme_id=p.equipped_theme_id,
            leaves=p.leaves,
            total_minutes_focused=p.total_minutes_focused,
            is_supporter=p.is_supporter,
            fcm_token=p.fcm_token,
            created_at=p.created_at.isoformat() if isinstance(p.created_at, datetime.datetime) else str(p.created_at) if p.created_at else None
        )

class ProfileUpdateRequest(BaseModel):
    display_name: str

    @field_validator("display_name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        clean = v.strip()
        if not clean:
            raise ValueError("Display name cannot be blank or whitespace-only")
        if len(clean) > 30:
            raise ValueError("Display name must be at most 30 characters")
        return clean

class FcmTokenUpdateRequest(BaseModel):
    fcm_token: Optional[str] = None
    # The app's versionCode. Apps before 2.1.0 don't send it.
    app_version: Optional[int] = Field(None, ge=1, le=2_100_000_000)

class NotificationPreferencesResponse(BaseModel):
    """Settings > Notifications. Each switch only decides what the server sends; whether the phone
    shows anything at all is the phone's own setting."""
    cafe_reminders: bool
    friend_activity: bool

    @classmethod
    def of(cls, p) -> "NotificationPreferencesResponse":
        return cls(cafe_reminders=bool(p.cafe_push_enabled), friend_activity=bool(p.friend_push_enabled))

class NotificationPreferencesUpdateRequest(BaseModel):
    """Partial update: send only the switch that changed."""
    cafe_reminders: Optional[bool] = None
    friend_activity: Optional[bool] = None

    @model_validator(mode="after")
    def at_least_one(self) -> "NotificationPreferencesUpdateRequest":
        if self.cafe_reminders is None and self.friend_activity is None:
            raise ValueError("Send cafe_reminders, friend_activity or both")
        return self
