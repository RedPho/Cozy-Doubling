import datetime
from sqlalchemy import Column, String, Integer, Boolean, DateTime, ForeignKey, true
from sqlalchemy.orm import relationship
from app.database import Base

class Profile(Base):
    __tablename__ = "profiles"

    id = Column(String, ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    display_name = Column(String, nullable=False, default="Cozy Doubler")
    player_tag = Column(String(8), unique=True, index=True, nullable=False)
    equipped_theme_id = Column(String, ForeignKey("items.id", ondelete="SET NULL"), nullable=True)
    leaves = Column(Integer, default=0, nullable=False)
    total_minutes_focused = Column(Integer, default=0, nullable=False)
    is_supporter = Column(Boolean, default=False, nullable=False)
    fcm_token = Column(String, nullable=True)
    # The app's versionCode on the device that sent fcm_token; null for apps that predate it (2.0.0).
    # Pushes for a feature go only to apps that know it, so an old app never shows a push it can't open.
    fcm_app_version = Column(Integer, nullable=True)
    # Notification preferences (Settings > Notifications). Both on by default.
    # Café hour pushes: the heads-up before café hour starts and "your seat is ready" when it does.
    cafe_push_enabled = Column(Boolean, default=True, server_default=true(), nullable=False)
    # "A friend sat down in the room" pushes.
    friend_push_enabled = Column(Boolean, default=True, server_default=true(), nullable=False)
    created_at = Column(DateTime, default=datetime.datetime.utcnow, nullable=False)

    user = relationship("User", back_populates="profile")
    focus_sessions = relationship("FocusSession", back_populates="profile", cascade="all, delete-orphan")
    equipped_theme = relationship("Item", foreign_keys=[equipped_theme_id])
