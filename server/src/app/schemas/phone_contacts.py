"""Metadata-only phone address book sync."""

from datetime import datetime
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.schemas.common import TrimmedNonEmptyStr

NumberTail = Annotated[str, Field(pattern=r"^\*{3}[0-9]{3}$")]
ContactsHash = Annotated[str, Field(pattern=r"^[a-f0-9]{64}$")]
_MAX_NAME_DIGITS = 4


class PhoneContact(BaseModel):
    """One display name and the masked ends of its phone numbers."""

    model_config = ConfigDict(extra="forbid")

    name: Annotated[TrimmedNonEmptyStr, Field(max_length=160)]
    number_tails: list[NumberTail] = Field(max_length=100)
    emergency: bool = Field(
        default=False, description="The person the app calls for an emergency; sent only when true."
    )

    @field_validator("name")
    @classmethod
    def reject_phone_numbers(cls, name: str) -> str:
        """Keep imported number-only contacts and embedded numbers off the server."""
        if sum(char.isdecimal() for char in name) > _MAX_NAME_DIGITS:
            message = "Contact name contains too many digits"
            raise ValueError(message)
        return name


class PhoneContactsUpload(BaseModel):
    """Replace the registered phone's address book snapshot."""

    model_config = ConfigDict(extra="forbid")

    user_id: TrimmedNonEmptyStr
    device_id: TrimmedNonEmptyStr
    contacts: list[PhoneContact] = Field(max_length=10_000)
    hash: ContactsHash


class PhoneContactsReceipt(BaseModel):
    """Acknowledge the active snapshot without echoing sensitive data."""

    synced_at: datetime
    hash: ContactsHash


class PhoneContactsData(BaseModel):
    """Null contacts mean unsynced (null hash) or unchanged (matching hash)."""

    contacts: list[PhoneContact] | None = None
    synced_at: datetime | None = None
    hash: ContactsHash | None = None


class PhoneContactsSyncData(BaseModel):
    """A maintenance notification was handed to the transport."""

    requested: Literal[True] = True
