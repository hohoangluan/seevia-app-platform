"""Forward spontaneous Android events to the glasses server."""

from __future__ import annotations

from typing import TYPE_CHECKING
from urllib.parse import urlsplit, urlunsplit

import httpx

from app.adapters.callback import validate_callback_url

if TYPE_CHECKING:
    from app.config import Settings


class DeviceEventAdapter:
    """Use the configured callback origin/token but a request-id-free endpoint."""

    def __init__(self, settings: Settings, client: httpx.AsyncClient | None = None) -> None:
        """Bind validated settings and an optional reusable HTTP client."""
        self._settings = settings
        self._client = client

    async def forward(self, payload: dict[str, object]) -> None:
        """POST one privacy-filtered event to the glasses server."""
        await self._post("/internal/device-events", payload, timeout_seconds=5.0)

    async def navigation_location(self, payload: dict[str, object]) -> bool:
        """Forward one fix without queuing or retrying old positions."""
        response = await self._post("/internal/navigation/location", payload, timeout_seconds=2.0)
        active = response.json()["data"]["active"]
        if not isinstance(active, bool):
            message = "invalid navigation callback response"
            raise TypeError(message)
        return active

    async def _post(
        self, path: str, payload: dict[str, object], *, timeout_seconds: float
    ) -> httpx.Response:
        if self._settings.callback_url is None or self._settings.callback_token is None:
            message = "callback endpoint is not configured"
            raise RuntimeError(message)

        parsed = urlsplit(str(self._settings.callback_url))
        url = urlunsplit((parsed.scheme, parsed.netloc, path, "", ""))
        allowed_hosts = [
            host.strip()
            for host in (self._settings.callback_allowed_hosts or "").split(",")
            if host.strip()
        ]
        validate_callback_url(url, allowed_hosts)
        headers = {
            "Authorization": f"Bearer {self._settings.callback_token.get_secret_value()}",
            "Content-Type": "application/json",
        }
        client = self._client or httpx.AsyncClient(timeout=timeout_seconds)
        close_client = self._client is None
        try:
            response = await client.post(url, json=payload, headers=headers)
            response.raise_for_status()
            return response
        finally:
            if close_client:
                await client.aclose()
