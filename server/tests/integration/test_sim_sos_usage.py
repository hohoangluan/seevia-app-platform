"""The SIM SOS request, delivery, report, timeout and usage rollup on PostgreSQL."""

from __future__ import annotations

import json
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING
from uuid import uuid4

import pytest
from sqlalchemy import select

from app.models.usage import UsageEvent, UsageSos
from app.services.admin_stats import owner_stats, resolve_period, today_vn
from app.workers.delivery import DeliveryWorker
from app.workers.timeout import TimeoutWorker
from app.workers.usage_rollup import UsageRollupWorker
from tests.helpers import make_settings
from tests.integration.test_public_flow import (
    DEVICE,
    GLASSES_ID,
    PUBLIC,
    USER_ID,
    _report,
    api,  # noqa: F401
)
from tests.integration.usage_helpers import ID_KEY

if TYPE_CHECKING:
    from httpx import AsyncClient
    from sqlalchemy.ext.asyncio import AsyncSession

    from app.config import Settings
    from app.database import AsyncSessionFactory


@pytest.fixture
def flow_settings(test_database_url: str) -> Settings:
    """Enable statistics on the public flow fixture."""
    return make_settings(database_url=test_database_url, usage_id_key=ID_KEY)


async def _submit_sos(client: AsyncClient, request_id: str) -> None:
    accepted = await client.post(
        "/api/v1/service/emergency/call",
        json={"device_id": GLASSES_ID, "request_id": request_id},
        headers=PUBLIC,
    )
    assert accepted.status_code == 202
    assert accepted.json()["data"]["operation"] == "emergency_call"


@pytest.mark.usefixtures("db_session")
async def test_sim_sos_counts_success_failure_and_timeout_once(
    api: AsyncClient,  # noqa: F811 -- pytest fixture
    flow_settings: Settings,
    postgres_session_factory: AsyncSessionFactory,
) -> None:
    """Persist one pseudonymized statistics row per SOS, including retries and timeouts."""
    success, failed, lost = (uuid4() for _ in range(3))
    for request_id in (success, success, failed, lost):
        await _submit_sos(api, str(request_id))

    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 3
    ok = _report(str(success), action="emergency_call", result={"called": True})
    error = _report(
        str(failed),
        action="emergency_call",
        execution_state="failed",
        result=None,
        error={"code": "CALL_PERMISSION_DENIED", "message": "permission denied", "details": {}},
    )
    for report in (ok, ok, error):
        response = await api.post("/api/v1/device/report", json=report, headers=DEVICE)
        assert response.status_code == 200

    timeout = TimeoutWorker(postgres_session_factory, flow_settings)
    assert await timeout.run_once(now=datetime.now(UTC) + timedelta(hours=1)) == 1

    worker = UsageRollupWorker(postgres_session_factory, flow_settings)
    while await worker.run_once():
        pass
    today = today_vn()
    async with postgres_session_factory() as session:
        rows = {row.sos_id: row for row in (await session.scalars(select(UsageSos))).all()}
        events = (await session.scalars(select(UsageEvent))).all()
        stats = await owner_stats(
            session,
            resolve_period("custom", today, today),
            id_key=bytes.fromhex(ID_KEY),
            public_user_id=USER_ID,
        )
    assert set(rows) == {success, failed, lost}
    assert (rows[success].status, rows[success].error_code) == ("success", None)
    assert (rows[failed].status, rows[failed].error_code) == ("failed", "CALL_PERMISSION_DENIED")
    assert (rows[lost].status, rows[lost].error_code) == ("failed", "RESULT_TIMEOUT")
    assert all(row.owner_hash and row.device_hash for row in rows.values())
    assert len(events) == 6
    for event in events:
        assert event.type == "sos_state"
        assert event.body["channel"] == "sim"
        body = json.dumps(event.body)
        assert USER_ID not in body
        assert GLASSES_ID not in body
    assert stats["totals"]["sos"] == 3


async def test_other_actions_do_not_touch_sos(
    api: AsyncClient,  # noqa: F811 -- pytest fixture
    db_session: AsyncSession,
) -> None:
    """Location requests do not create an SOS statistics row."""
    response = await api.post(
        "/api/v1/service/location/get",
        json={"device_id": GLASSES_ID, "request_id": str(uuid4())},
        headers=PUBLIC,
    )
    assert response.status_code == 202
    assert not (await db_session.scalars(select(UsageSos))).all()
