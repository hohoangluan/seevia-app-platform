"""Transaction-scoped serialization of phone and glasses enrollment on PostgreSQL."""

from typing import Literal

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession


async def lock_pairing(
    session: AsyncSession,
    *,
    kind: Literal["phone", "glasses"],
    user_id: str,
    device_id: str | None = None,
) -> None:
    """Serialize switches by owner, then first registrations by hardware ID.

    FOR UPDATE cannot lock a missing row. Two requests can otherwise register
    two active devices or race the unique constraint on the very first insert.
    Advisory locks release with the caller's transaction, including on rollback.
    """
    keys = [f"{kind}:owner:{user_id}"]
    if device_id is not None:
        keys.append(f"{kind}:device:{device_id}")
    for key in keys:
        await session.execute(select(func.pg_advisory_xact_lock(func.hashtextextended(key, 0))))
