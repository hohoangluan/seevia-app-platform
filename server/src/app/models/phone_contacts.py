"""Encrypted phone address book snapshot, one per owner."""

from datetime import datetime

from sqlalchemy import CHAR, DateTime, ForeignKey, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.database import Base


class PhoneContacts(Base):
    """Persist private contact metadata from the active phone."""

    __tablename__ = "phone_contacts"

    user_id: Mapped[str] = mapped_column(String, primary_key=True)
    device_id: Mapped[str] = mapped_column(
        ForeignKey("devices.device_id", ondelete="CASCADE"), nullable=False, index=True
    )
    ciphertext: Mapped[str] = mapped_column(Text, nullable=False)
    hash: Mapped[str] = mapped_column(CHAR(64), nullable=False)
    synced_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
