"""Internal Android Device API schemas from the published contract."""

import re
from enum import StrEnum
from typing import Annotated, Literal, Self
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, JsonValue, model_validator

from app.actions import Action
from app.schemas.common import (
    AwareUtcDatetime,
    Latitude,
    Longitude,
    PhoneMessageApp,
    TrimmedNonEmptyStr,
)
from app.schemas.service_results import SmsReadResult

_PHONE_LIKE_DIGITS = 5
_INVALID_TAIL = "number_tail must contain exactly 3 or 4 digits"
_PHONE_LIKE_NAME = "caller name must not contain a phone number"
_CALLER_REQUIRED = "call_incoming requires caller"
_CALLER_FORBIDDEN = "Only call_incoming may include caller"
_SMS_METADATA_REQUIRED = "sms_received requires sender and number_tail only"
_APP_METADATA_REQUIRED = "App notifications require app and sender only"
_MESSAGE_METADATA_FORBIDDEN = "SIM call events must not include message metadata"


class DevicePlatform(StrEnum):
    """Platforms supported by the prototype Device API."""

    ANDROID = "android"


class DeviceRegisterRequest(BaseModel):
    """Register or update an Android device delivery token."""

    model_config = ConfigDict(extra="forbid")

    user_id: TrimmedNonEmptyStr
    device_id: TrimmedNonEmptyStr
    platform: Literal[DevicePlatform.ANDROID]
    push_token: TrimmedNonEmptyStr


class DeviceRegisterData(BaseModel):
    """Successful device registration result."""

    model_config = ConfigDict(extra="forbid")

    device_id: str
    registered: Literal[True] = True


class ExecutionState(StrEnum):
    """Terminal execution states reported by Android."""

    SUCCEEDED = "succeeded"
    FAILED = "failed"


class DeviceExecutionError(BaseModel):
    """Action execution error reported by the device."""

    model_config = ConfigDict(extra="forbid")

    code: str
    message: str
    details: dict[str, JsonValue]


class DeviceReportRequest(BaseModel):
    """Report the terminal outcome of a device action."""

    model_config = ConfigDict(extra="forbid")

    user_id: TrimmedNonEmptyStr
    device_id: TrimmedNonEmptyStr
    request_id: UUID
    action: Action
    execution_state: ExecutionState
    result: dict[str, JsonValue] | None = None
    error: DeviceExecutionError | None = None
    timestamp: AwareUtcDatetime

    @model_validator(mode="after")
    def validate_execution_payload(self) -> Self:
        """Match result and error presence to the reported execution state."""
        if self.execution_state is ExecutionState.SUCCEEDED and (
            self.result is None or self.error is not None
        ):
            message = "succeeded reports require a result and null error"
            raise ValueError(message)
        if self.execution_state is ExecutionState.FAILED and (
            self.result is not None or self.error is None
        ):
            message = "failed reports require null result and an error"
            raise ValueError(message)
        if self.action is Action.SMS_READ and self.result is not None:
            validated = SmsReadResult.model_validate(self.result)
            self.result = validated.model_dump(mode="json", by_alias=True, exclude_none=True)
        return self


class DeviceReportData(BaseModel):
    """Successful device report acknowledgement."""

    model_config = ConfigDict(extra="forbid")

    request_id: UUID
    report_received: Literal[True] = True


class IncomingCaller(BaseModel):
    """Caller identity after the phone has removed the full phone number."""

    model_config = ConfigDict(extra="forbid")

    contact_id: str | None = None
    name: str | None = None
    number_tail: str | None = None
    duplicate_name: bool = False

    @model_validator(mode="after")
    def enforce_privacy_boundary(self) -> Self:
        """Accept only a 3--4 digit tail and reject phone-like display names."""
        if self.number_tail is not None and not re.fullmatch(r"\d{3,4}", self.number_tail):
            raise ValueError(_INVALID_TAIL)
        if self.name is not None and len(re.sub(r"\D", "", self.name)) >= _PHONE_LIKE_DIGITS:
            raise ValueError(_PHONE_LIKE_NAME)
        return self


class DeviceEventRequest(BaseModel):
    """Spontaneous Android event; deliberately has no action request_id."""

    model_config = ConfigDict(extra="forbid")

    device_id: TrimmedNonEmptyStr
    type: Literal[
        "call_incoming", "call_ended", "sms_received", "app_message_received", "app_call_incoming"
    ]
    caller: IncomingCaller | None = None
    app: PhoneMessageApp | None = None
    sender: TrimmedNonEmptyStr | None = Field(default=None, max_length=160)
    number_tail: str | None = Field(default=None, pattern=r"^[0-9]{3,4}$")

    @model_validator(mode="after")
    def validate_event_metadata(self) -> Self:
        """Validate the metadata allowed for each event type."""
        if self.type == "call_incoming" and self.caller is None:
            raise ValueError(_CALLER_REQUIRED)
        if self.type != "call_incoming" and self.caller is not None:
            raise ValueError(_CALLER_FORBIDDEN)
        if self.sender is not None and len(re.sub(r"\D", "", self.sender)) >= _PHONE_LIKE_DIGITS:
            raise ValueError(_PHONE_LIKE_NAME)
        if self.type == "sms_received":
            if self.sender is None or self.number_tail is None or self.app is not None:
                raise ValueError(_SMS_METADATA_REQUIRED)
        elif self.type in {"app_message_received", "app_call_incoming"}:
            if self.app is None or self.sender is None or self.number_tail is not None:
                raise ValueError(_APP_METADATA_REQUIRED)
        elif any(value is not None for value in (self.app, self.sender, self.number_tail)):
            raise ValueError(_MESSAGE_METADATA_FORBIDDEN)
        return self


class DeviceEventData(BaseModel):
    """Acknowledgement after an event has reached the glasses server."""

    model_config = ConfigDict(extra="forbid")

    device_id: str
    glasses_device_id: str
    event_forwarded: Literal[True] = True


class NavigationLocationRequest(BaseModel):
    """An ephemeral fix from the phone executing a self-hosted navigation start."""

    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)

    device_id: TrimmedNonEmptyStr
    navigation_id: UUID
    lat: Latitude
    lng: Longitude
    accuracy_m: Annotated[float, Field(ge=0)]
    captured_at: AwareUtcDatetime


class NavigationLocationData(BaseModel):
    """If inactive, the phone must stop collecting GPS for this navigation ID."""

    active: bool
