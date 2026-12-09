"""The old internet channel must not accept requests from older apps or glasses."""

import pytest
from httpx import AsyncClient

from tests.helpers import PUBLIC_TOKEN

_ID = "c6244b7d-8dc2-4b48-9afa-2d8c0a85225f"


@pytest.mark.parametrize(
    ("method", "path"),
    [
        ("POST", "/service/call/start"),
        ("POST", f"/service/call/{_ID}/answer"),
        ("POST", f"/service/call/{_ID}/hangup"),
        ("POST", "/calls"),
        ("GET", f"/calls/{_ID}"),
        ("POST", f"/calls/{_ID}/answer"),
        ("POST", f"/calls/{_ID}/reject"),
        ("POST", f"/calls/{_ID}/hangup"),
        ("POST", "/service/messages/send"),
        ("GET", "/service/messages/unread"),
        ("POST", f"/service/messages/{_ID}/read"),
        ("GET", "/messages"),
        ("POST", "/messages"),
        ("POST", "/service/emergency/start"),
        ("POST", f"/service/emergency/{_ID}/stop"),
    ],
)
async def test_retired_internet_route_returns_not_found(
    client: AsyncClient, method: str, path: str
) -> None:
    """Removing a route returns the ordinary HTTP 404 envelope."""
    response = await client.request(method, "/api/v1" + path)
    assert response.status_code == 404
    assert response.json() == {"detail": "Not Found"}


async def test_contacts_still_require_the_existing_scope(client: AsyncClient) -> None:
    """A service:execute token alone cannot list care contacts."""
    response = await client.get(
        "/api/v1/service/messages/contacts",
        params={"glasses_device_id": "glasses-1"},
        headers={"Authorization": f"Bearer {PUBLIC_TOKEN}"},
    )
    assert response.status_code == 403
    assert response.json() == {"detail": "FORBIDDEN"}
