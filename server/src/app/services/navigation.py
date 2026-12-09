"""Authorize and relay ephemeral GPS updates to the session that requested them."""

from __future__ import annotations

from typing import TYPE_CHECKING

from app.actions import Action
from app.errors import DeviceEventForwardError
from app.models.enums import DeviceStatus, RequestState

if TYPE_CHECKING:
    from app.adapters.device_events import DeviceEventAdapter
    from app.repositories.device import DeviceRepository
    from app.repositories.glasses_device import GlassesDeviceRepository
    from app.repositories.operation import OperationRepository
    from app.schemas.device import NavigationLocationRequest


class NavigationLocationService:
    """Cross-check the delivery's phone and original glasses pairing."""

    def __init__(
        self,
        devices: DeviceRepository,
        glasses: GlassesDeviceRepository,
        operations: OperationRepository,
        adapter: DeviceEventAdapter,
    ) -> None:
        """Bind repositories and the VH adapter."""
        self._devices = devices
        self._glasses = glasses
        self._operations = operations
        self._adapter = adapter

    async def forward(self, fix: NavigationLocationRequest) -> bool:
        """Stop unknown, revoked or unpaired streams. Never persist GPS fixes."""
        operation = await self._operations.get_phone_operation(
            request_id=fix.navigation_id, device_id=fix.device_id
        )
        if (
            operation is None
            or operation.action is not Action.NAVIGATION_START
            or operation.params.get("provider") != "self"
            or operation.request_state not in (RequestState.PROCESSING, RequestState.SUCCEEDED)
        ):
            return False
        glasses_id = operation.params.get("glasses_device_id")
        if not isinstance(glasses_id, str):
            return False
        phone = await self._devices.get_by_device_id(fix.device_id)
        if (
            phone is None
            or phone.status is not DeviceStatus.ACTIVE
            or phone.user_id != operation.user_id
        ):
            return False
        if await self._glasses.get_active_user_id(glasses_id) != phone.user_id:
            return False
        payload = fix.model_dump(mode="json")
        payload["device_id"] = glasses_id
        try:
            return await self._adapter.navigation_location(payload)
        except Exception as exc:
            message = "Could not forward navigation location"
            raise DeviceEventForwardError(message) from exc
