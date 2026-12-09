"""Internal Device contract-only routers for OpenAPI generation."""

from typing import Never

from fastapi import APIRouter, Depends, status
from fastapi.security import HTTPBearer

from app.errors import VALIDATION_ERROR_RESPONSES
from app.schemas.common import ErrorResponse, OkResponse
from app.schemas.device import (
    DeviceEventData,
    DeviceEventRequest,
    DeviceRegisterData,
    DeviceRegisterRequest,
    DeviceReportData,
    DeviceReportRequest,
    NavigationLocationData,
    NavigationLocationRequest,
)
from app.schemas.glasses import (
    GlassesLinkData,
    GlassesLinkRequest,
    GlassesUnlinkData,
    GlassesUnlinkRequest,
)
from app.schemas.phone_contacts import PhoneContactsReceipt, PhoneContactsUpload

device_bearer = HTTPBearer(scheme_name="DeviceBearerAuth")
router = APIRouter(dependencies=[Depends(device_bearer)])


def _contract_only() -> Never:
    """Prevent contract-only handlers from being used as runtime behavior."""
    raise NotImplementedError


@router.post(
    "/api/v1/device/register",
    response_model=OkResponse[DeviceRegisterData],
    status_code=status.HTTP_200_OK,
)
async def register_device(_request: DeviceRegisterRequest) -> Never:
    """Describe the Android device registration endpoint contract."""
    _contract_only()


@router.post(
    "/api/v1/device/report",
    response_model=OkResponse[DeviceReportData],
    status_code=status.HTTP_200_OK,
)
async def report_device_result(_request: DeviceReportRequest) -> Never:
    """Describe the Android device report endpoint contract."""
    _contract_only()


@router.post(
    "/api/v1/device/event",
    response_model=OkResponse[DeviceEventData],
    status_code=status.HTTP_200_OK,
)
async def post_device_event(_request: DeviceEventRequest) -> Never:
    """Describe the spontaneous Android event endpoint contract."""
    _contract_only()


@router.post(
    "/api/v1/device/glasses/link",
    response_model=OkResponse[GlassesLinkData],
    status_code=status.HTTP_200_OK,
)
async def link_glasses_device(_request: GlassesLinkRequest) -> Never:
    """Describe the glasses pairing endpoint contract."""
    _contract_only()


@router.post(
    "/api/v1/device/glasses/unlink",
    response_model=OkResponse[GlassesUnlinkData],
    status_code=status.HTTP_200_OK,
)
async def unlink_glasses_device(_request: GlassesUnlinkRequest) -> Never:
    """Describe the glasses unpairing endpoint contract."""
    _contract_only()


@router.put("/api/v1/device/contacts", response_model=OkResponse[PhoneContactsReceipt])
async def replace_phone_contacts(_request: PhoneContactsUpload) -> Never:
    """Replace the active Android phone's address book metadata."""
    _contract_only()


@router.post(
    "/api/v1/device/navigation/location",
    response_model=OkResponse[NavigationLocationData],
    responses={
        **VALIDATION_ERROR_RESPONSES,
        401: {"description": "Invalid device bearer token"},
        503: {"model": ErrorResponse, "description": "Navigation callback unavailable"},
    },
)
async def post_navigation_location(_request: NavigationLocationRequest) -> Never:
    """Forward an ephemeral GPS update and indicate whether the stream remains active."""
    _contract_only()
