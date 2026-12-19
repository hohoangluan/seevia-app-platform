"""End-to-end request flow on real PostgreSQL, as an External API Client sees it.

phone registers -> glasses linked -> client POSTs a function -> delivery worker
pushes the command -> phone reports -> client reads the terminal status.
"""

from __future__ import annotations

import asyncio
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING, Any
from uuid import uuid4

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy import select, text, update

from app.actions import ACTION_ROUTES, ActionRoute
from app.adapters.device_events import DeviceEventAdapter
from app.application import create_app
from app.database import get_db_session
from app.models.device import Device
from app.models.enums import DeliveryState, RequestState
from app.models.glasses_device import GlassesDevice
from app.models.operation import Operation
from app.workers.delivery import DeliveryWorker
from app.workers.timeout import TimeoutWorker
from tests.helpers import DEVICE_TOKEN, PUBLIC_TOKEN, make_settings

if TYPE_CHECKING:
    from collections.abc import AsyncIterator

    from sqlalchemy.ext.asyncio import AsyncEngine, AsyncSession

    from app.config import Settings
    from app.database import AsyncSessionFactory

USER_ID = "user-flow"
PHONE_ID = "phone-flow"
GLASSES_ID = "glasses-flow"
PUBLIC = {"Authorization": f"Bearer {PUBLIC_TOKEN}"}
DEVICE = {"Authorization": f"Bearer {DEVICE_TOKEN}"}


async def _truncate(engine: AsyncEngine) -> None:
    async with engine.begin() as connection:
        await connection.execute(
            text("TRUNCATE TABLE operations, phone_contacts, devices, glasses_devices")
        )


@pytest.fixture
def flow_settings(test_database_url: str) -> Settings:
    """Return settings pointing at the integration-test database."""
    return make_settings(database_url=test_database_url)


@pytest.fixture
async def api(
    flow_settings: Settings,
    postgres_engine: AsyncEngine,
    postgres_session_factory: AsyncSessionFactory,
) -> AsyncIterator[AsyncClient]:
    """Client for an app wired to PostgreSQL, with one phone and one pair of glasses."""
    await _truncate(postgres_engine)
    app = create_app(flow_settings)

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with postgres_session_factory() as session:
            yield session

    app.dependency_overrides[get_db_session] = session_override
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
        registered = await client.post(
            "/api/v1/device/register",
            json={
                "user_id": USER_ID,
                "device_id": PHONE_ID,
                "platform": "android",
                "push_token": "push-token-flow",
            },
            headers=DEVICE,
        )
        assert registered.status_code == 200
        linked = await client.post(
            "/api/v1/device/glasses/link",
            json={"user_id": USER_ID, "device_id": GLASSES_ID},
            headers=DEVICE,
        )
        assert linked.status_code == 200
        yield client
    await _truncate(postgres_engine)


async def _status(api: AsyncClient, request_id: str) -> dict[str, Any]:
    response = await api.get(f"/api/v1/requests/{request_id}", headers=PUBLIC)
    assert response.status_code == 200
    data: dict[str, Any] = response.json()["data"]
    return data


def _report(request_id: str, **overrides: object) -> dict[str, Any]:
    report: dict[str, Any] = {
        "user_id": USER_ID,
        "device_id": PHONE_ID,
        "request_id": request_id,
        "action": "contact_call",
        "execution_state": "succeeded",
        "result": {"contact_found": True, "call_status": "calling"},
        "timestamp": datetime.now(UTC).isoformat(),
    }
    report.update(overrides)
    return report


async def _row(factory: AsyncSessionFactory, request_id: str) -> Operation:
    async with factory() as session:
        return (
            await session.execute(select(Operation).where(Operation.request_id == request_id))
        ).scalar_one()


async def test_request_runs_from_accept_to_succeeded(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Accept, deliver, report and read back a successful call."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Mẹ"}

    accepted = await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)
    assert accepted.status_code == 202
    assert accepted.json()["data"]["operation"] == "contact_call"
    assert (await _status(api, request_id))["request_state"] == "processing"
    assert (await _row(postgres_session_factory, request_id)).params == {"name": "Mẹ"}

    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1
    delivered = await _row(postgres_session_factory, request_id)
    assert delivered.delivery_state is DeliveryState.SENT
    assert delivered.device_id == PHONE_ID

    reported = await api.post("/api/v1/device/report", json=_report(request_id), headers=DEVICE)
    assert reported.status_code == 200
    assert reported.json()["data"] == {"request_id": request_id, "report_received": True}

    final = await _status(api, request_id)
    assert final["request_state"] == "succeeded"
    assert final["result"] == {"contact_found": True, "call_status": "calling"}
    assert final["error"] is None


async def test_failed_report_is_published_as_public_error(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """A device failure becomes the request's Public error."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Không có"}
    assert (await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)).is_success
    await DeliveryWorker(postgres_session_factory, flow_settings).run_once()

    error = {"code": "CONTACT_NOT_FOUND", "message": "No contact", "details": {"name": "Không có"}}
    failed = _report(request_id, execution_state="failed", result=None, error=error)
    assert (await api.post("/api/v1/device/report", json=failed, headers=DEVICE)).is_success

    final = await _status(api, request_id)
    assert final["request_state"] == "failed"
    assert final["result"] is None
    assert final["error"] == error


async def test_duplicate_request_reuses_operation_and_conflict_returns_409(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """A replay reuses the operation; a different payload with the same id is a 409."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "level": 40}

    first = await api.post("/api/v1/service/music/volume", json=body, headers=PUBLIC)
    replay = await api.post("/api/v1/service/music/volume", json=body, headers=PUBLIC)
    conflict = await api.post(
        "/api/v1/service/music/volume", json={**body, "level": 41}, headers=PUBLIC
    )

    assert first.status_code == replay.status_code == 202
    assert replay.json()["data"]["accepted_at"] == first.json()["data"]["accepted_at"]
    assert conflict.status_code == 409
    assert conflict.json()["error"]["code"] == "REQUEST_ID_CONFLICT"
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 0


async def test_music_play_sends_spotify_uri_and_replay_is_not_a_conflict(
    api: AsyncClient, postgres_session_factory: AsyncSessionFactory
) -> None:
    """The server adds a Spotify URI to the command without breaking idempotency."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "song": "Lạc trôi"}

    first = await api.post("/api/v1/service/music/play", json=body, headers=PUBLIC)
    replay = await api.post("/api/v1/service/music/play", json=body, headers=PUBLIC)

    assert first.status_code == replay.status_code == 202
    params = (await _row(postgres_session_factory, request_id)).params
    assert params == {"song": "Lạc trôi", "spotify_uri": "spotify:search:L%E1%BA%A1c%20tr%C3%B4i"}


async def test_unlinked_glasses_are_rejected_before_any_operation_exists(
    api: AsyncClient, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Unknown glasses get 404 and leave no operation behind."""
    request_id = str(uuid4())
    body = {"device_id": "glasses-unknown", "request_id": request_id}

    response = await api.post("/api/v1/service/location/get", json=body, headers=PUBLIC)

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "GLASSES_DEVICE_NOT_LINKED"
    async with postgres_session_factory() as session:
        count = (await session.execute(text("SELECT count(*) FROM operations"))).scalar()
    assert count == 0


@pytest.mark.parametrize(
    "overrides",
    [
        {"device_id": "phone-other"},
        {"user_id": "user-other"},
        {"action": "music_stop"},
    ],
    ids=["wrong-device", "wrong-user", "wrong-action"],
)
async def test_report_from_wrong_identity_is_rejected_and_changes_nothing(
    api: AsyncClient,
    flow_settings: Settings,
    postgres_session_factory: AsyncSessionFactory,
    overrides: dict[str, str],
) -> None:
    """Reports from another device, user or action are refused."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Mẹ"}
    assert (await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)).is_success
    await DeliveryWorker(postgres_session_factory, flow_settings).run_once()

    response = await api.post(
        "/api/v1/device/report", json=_report(request_id, **overrides), headers=DEVICE
    )

    assert response.status_code == 404
    assert (await _status(api, request_id))["request_state"] == "processing"


async def test_duplicate_report_is_accepted_but_a_different_one_conflicts(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """An exact report replay is fine; a different outcome is a 409."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Mẹ"}
    assert (await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)).is_success
    await DeliveryWorker(postgres_session_factory, flow_settings).run_once()

    report = _report(request_id)
    first = await api.post("/api/v1/device/report", json=report, headers=DEVICE)
    replay = await api.post("/api/v1/device/report", json=report, headers=DEVICE)
    other = await api.post(
        "/api/v1/device/report",
        json=_report(request_id, result={"contact_found": False}),
        headers=DEVICE,
    )

    assert first.status_code == replay.status_code == 200
    assert other.status_code == 409
    final = await _status(api, request_id)
    assert final["result"] == {"contact_found": True, "call_status": "calling"}


async def test_request_without_report_times_out_and_late_report_is_refused(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Silence past the deadline becomes timed_out, and a late report cannot change it."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Mẹ"}
    assert (await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)).is_success
    await DeliveryWorker(postgres_session_factory, flow_settings).run_once()
    async with postgres_session_factory() as session:
        await session.execute(
            update(Operation)
            .where(Operation.request_id == request_id)
            .values(expires_at=datetime.now(UTC) - timedelta(seconds=1))
        )
        await session.commit()

    assert await TimeoutWorker(postgres_session_factory, flow_settings).run_once() == 1
    late = await api.post("/api/v1/device/report", json=_report(request_id), headers=DEVICE)

    final = await _status(api, request_id)
    assert final["request_state"] == RequestState.TIMED_OUT.value
    assert final["error"]["code"] == "REPORT_TIMEOUT"
    assert late.status_code == 409


async def test_sms_read_accept_deliver_report(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Exercise the SMS action check constraints and the entire phone report path."""
    request_id = str(uuid4())
    requested_at = datetime.now(UTC)
    accepted = await api.post(
        "/api/v1/service/messages/sms/read",
        json={"device_id": GLASSES_ID, "request_id": request_id},
        headers=PUBLIC,
    )
    accepted_at = datetime.now(UTC)
    assert accepted.status_code == 202
    assert accepted.json()["data"]["operation"] == "sms_read"
    row = await _row(postgres_session_factory, request_id)
    assert row.action == "sms_read"
    assert row.params == {}
    deadline = timedelta(seconds=20)
    assert requested_at + deadline <= row.expires_at <= accepted_at + deadline
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1

    message = {
        "id": "1",
        "from": "Viettel",
        "text": "Tin mẫu",
        "received_at": "2026-12-09T01:00:00Z",
    }
    invalid = _report(request_id, action="sms_read", result={"messages": [message] * 21})
    rejected = await api.post("/api/v1/device/report", json=invalid, headers=DEVICE)
    assert rejected.status_code == 400
    assert rejected.json()["error"]["code"] == "INVALID_REQUEST"
    assert "Tin mẫu" not in rejected.text
    assert (await _status(api, request_id))["request_state"] == "processing"

    notification = {**message, "id": "app:1", "from": "Grab", "app": "Grab", "title": "Đơn hàng"}
    result = {"messages": [notification, message]}
    report = _report(request_id, action="sms_read", result=result)
    reported = await api.post("/api/v1/device/report", json=report, headers=DEVICE)
    assert reported.status_code == 200
    final = await _status(api, request_id)
    assert final["request_state"] == "succeeded"
    assert final["result"] == result


async def test_phone_message_event_uses_device_auth_and_pairing(
    api: AsyncClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Only metadata from an active paired phone reaches the glasses callback."""
    forwarded: list[dict[str, object]] = []

    async def capture(_adapter: DeviceEventAdapter, payload: dict[str, object]) -> None:
        forwarded.append(payload)

    monkeypatch.setattr(DeviceEventAdapter, "forward", capture)
    event = {"device_id": PHONE_ID, "type": "sms_received", "sender": "Mẹ", "number_tail": "768"}
    assert (await api.post("/api/v1/device/event", json=event)).status_code == 401
    rejected = await api.post(
        "/api/v1/device/event", json={**event, "text": "private"}, headers=DEVICE
    )
    assert rejected.status_code == 400
    assert rejected.json()["error"]["code"] == "INVALID_REQUEST"
    assert "private" not in rejected.text
    assert not forwarded
    accepted = await api.post("/api/v1/device/event", json=event, headers=DEVICE)
    assert accepted.status_code == 200
    assert accepted.json()["data"]["glasses_device_id"] == GLASSES_ID
    assert forwarded == [{**event, "device_id": GLASSES_ID}]


async def test_sms_read_from_other_glasses_reaches_only_its_owner_phone(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Glasses B reading SMS targets B's phone; A's phone cannot answer with its own inbox."""
    other_user, other_phone, other_glasses = "user-other", "phone-other", "glasses-other"
    registered = await api.post(
        "/api/v1/device/register",
        json={
            "user_id": other_user,
            "device_id": other_phone,
            "platform": "android",
            "push_token": "push-token-other",
        },
        headers=DEVICE,
    )
    assert registered.status_code == 200
    linked = await api.post(
        "/api/v1/device/glasses/link",
        json={"user_id": other_user, "device_id": other_glasses},
        headers=DEVICE,
    )
    assert linked.status_code == 200

    request_id = str(uuid4())
    accepted = await api.post(
        "/api/v1/service/messages/sms/read",
        json={"device_id": other_glasses, "request_id": request_id},
        headers=PUBLIC,
    )
    assert accepted.status_code == 202
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1
    row = await _row(postgres_session_factory, request_id)
    assert (row.user_id, row.device_id) == (other_user, other_phone)

    inbox = {
        "messages": [
            {"id": "a1", "from": "Mẹ", "text": "Tin của A", "received_at": "2026-12-09T01:00:00Z"}
        ]
    }
    leaked = _report(request_id, action="sms_read", result=inbox)
    response = await api.post("/api/v1/device/report", json=leaked, headers=DEVICE)
    assert response.status_code == 404
    status_after = await _status(api, request_id)
    assert status_after["request_state"] == "processing"
    assert "Tin của A" not in str(status_after)


async def test_walking_fix_requires_delivered_phone_and_active_glasses_pair(
    api: AsyncClient,
    flow_settings: Settings,
    postgres_session_factory: AsyncSessionFactory,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """One phone's GPS cannot be relayed to or stop a different glasses journey."""
    relayed = []

    async def relay(_self: DeviceEventAdapter, payload: dict[str, object]) -> bool:
        relayed.append(payload)
        return len(relayed) == 1

    monkeypatch.setattr(DeviceEventAdapter, "navigation_location", relay)
    navigation_id = str(uuid4())
    body = {
        "device_id": GLASSES_ID,
        "request_id": navigation_id,
        "provider": "self",
        "destination": {"address": "Chợ Bến Thành"},
    }
    accepted = await api.post("/api/v1/service/navigation/start", json=body, headers=PUBLIC)
    assert accepted.status_code == 202
    path = "/api/v1/device/navigation/location"
    captured_at = datetime.now(UTC).isoformat()
    fix = {
        "device_id": PHONE_ID,
        "navigation_id": navigation_id,
        "lat": 10.7769,
        "lng": 106.7009,
        "accuracy_m": 4.0,
        "captured_at": captured_at,
    }
    assert (await api.post(path, json=fix)).status_code == 401
    invalid = await api.post(path, json={**fix, "accuracy_m": -1}, headers=DEVICE)
    assert invalid.status_code == 400
    assert invalid.json()["error"]["code"] == "INVALID_REQUEST"
    assert (await api.post(path, json=fix, headers=DEVICE)).json()["data"] == {"active": False}
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1
    assert (await api.post(path, json={**fix, "device_id": "other-phone"}, headers=DEVICE)).json()[
        "data"
    ] == {"active": False}

    assert (await api.post(path, json=fix, headers=DEVICE)).json()["data"] == {"active": True}
    assert relayed[0] == {
        **fix,
        "device_id": GLASSES_ID,
        "captured_at": captured_at.replace("+00:00", "Z"),
    }
    report = _report(
        navigation_id,
        action="navigation_start",
        result={
            "navigation_id": navigation_id,
            "navigation_state": "navigating",
            "travel_mode": "walking",
            "destination": {"address": "Chợ Bến Thành", "lat": None, "lng": None},
        },
    )
    assert (await api.post("/api/v1/device/report", json=report, headers=DEVICE)).status_code == 200
    assert (await api.post(path, json=fix, headers=DEVICE)).json()["data"] == {"active": False}
    assert len(relayed) == 2

    unlink = await api.post(
        "/api/v1/device/glasses/unlink",
        json={"user_id": USER_ID},
        headers=DEVICE,
    )
    assert unlink.is_success
    assert (await api.post(path, json=fix, headers=DEVICE)).json()["data"] == {"active": False}
    assert len(relayed) == 2


@pytest.mark.parametrize("action", ["ride_quote", "ride_confirm"])
async def test_report_for_retired_action_is_rejected(api: AsyncClient, action: str) -> None:
    """A late Android report gets the permanent validation response."""
    response = await api.post(
        "/api/v1/device/report",
        json=_report(
            str(uuid4()),
            action=action,
            execution_state="failed",
            result=None,
            error={
                "code": "UNSUPPORTED_ACTION",
                "message": "Action is not supported",
                "details": {},
            },
        ),
        headers=DEVICE,
    )
    assert response.status_code == 400
    assert response.json()["error"]["code"] == "INVALID_REQUEST"


async def test_report_before_delivery_cannot_complete_an_operation(
    api: AsyncClient, flow_settings: Settings, postgres_session_factory: AsyncSessionFactory
) -> None:
    """Only the phone actually assigned by the delivery worker can complete the request."""
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, "name": "Mẹ"}
    assert (await api.post("/api/v1/service/contact/call", json=body, headers=PUBLIC)).is_success
    early = await api.post("/api/v1/device/report", json=_report(request_id), headers=DEVICE)
    assert early.status_code == 404
    assert early.json()["error"]["code"] == "REQUEST_NOT_FOUND"
    assert (await _status(api, request_id))["request_state"] == "processing"
    assert await DeliveryWorker(postgres_session_factory, flow_settings).run_once() == 1
    valid = await api.post("/api/v1/device/report", json=_report(request_id), headers=DEVICE)
    assert valid.status_code == 200
    assert (await _status(api, request_id))["request_state"] == "succeeded"


@pytest.mark.parametrize("entity", ["phone", "glasses"])
@pytest.mark.parametrize("same_owner", [False, True])
async def test_concurrent_registration_has_one_active_device(
    api: AsyncClient,
    postgres_session_factory: AsyncSessionFactory,
    entity: str,
    *,
    same_owner: bool,
) -> None:
    """Simultaneous first enrollments serialize by owner and by device ID."""
    endpoint = "/api/v1/device/register" if entity == "phone" else "/api/v1/device/glasses/link"

    async def register(index: int) -> int:
        body = {
            "user_id": "new-owner" if same_owner else f"new-owner-{index}",
            "device_id": f"new-device-{index}" if same_owner else "new-device",
        }
        if entity == "phone":
            body.update(platform="android", push_token="test-only")
        response = await api.post(endpoint, json=body, headers=DEVICE)
        return response.status_code

    async with asyncio.timeout(15):
        statuses = await asyncio.gather(register(1), register(2))
    assert sorted(statuses) == ([200, 200] if same_owner else [200, 409])
    model = Device if entity == "phone" else GlassesDevice
    async with postgres_session_factory() as session:
        active = await session.scalars(
            select(model.device_id).where(
                model.status == "active", model.user_id.like("new-owner%")
            )
        )
        assert len(active.all()) == 1


@pytest.mark.parametrize("route", ACTION_ROUTES, ids=lambda route: route.action.value)
async def test_all_action_routes_reach_only_the_assigned_phone(
    api: AsyncClient,
    flow_settings: Settings,
    postgres_session_factory: AsyncSessionFactory,
    route: ActionRoute,
) -> None:
    """Each route accepts once, delivers once and publishes only the assigned phone's report."""
    args: dict[str, dict[str, object]] = {
        "music_play": {"song": "Test", "spotify_uri": "spotify:search:Test"},
        "music_volume": {"level": 50},
        "navigation_start": {"destination": {"address": "Bưu điện"}},
        "navigation_stop": {"navigation_id": "demo"},
        "contact_call": {"name": "Mẹ"},
        "contact_sms": {"name": "Mẹ", "text": "Test"},
    }
    action = route.action.value
    request_id = str(uuid4())
    body = {"device_id": GLASSES_ID, "request_id": request_id, **args.get(action, {})}
    for _ in range(2):
        response = await api.post(route.path, json=body, headers=PUBLIC)
        assert response.status_code == 202
        assert response.json()["data"]["operation"] == action
    worker = DeliveryWorker(postgres_session_factory, flow_settings)
    assert await worker.run_once() == 1
    assert await worker.run_once() == 0
    sent = await _row(postgres_session_factory, request_id)
    assert sent.action is route.action
    assert sent.device_id == PHONE_ID
    assert sent.delivery_state is DeliveryState.SENT
    assert sent.params == args.get(action, {})
    error = {"code": "UNSUPPORTED_ACTION", "message": "Unsupported by test phone", "details": {}}
    report = _report(request_id, action=action, execution_state="failed", result=None, error=error)
    wrong = await api.post(
        "/api/v1/device/report", json={**report, "device_id": "other"}, headers=DEVICE
    )
    assert wrong.status_code == 404
    assert (await _status(api, request_id))["request_state"] == "processing"
    assert (await api.post("/api/v1/device/report", json=report, headers=DEVICE)).status_code == 200
    final = await _status(api, request_id)
    assert final["request_state"] == "failed"
    assert final["error"] == error
