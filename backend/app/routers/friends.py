import datetime
from typing import List, Optional
from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, status
from sqlalchemy.orm import Session
from sqlalchemy import desc

from app.database import SessionLocal, get_db
from app.errors import CodedHTTPException
from app.models.user import User
from app.models.profile import Profile
from app.models.friendship import Friendship
from app.models.session import FocusSession
from app.models.safety import UserBlock
from app.schemas.friendship import (
    FriendRequestByUserInput,
    FriendRequestInput,
    FriendProfileResponse,
    FriendStoryResponse,
)
from app.services.auth import get_current_user_and_profile
from app.services.friend_request_pushes import FRIEND_ACCEPTED, FRIEND_REQUEST, push_friend_request_event
from app.websockets.friends_manager import friends_manager

router = APIRouter(prefix="/api/friends", tags=["friends"])


def _queue_friend_push(background_tasks: BackgroundTasks, kind: str, recipient: Profile, sender: Profile) -> None:
    """Phone push for a friend request event ([SOC-09]), sent after the response."""
    if recipient.fcm_token:
        background_tasks.add_task(
            push_friend_request_event, kind, recipient.fcm_token, sender.id, sender.display_name, SessionLocal
        )


def canonical_pair(id1: str, id2: str) -> tuple[str, str]:
    return (id1, id2) if id1 < id2 else (id2, id1)

def get_blocked_user_ids(user_id: str, db: Session) -> set[str]:
    blocks = db.query(UserBlock).filter(
        (UserBlock.blocker_id == user_id) | (UserBlock.blocked_id == user_id)
    ).all()
    return {
        b.blocked_id if b.blocker_id == user_id else b.blocker_id
        for b in blocks
    }

def get_block_direction(my_id: str, target_id: str, db: Session) -> Optional[str]:
    if db.query(UserBlock).filter(
        (UserBlock.blocker_id == my_id) & (UserBlock.blocked_id == target_id)
    ).first():
        return "i_blocked"
    if db.query(UserBlock).filter(
        (UserBlock.blocker_id == target_id) & (UserBlock.blocked_id == my_id)
    ).first():
        return "blocked_by_target"
    return None

@router.post("/request")
async def send_friend_request(
    req: FriendRequestInput,
    background_tasks: BackgroundTasks,
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    target_tag = req.player_tag.strip().upper().lstrip("#")

    if not target_tag:
        raise CodedHTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            code="friend_code_empty",
            detail="Please enter a friend code.",
        )

    target = db.query(Profile).filter(Profile.player_tag == target_tag).first()
    if not target:
        raise CodedHTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            code="friend_code_not_found",
            detail="User not found. Please check the friend code.",
        )
    return await _request_friendship(target, profile, db, background_tasks)


@router.post("/request-user")
async def send_friend_request_to_user(
    req: FriendRequestByUserInput,
    background_tasks: BackgroundTasks,
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    """[SOC-10] "Add friend" on someone's card in the focus room, where only their user id is known.

    Room cards carry the server-checked user id (presence keys are namespaced by the
    authenticated user, [ROOM-04]), so the id cannot be spoofed. Same outcomes and codes as `/request`.
    """
    _, profile = user_and_profile
    target = db.query(Profile).filter(Profile.id == req.user_id.strip()).first()
    if not target:
        raise CodedHTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            code="friend_code_not_found",
            detail="User not found.",
        )
    return await _request_friendship(target, profile, db, background_tasks)


async def _request_friendship(target: Profile, profile: Profile, db: Session, background_tasks: BackgroundTasks):
    """Sends a friend request to [target], or accepts theirs if they already sent one ([SOC-02])."""
    my_id = profile.id
    if target.id == my_id:
        raise CodedHTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            code="friend_self",
            detail="You can't add yourself!",
        )

    block_dir = get_block_direction(my_id, target.id, db)
    if block_dir == "i_blocked":
        raise CodedHTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            code="friend_you_blocked",
            detail="You have blocked this user. Unblock them in Settings to add them.",
        )
    if block_dir == "blocked_by_target":
        raise CodedHTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            code="friend_unavailable",
            detail="Unable to send friend request to this user.",
        )

    u1, u2 = canonical_pair(my_id, target.id)
    existing = db.query(Friendship).filter(
        (Friendship.user_id_1 == u1) & (Friendship.user_id_2 == u2)
    ).first()

    if existing:
        if existing.status == "accepted":
            raise CodedHTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                code="friend_already_friends",
                detail="Already friends!",
            )
        if existing.requester_id == my_id:
            raise CodedHTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                code="friend_already_sent",
                detail="Request already sent!",
            )
        # Mutual auto-acceptance
        existing.status = "accepted"
        existing.accepted_at = datetime.datetime.utcnow()
        db.commit()
        await friends_manager.notify_friends_update(target.id, {
            "type": "request_accepted",
            "from_user_id": my_id,
        })
        await friends_manager.notify_friends_update(my_id, {
            "type": "request_accepted",
            "from_user_id": target.id,
        })
        # The other person sent the first request; they learn it was accepted.
        _queue_friend_push(background_tasks, FRIEND_ACCEPTED, recipient=target, sender=profile)
        return {"ok": True, "message": "Friend request accepted!", "result": "accepted"}

    new_friendship = Friendship(
        user_id_1=u1,
        user_id_2=u2,
        requester_id=my_id,
        status="pending"
    )
    db.add(new_friendship)
    db.commit()
    await friends_manager.notify_friends_update(target.id, {
        "type": "request_received",
        "from_user_id": my_id,
    })
    _queue_friend_push(background_tasks, FRIEND_REQUEST, recipient=target, sender=profile)
    return {"ok": True, "message": "Friend request sent!", "result": "sent"}

@router.post("/{sender_id}/accept")
async def accept_friend(
    sender_id: str,
    background_tasks: BackgroundTasks,
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    my_id = profile.id

    block_dir = get_block_direction(my_id, sender_id, db)
    if block_dir == "i_blocked":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You have blocked this user. Unblock them in Settings first."
        )
    if block_dir == "blocked_by_target":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Unable to accept this friend request."
        )

    u1, u2 = canonical_pair(my_id, sender_id)

    f = db.query(Friendship).filter(
        (Friendship.user_id_1 == u1) &
        (Friendship.user_id_2 == u2) &
        (Friendship.requester_id == sender_id) &
        (Friendship.status == "pending")
    ).first()

    if not f:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Friend request not found"
        )

    f.status = "accepted"
    f.accepted_at = datetime.datetime.utcnow()
    db.commit()
    await friends_manager.notify_friends_update(sender_id, {
        "type": "request_accepted",
        "from_user_id": my_id,
    })
    await friends_manager.notify_friends_update(my_id, {
        "type": "request_accepted",
        "from_user_id": sender_id,
    })
    requester = db.query(Profile).filter(Profile.id == sender_id).first()
    if requester is not None:
        _queue_friend_push(background_tasks, FRIEND_ACCEPTED, recipient=requester, sender=profile)
    return {"ok": True, "message": "Friend request accepted"}

@router.post("/{sender_id}/reject")
async def reject_friend(
    sender_id: str,
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    my_id = profile.id
    u1, u2 = canonical_pair(my_id, sender_id)

    db.query(Friendship).filter(
        (Friendship.user_id_1 == u1) &
        (Friendship.user_id_2 == u2) &
        (Friendship.requester_id == sender_id) &
        (Friendship.status == "pending")
    ).delete()
    db.commit()
    await friends_manager.notify_friends_update(sender_id, {
        "type": "request_rejected",
        "from_user_id": my_id,
    })
    await friends_manager.notify_friends_update(my_id, {
        "type": "request_rejected",
        "from_user_id": sender_id,
    })
    return {"ok": True, "message": "Friend request rejected"}

@router.delete("/{friend_id}")
async def unfriend(
    friend_id: str,
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    my_id = profile.id
    u1, u2 = canonical_pair(my_id, friend_id)

    db.query(Friendship).filter(
        (Friendship.user_id_1 == u1) &
        (Friendship.user_id_2 == u2) &
        (Friendship.status == "accepted")
    ).delete()
    db.commit()
    await friends_manager.notify_friends_update(friend_id, {
        "type": "friend_removed",
        "from_user_id": my_id,
    })
    await friends_manager.notify_friends_update(my_id, {
        "type": "friend_removed",
        "from_user_id": friend_id,
    })
    return {"ok": True, "message": "Friend removed"}

@router.get("", response_model=List[FriendStoryResponse])
def list_friends(
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    my_id = profile.id
    blocked_ids = get_blocked_user_ids(my_id, db)

    friendships = db.query(Friendship).filter(
        (Friendship.status == "accepted") &
        ((Friendship.user_id_1 == my_id) | (Friendship.user_id_2 == my_id))
    ).all()

    friends_data: List[FriendStoryResponse] = []
    for f in friendships:
        friend_id = f.user_id_2 if f.user_id_1 == my_id else f.user_id_1
        if friend_id in blocked_ids:
            continue

        friend_profile = db.query(Profile).filter(Profile.id == friend_id).first()
        if not friend_profile:
            continue

        latest_session = (
            db.query(FocusSession)
            .filter((FocusSession.user_id == friend_id) & (FocusSession.is_processed == True))
            .order_by(desc(FocusSession.end_time))
            .first()
        )

        friends_data.append(FriendStoryResponse(
            friend_id=friend_id,
            display_name=friend_profile.display_name,
            player_tag=friend_profile.player_tag,
            duration_minutes=latest_session.duration_minutes if latest_session else None,
            end_time=latest_session.end_time.isoformat() if latest_session and latest_session.end_time else None,
            last_task_text=latest_session.last_task_text if latest_session else None,
            accepted_at=f.accepted_at.isoformat() if f.accepted_at else None
        ))

    return friends_data

@router.get("/requests", response_model=List[FriendProfileResponse])
def list_incoming_requests(
    user_and_profile: tuple[User, Profile] = Depends(get_current_user_and_profile),
    db: Session = Depends(get_db)
):
    _, profile = user_and_profile
    my_id = profile.id
    blocked_ids = get_blocked_user_ids(my_id, db)

    pending = db.query(Friendship).filter(
        (Friendship.status == "pending") &
        (Friendship.requester_id != my_id) &
        ((Friendship.user_id_1 == my_id) | (Friendship.user_id_2 == my_id))
    ).all()

    requests_data: List[FriendProfileResponse] = []
    for f in pending:
        sender_id = f.requester_id
        if sender_id in blocked_ids:
            continue
        sender_profile = db.query(Profile).filter(Profile.id == sender_id).first()
        if sender_profile:
            requests_data.append(FriendProfileResponse(
                id=sender_profile.id,
                display_name=sender_profile.display_name,
                player_tag=sender_profile.player_tag
            ))

    return requests_data
