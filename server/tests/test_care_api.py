"""PostgreSQL-backed tests for care links: invite/accept flow and the glasses contacts API."""

from __future__ import annotations

import logging
import re
from typing import TYPE_CHECKING
from uuid import uuid4

import pytest

from app.repositories.glasses_device import GlassesDeviceRepository
from app.repositories.user import UserRepository
from tests.helpers import PUBLIC_TOKEN, make_settings

if TYPE_CHECKING:
    from httpx import AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession

    from app.config import Settings


async def _session(
    client: AsyncClient, caplog: pytest.LogCaptureFixture, phone: str
) -> dict[str, str]:
    """Register + verify ``phone`` and return its Bearer headers."""
    caplog.clear()
    with caplog.at_level(logging.INFO, logger="app.api.auth"):
        reg = await client.post(
            "/api/v1/auth/register", json={"phone_number": phone, "password": "correct-horse"}
        )
    assert reg.status_code == 200, reg.text
    otp = re.search(rf"Demo OTP for {re.escape(phone)}: (\d{{6}})", caplog.text)
    assert otp is not None
    ver = await client.post(
        "/api/v1/auth/otp/verify", json={"phone_number": phone, "otp_code": otp.group(1)}
    )
    assert ver.status_code == 200, ver.text
    return {"Authorization": f"Bearer {ver.json()['data']['access_token']}"}


async def _link(
    client: AsyncClient,
    owner: dict[str, str],
    relative: dict[str, str],
    spec: tuple[str, str, list[str]],
) -> str:
    """Owner invites ``spec`` = (phone, name, aliases); relative accepts; return the link id."""
    phone, name, aliases = spec
    inv = await client.post(
        "/api/v1/care/invite",
        json={"phone_number": phone, "display_name": name, "aliases": aliases},
        headers=owner,
    )
    assert inv.status_code == 200, inv.text
    link_id = str(inv.json()["data"]["id"])
    acc = await client.post(f"/api/v1/care/{link_id}/accept", headers=relative)
    assert acc.status_code == 200, acc.text
    return link_id


async def test_invite_accept_flow(db_client: AsyncClient, caplog: pytest.LogCaptureFixture) -> None:
    """Mời -> pending; chỉ người thân được chấp nhận; sau đó active, cả hai vai đều thấy."""
    owner = await _session(db_client, caplog, "0941000001")
    relative = await _session(db_client, caplog, "0941000002")
    stranger = await _session(db_client, caplog, "0941000003")

    # Số chưa đăng ký -> 404 USER_NOT_FOUND.
    missing = await db_client.post(
        "/api/v1/care/invite",
        json={"phone_number": "0941999999", "display_name": "Ai đó"},
        headers=owner,
    )
    assert missing.status_code == 404
    assert missing.json()["error"]["code"] == "USER_NOT_FOUND"

    invite = await db_client.post(
        "/api/v1/care/invite",
        json={"phone_number": "0941000002", "display_name": "Mẹ", "emergency": True},
        headers=owner,
    )
    assert invite.status_code == 200, invite.text
    link = invite.json()["data"]
    assert link["status"] == "pending"
    assert link["role"] == "owner"

    # Mời lại cùng cặp -> 409; chủ kính / người lạ không chấp nhận hộ được.
    again = await db_client.post(
        "/api/v1/care/invite",
        json={"phone_number": "0941000002", "display_name": "Mẹ"},
        headers=owner,
    )
    assert again.status_code == 409
    for headers in (owner, stranger):
        denied = await db_client.post(f"/api/v1/care/{link['id']}/accept", headers=headers)
        assert denied.status_code == 404

    accepted = await db_client.post(f"/api/v1/care/{link['id']}/accept", headers=relative)
    assert accepted.status_code == 200
    assert accepted.json()["data"]["status"] == "active"
    assert accepted.json()["data"]["role"] == "relative"

    for headers, role in ((owner, "owner"), (relative, "relative")):
        listed = await db_client.get("/api/v1/care/links", headers=headers)
        assert [(x["id"], x["role"]) for x in listed.json()["data"]["links"]] == [
            (link["id"], role)
        ]
    assert (await db_client.get("/api/v1/care/links", headers=stranger)).json()["data"][
        "links"
    ] == []

    patched = await db_client.patch(
        f"/api/v1/care/{link['id']}", json={"aliases": ["má"], "priority": 2}, headers=owner
    )
    assert patched.json()["data"]["aliases"] == ["má"]
    assert (
        await db_client.patch(f"/api/v1/care/{link['id']}", json={"priority": 1}, headers=relative)
    ).status_code == 404

    revoked = await db_client.delete(f"/api/v1/care/{link['id']}", headers=relative)
    assert revoked.json()["data"]["status"] == "revoked"
    listed = await db_client.get("/api/v1/care/links", headers=owner)
    assert listed.json()["data"]["links"] == []


@pytest.fixture
def settings() -> Settings:
    """Keep the public token scope used by VH for its contacts request."""
    return make_settings(public_api_scopes={"service:execute", "requests:read", "calls:manage"})


async def test_glasses_contacts_keep_owner_scope_priority_and_aliases(
    db_client: AsyncClient, db_session: AsyncSession, caplog: pytest.LogCaptureFixture
) -> None:
    """The list contains only active relationships of the paired owner and no phone numbers."""
    owner = await _session(db_client, caplog, "0942000001")
    mother = await _session(db_client, caplog, "0942000002")
    father = await _session(db_client, caplog, "0942000003")
    other = await _session(db_client, caplog, "0942000004")
    users = UserRepository(db_session)
    owner_user = await users.get_by_phone("0942000001")
    other_user = await users.get_by_phone("0942000004")
    assert owner_user is not None
    assert other_user is not None
    owner_id, other_id = owner_user.public_user_id, other_user.public_user_id
    glasses, other_glasses = f"s6-{uuid4()}", f"s6-{uuid4()}"
    glasses_repo = GlassesDeviceRepository(db_session)
    await glasses_repo.link(user_id=owner_id, device_id=glasses)
    await glasses_repo.link(user_id=other_id, device_id=other_glasses)
    await db_session.commit()

    mother_link = await _link(db_client, owner, mother, ("0942000002", "Mẹ", ["má"]))
    await _link(db_client, owner, father, ("0942000003", "Bố", ["ba"]))
    await _link(db_client, other, mother, ("0942000002", "Mẹ bên kia", []))
    assert (
        await db_client.post(
            "/api/v1/care/invite",
            json={"phone_number": "0942000004", "display_name": "Đang chờ"},
            headers=owner,
        )
    ).status_code == 200
    assert (
        await db_client.patch(f"/api/v1/care/{mother_link}", json={"priority": 2}, headers=owner)
    ).status_code == 200

    path = "/api/v1/service/messages/contacts"
    query = {"glasses_device_id": glasses}
    auth = {"Authorization": f"Bearer {PUBLIC_TOKEN}"}
    assert (await db_client.get(path, params=query)).status_code == 401
    assert (await db_client.get(path, headers=auth)).status_code == 400

    expected = [
        {"display_name": "Bố", "aliases": ["ba"]},
        {"display_name": "Mẹ", "aliases": ["má"]},
    ]
    for params in (query, {**query, "user_id": owner_id}):
        response = await db_client.get(path, params=params, headers=auth)
        assert response.status_code == 200
        assert response.json() == {"status": "ok", "data": {"contacts": expected}}

    for params in (
        {**query, "user_id": other_id},
        {"glasses_device_id": other_glasses, "user_id": owner_id},
        {"glasses_device_id": "unpaired"},
    ):
        response = await db_client.get(path, params=params, headers=auth)
        assert response.status_code == 404
        assert response.json()["error"] == {
            "code": "GLASSES_DEVICE_NOT_LINKED",
            "message": "No active glasses pairing found for this account",
            "details": {"device_id": params["glasses_device_id"]},
        }

    assert (await db_client.delete(f"/api/v1/care/{mother_link}", headers=owner)).status_code == 200
    response = await db_client.get(path, params=query, headers=auth)
    assert response.json()["data"]["contacts"] == expected[:1]
