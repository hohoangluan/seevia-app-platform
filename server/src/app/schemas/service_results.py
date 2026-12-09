"""Public function result schemas sourced from the published contract."""

from enum import StrEnum
from typing import Literal, Self

from pydantic import BaseModel, ConfigDict, Field, model_validator

from app.schemas.common import AwareUtcDatetime, Latitude, Longitude, PhoneMessageApp


class PriceEstimate(BaseModel):
    """Provider ride-price estimate."""

    model_config = ConfigDict(extra="forbid")

    currency: str
    amount: float


class RideQuoteResult(BaseModel):
    """Final ride quote result."""

    model_config = ConfigDict(extra="forbid")

    quote_id: str
    product_type: str
    price_estimate: PriceEstimate
    eta_minutes: int
    expires_at: AwareUtcDatetime


class RideStatus(StrEnum):
    """Contract-defined ride confirmation states."""

    REQUESTED = "requested"
    CANCELLED = "cancelled"


class RideConfirmResult(BaseModel):
    """Final result for confirming or cancelling a ride quote."""

    model_config = ConfigDict(extra="forbid")

    quote_id: str
    ride_id: str | None
    ride_status: RideStatus

    @model_validator(mode="after")
    def validate_ride_id_for_status(self) -> Self:
        """Match ride ID presence to requested versus cancelled status."""
        if self.ride_status is RideStatus.REQUESTED and self.ride_id is None:
            message = "ride_id is required when ride_status is requested"
            raise ValueError(message)
        if self.ride_status is RideStatus.CANCELLED and self.ride_id is not None:
            message = "ride_id must be null when ride_status is cancelled"
            raise ValueError(message)
        return self


class MusicPlayResult(BaseModel):
    """Final result after starting music playback."""

    model_config = ConfigDict(extra="forbid")

    track_id: str
    title: str
    artist: str
    playback_state: Literal["playing"]
    volume: int


class MusicStopResult(BaseModel):
    """Final result after stopping music playback."""

    model_config = ConfigDict(extra="forbid")

    playback_state: Literal["stopped"]


class MusicMatchData(BaseModel):
    """Track URI when the catalog verified the title and requested artist."""

    spotify_uri: str | None


class MusicVolumeResult(BaseModel):
    """Final result after changing device volume."""

    model_config = ConfigDict(extra="forbid")

    volume_state: Literal["changed", "unchanged"]
    level: int = Field(ge=0, le=100)
    before_step: int | None = Field(default=None, ge=0, exclude_if=lambda value: value is None)
    after_step: int | None = Field(default=None, ge=0, exclude_if=lambda value: value is None)
    max_step: int | None = Field(default=None, gt=0, exclude_if=lambda value: value is None)

    @model_validator(mode="after")
    def validate_steps(self) -> Self:
        """Accept legacy Android reports, require consistent steps on new reports."""
        before, after, maximum = self.before_step, self.after_step, self.max_step
        if before is None and after is None and maximum is None and self.volume_state == "changed":
            return self
        if before is None or after is None or maximum is None or max(before, after) > maximum:
            message = "volume steps must describe the same device stream"
            raise ValueError(message)
        if (before == after) != (self.volume_state == "unchanged"):
            message = "volume_state must agree with the reported steps"
            raise ValueError(message)
        if self.level != (after * 100 + maximum // 2) // maximum:
            message = "level must describe the resulting step"
            raise ValueError(message)
        return self


class NavigationDestination(BaseModel):
    """Provider-normalized navigation destination."""

    model_config = ConfigDict(extra="forbid")

    address: str | None
    lat: Latitude | None
    lng: Longitude | None


class NavigationStartResult(BaseModel):
    """Final result after starting walking guidance."""

    model_config = ConfigDict(extra="forbid")

    navigation_id: str
    navigation_state: Literal["navigating"]
    travel_mode: Literal["walking"]
    destination: NavigationDestination


class NavigationStopResult(BaseModel):
    """Final result after stopping guidance."""

    model_config = ConfigDict(extra="forbid")

    navigation_id: str
    navigation_state: Literal["stopped"]


class EmergencyCycle(StrEnum):
    """Contract-defined stages in the emergency calling cycle."""

    CALLING_5MIN = "calling_5min"
    PAUSED_10MIN = "paused_10min"
    STOPPED = "stopped"


class EmergencyCallResult(BaseModel):
    """Emergency result without constraining the unresolved state enum."""

    model_config = ConfigDict(extra="forbid")

    emergency_state: str
    attempt: int
    answered: bool
    cycle: EmergencyCycle
    contact: str
    sms_sent: bool


class ContactCallResult(BaseModel):
    """Final result after calling one uniquely matched contact."""

    model_config = ConfigDict(extra="forbid")

    call_state: Literal["calling"]
    contact_name: str
    phone_number: str


class ContactSmsResult(BaseModel):
    """Final result after texting one uniquely matched contact."""

    model_config = ConfigDict(extra="forbid")

    contact_name: str
    sms_sent: Literal[True]


class SmsMessage(BaseModel):
    """One phone message, with the sender formatted for speech by the phone."""

    model_config = ConfigDict(extra="forbid")

    id: str
    sender: str = Field(alias="from")
    text: str = Field(max_length=1000)
    received_at: AwareUtcDatetime
    app: PhoneMessageApp | None = Field(default=None, exclude_if=lambda value: value is None)
    title: str | None = Field(default=None, max_length=160, exclude_if=lambda value: value is None)
    group: bool | None = Field(default=None, exclude_if=lambda value: value is None)
    number_tail: str | None = Field(
        default=None, pattern=r"^[0-9]{3,4}$", exclude_if=lambda value: value is None
    )


class SmsReadResult(BaseModel):
    """Recent unread SMS and app notifications ordered from newest to oldest."""

    model_config = ConfigDict(extra="forbid")

    messages: list[SmsMessage] = Field(max_length=20)

    @model_validator(mode="after")
    def validate_newest_first(self) -> Self:
        """Require descending timestamps while allowing ties."""
        for current, following in zip(self.messages, self.messages[1:], strict=False):
            if current.received_at < following.received_at:
                message = "SMS messages must be ordered newest first"
                raise ValueError(message)
        return self


class LocationGetResult(BaseModel):
    """Final result of a device location lookup."""

    model_config = ConfigDict(extra="forbid")

    lat: Latitude
    lng: Longitude
    address: str | None
    captured_at: AwareUtcDatetime


type ActionResult = (
    RideQuoteResult
    | RideConfirmResult
    | MusicPlayResult
    | MusicStopResult
    | MusicVolumeResult
    | NavigationStartResult
    | NavigationStopResult
    | EmergencyCallResult
    | ContactCallResult
    | ContactSmsResult
    | SmsReadResult
    | LocationGetResult
)
