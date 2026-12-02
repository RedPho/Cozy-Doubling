import datetime
from sqlalchemy import Column, String, Integer, DateTime, ForeignKey
from app.database import Base


class CafeSeat(Base):
    """A user's "Save me a seat" for one café hour. Rows are deleted a day after that hour."""
    __tablename__ = "cafe_seats"

    user_id = Column(String, ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    # Naive UTC start of the café hour this seat is for.
    hour_start = Column(DateTime, primary_key=True, index=True)
    created_at = Column(DateTime, default=datetime.datetime.utcnow, nullable=False)


class CafeStamp(Base):
    """One loyalty stamp: this person focused long enough at the table during this café hour.

    The primary key is the "one stamp per hour" guarantee, however many sessions or requests race.
    Kept for the life of the account (the card count is built from it); deleted with the account.
    """
    __tablename__ = "cafe_stamps"

    user_id = Column(String, ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    # Naive UTC start of the café hour the stamp is for.
    hour_start = Column(DateTime, primary_key=True)
    created_at = Column(DateTime, default=datetime.datetime.utcnow, nullable=False)


class CafePush(Base):
    """One row per (café hour, push kind). The primary key is the "never twice" guarantee:
    a push is only sent by whoever manages to insert its row first."""
    __tablename__ = "cafe_pushes"

    hour_start = Column(DateTime, primary_key=True)
    kind = Column(String(16), primary_key=True)  # "heads_up" or "opening"
    claimed_at = Column(DateTime, nullable=False)
    # Devices FCM accepted the push for; NULL while sending (or if the server died mid-send).
    recipients = Column(Integer, nullable=True)
