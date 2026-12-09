"""Persistence for encrypted phone address books."""

from datetime import UTC, datetime

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.device import Device
from app.models.enums import DeviceStatus
from app.models.phone_contacts import PhoneContacts


class PhoneContactsRepository:
    """Read and replace a snapshot under the active phone's ownership."""

    def __init__(self, session: AsyncSession) -> None:
        """Use the caller's transaction."""
        self._session = session

    async def get(self, user_id: str) -> PhoneContacts | None:
        """Look up the user's snapshot only if its source phone is still active."""
        result = await self._session.execute(
            select(PhoneContacts)
            .join(Device, Device.device_id == PhoneContacts.device_id)
            .where(PhoneContacts.user_id == user_id, Device.status == DeviceStatus.ACTIVE)
        )
        return result.scalar_one_or_none()

    async def replace(
        self, *, user_id: str, device_id: str, hash_value: str, ciphertext: str
    ) -> PhoneContacts | None:
        """Lock the source registration and atomically replace changed content."""
        source = await self._session.scalar(
            select(Device.device_id)
            .where(
                Device.device_id == device_id,
                Device.user_id == user_id,
                Device.status == DeviceStatus.ACTIVE,
            )
            .with_for_update()
        )
        if source is None:
            return None
        existing = await self.get(user_id)
        if existing is not None and existing.device_id == device_id and existing.hash == hash_value:
            return existing
        values = {
            "device_id": device_id,
            "hash": hash_value,
            "ciphertext": ciphertext,
            "synced_at": datetime.now(UTC),
        }
        return await self._session.scalar(
            insert(PhoneContacts)
            .values(user_id=user_id, **values)
            .on_conflict_do_update(index_elements=[PhoneContacts.user_id], set_=values)
            .returning(PhoneContacts),
            execution_options={"populate_existing": True},
        )
