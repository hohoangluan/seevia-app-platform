"""Phone address book synchronization and paired-glasses lookup."""

import base64
import hashlib

from cryptography.fernet import Fernet
from pydantic import TypeAdapter
from sqlalchemy.ext.asyncio import AsyncSession

from app.adapters.delivery import DeliveryOutcomeStatus, request_contacts_sync
from app.config import Settings
from app.errors import ContactsSyncDeliveryError, DeviceNotFoundError, GlassesDeviceNotLinkedError
from app.repositories.device import DeviceRepository
from app.repositories.glasses_device import GlassesDeviceRepository
from app.repositories.phone_contacts import PhoneContactsRepository
from app.schemas.phone_contacts import (
    PhoneContact,
    PhoneContactsData,
    PhoneContactsReceipt,
    PhoneContactsUpload,
)

_CONTACTS = TypeAdapter(list[PhoneContact])


class PhoneContactsService:
    """Encrypt uploaded metadata and resolve reads through the glasses pairing."""

    def __init__(self, session: AsyncSession, settings: Settings) -> None:
        """Bind the request transaction and derive an address-book encryption key."""
        self._session = session
        self._settings = settings
        self._books = PhoneContactsRepository(session)
        key = settings.field_encryption_key.get_secret_value().encode()
        self._cipher = Fernet(
            base64.urlsafe_b64encode(hashlib.sha256(b"seevia/phone-contacts/v1\0" + key).digest())
        )

    async def replace(self, body: PhoneContactsUpload) -> PhoneContactsReceipt:
        """Reject uploads from unregistered, inactive or other owners' phones."""
        snapshot = await self._books.replace(
            user_id=body.user_id,
            device_id=body.device_id,
            hash_value=body.hash,
            ciphertext=self._cipher.encrypt(
                _CONTACTS.dump_json(body.contacts, exclude_defaults=True)
            ).decode("ascii"),
        )
        if snapshot is None:
            message = "Active Android device not found for this owner"
            raise DeviceNotFoundError(message)
        receipt = PhoneContactsReceipt(synced_at=snapshot.synced_at, hash=snapshot.hash)
        await self._session.commit()
        return receipt

    async def _owner(self, glasses_device_id: str) -> str:
        user_id = await GlassesDeviceRepository(self._session).get_active_user_id(glasses_device_id)
        if user_id is None:
            message = "No active glasses pairing for this device"
            raise GlassesDeviceNotLinkedError(message)
        return user_id

    async def for_glasses(
        self, glasses_device_id: str, known_hash: str | None
    ) -> PhoneContactsData:
        """Resolve the owner exclusively from the active glasses pairing."""
        user_id = await self._owner(glasses_device_id)
        snapshot = await self._books.get(user_id)
        if snapshot is None:
            return PhoneContactsData()
        contacts = None
        if known_hash != snapshot.hash:
            contacts = _CONTACTS.validate_json(self._cipher.decrypt(snapshot.ciphertext.encode()))
        return PhoneContactsData(
            contacts=contacts, synced_at=snapshot.synced_at, hash=snapshot.hash
        )

    async def request_sync(self, glasses_device_id: str) -> None:
        """Ask the owner's active phone to sync without waiting for the upload."""
        user_id = await self._owner(glasses_device_id)
        device = await DeviceRepository(self._session).get_latest_active_device(user_id)
        if device is None:
            message = "Active Android device not found for this owner"
            raise DeviceNotFoundError(message)
        snapshot = await self._books.get(user_id)
        known = (
            snapshot.hash
            if snapshot is not None and snapshot.device_id == device.device_id
            else None
        )
        push_token = device.push_token_ciphertext
        await self._session.commit()
        result = await request_contacts_sync(self._settings, push_token, known)
        if result.status is not DeliveryOutcomeStatus.SENT:
            message = "Could not request an address book refresh"
            raise ContactsSyncDeliveryError(message)
