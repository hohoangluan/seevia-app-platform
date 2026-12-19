"""Phone address books are writeable by their registered phone and scoped to its glasses."""

from __future__ import annotations

from typing import TYPE_CHECKING

from httpx import ASGITransport, AsyncClient
from sqlalchemy import text

from app.application import create_app
from app.database import get_db_session
from tests.helpers import DEVICE_TOKEN, PUBLIC_TOKEN, make_settings

if TYPE_CHECKING:
    from collections.abc import AsyncIterator

    from sqlalchemy.ext.asyncio import AsyncSession

DEVICE = {"Authorization": f"Bearer {DEVICE_TOKEN}"}
PUBLIC = {"Authorization": f"Bearer {PUBLIC_TOKEN}"}
PUT = "/api/v1/device/contacts"
GET = "/api/v1/service/phone-contacts"


async def test_phone_contacts_roundtrip(db_session: AsyncSession, test_database_url: str) -> None:
    """Validate ownership, ciphertext, duplicates, conditional reads, and an empty update."""
    app = create_app(
        make_settings(database_url=test_database_url, public_api_scopes={"calls:manage"})
    )

    async def session_override() -> AsyncIterator[AsyncSession]:
        yield db_session

    app.dependency_overrides[get_db_session] = session_override
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
        for suffix in ("a", "b"):
            user, phone, glasses = f"s8-{suffix}", f"phone-{suffix}", f"glasses-{suffix}"
            assert (
                await client.post(
                    "/api/v1/device/register",
                    headers=DEVICE,
                    json={
                        "user_id": user,
                        "device_id": phone,
                        "platform": "android",
                        "push_token": phone,
                    },
                )
            ).status_code == 200
            assert (
                await client.post(
                    "/api/v1/device/glasses/link",
                    headers=DEVICE,
                    json={"user_id": user, "device_id": glasses},
                )
            ).status_code == 200

        entries = [
            {"name": "em iu", "number_tails": ["***123"], "emergency": True},
            {"name": "Nam", "number_tails": ["***456"]},
        ]
        digest = "a" * 64
        body = {"user_id": "s8-a", "device_id": "phone-a", "contacts": entries, "hash": digest}
        assert (await client.put(PUT, json=body)).status_code == 401
        bad_owner = await client.put(PUT, headers=DEVICE, json={**body, "device_id": "phone-b"})
        assert bad_owner.status_code == 404
        bad_tail = {"name": "em iu", "number_tails": ["0901234567"]}
        bad = await client.put(PUT, headers=DEVICE, json={**body, "contacts": [bad_tail]})
        assert bad.status_code == 400
        assert "0901234567" not in bad.text
        saved = await client.put(PUT, headers=DEVICE, json=body)
        assert saved.status_code == 200
        assert (await client.put(PUT, headers=DEVICE, json=body)).json() == saved.json()

        params = {"glasses_device_id": "glasses-a"}
        assert (await client.get(GET, params=params, headers=DEVICE)).status_code == 401
        received = (await client.get(GET, params=params, headers=PUBLIC)).json()["data"]
        assert received["contacts"] == [
            entries[0],
            {"name": "Nam", "number_tails": ["***456"], "emergency": False},
        ]
        assert received["hash"] == body["hash"]
        assert received["synced_at"]
        sync = await client.post(GET + "/sync", params=params, headers=PUBLIC)
        assert sync.json() == {"status": "ok", "data": {"requested": True}}
        unchanged = await client.get(GET, params={**params, "known_hash": digest}, headers=PUBLIC)
        assert unchanged.json()["data"] == {**received, "contacts": None}
        other = await client.get(GET, params={"glasses_device_id": "glasses-b"}, headers=PUBLIC)
        assert other.json()["data"] == {"contacts": None, "synced_at": None, "hash": None}
        invalid = await client.get(GET, params={"glasses_device_id": "unknown"}, headers=PUBLIC)
        assert invalid.status_code == 404

        stored = (
            await db_session.execute(text("SELECT ciphertext FROM phone_contacts"))
        ).scalar_one()
        assert "em iu" not in stored
        assert "***123" not in stored

        assert (
            await client.put(
                PUT,
                headers=DEVICE,
                json={
                    **body,
                    "contacts": [],
                    "hash": "b" * 64,
                },
            )
        ).status_code == 200
        assert (await client.get(GET, params=params, headers=PUBLIC)).json()["data"][
            "contacts"
        ] == []
