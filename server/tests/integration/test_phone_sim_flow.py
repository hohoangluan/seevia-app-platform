"""Public API through PostgreSQL, the webhook phone simulator and a local callback sink."""

from __future__ import annotations

import asyncio
import json
from typing import TYPE_CHECKING, Any
from uuid import uuid4

import httpx
import pytest
from scripts.phone_sim import DEFAULT_SCENARIO, PhoneSim, build_app

from app.actions import ACTION_ROUTES
from app.adapters.callback import CallbackAdapter
from app.adapters.delivery import WebhookDeliveryAdapter
from app.application import create_app
from app.workers.callback import CallbackWorker
from app.workers.delivery import DeliveryWorker
from tests.helpers import DEVICE_TOKEN, PUBLIC_TOKEN, make_settings

if TYPE_CHECKING:
    from pathlib import Path

    from app.database import AsyncSessionFactory


@pytest.mark.usefixtures("db_session")
async def test_phone_sim_reports_every_action_through_status_and_callback(
    postgres_session_factory: AsyncSessionFactory, test_database_url: str, tmp_path: Path
) -> None:
    """Exercise every success report without FCM, a SIM, an external API or a live socket."""
    settings = make_settings(
        database_url=test_database_url,
        callback_allowed_hosts="callback.invalid",
        callback_url="https://callback.invalid/test",
        callback_token="test-only",
        delivery_transport="webhook",
        delivery_webhook_url="http://phone.invalid/push",
    )
    app = create_app(settings)
    app.state.session_factory = postgres_session_factory
    transport = httpx.ASGITransport(app=app)
    phone = PhoneSim(
        app_url="http://app.invalid",
        user_id="sim-owner",
        device_id="sim-phone",
        token=DEVICE_TOKEN,
        scenario={**DEFAULT_SCENARIO, "delay_min": 0, "delay_max": 0, "emergency_delay": 0},
        log_path=tmp_path / "phone.jsonl",
    )
    await phone._http.aclose()  # noqa: SLF001
    reports: dict[str, dict[str, Any]] = {}

    def sink(request: httpx.Request) -> httpx.Response:
        request_id = request.headers["Idempotency-Key"]
        assert request_id not in reports
        assert request.headers["Authorization"] == "Bearer test-only"
        reports[request_id] = json.loads(request.content)["data"]
        return httpx.Response(200)

    async with (
        httpx.AsyncClient(
            transport=transport,
            base_url=phone.app_url,
            headers={"Authorization": f"Bearer {PUBLIC_TOKEN}"},
        ) as client,
        httpx.AsyncClient(
            transport=transport,
            base_url=phone.app_url,
            headers={"Authorization": f"Bearer {DEVICE_TOKEN}"},
        ) as mobile,
        httpx.AsyncClient(transport=httpx.MockTransport(sink)) as callback_sink,
    ):
        phone._http = mobile  # noqa: SLF001
        await phone.register()
        await phone.link_glasses("sim-glasses")
        delivery = DeliveryWorker(postgres_session_factory, settings)
        delivery._adapter = WebhookDeliveryAdapter(  # noqa: SLF001
            settings, transport=httpx.ASGITransport(app=build_app(phone))
        )
        callback = CallbackWorker(postgres_session_factory, settings)
        callback._adapter = CallbackAdapter(settings, callback_sink)  # noqa: SLF001
        params: dict[str, dict[str, object]] = {
            "music_play": {"song": "demo", "spotify_uri": "spotify:track:demo"},
            "music_volume": {"level": 50},
            "navigation_start": {"destination": {"address": "Bưu điện"}, "provider": "self"},
            "contact_call": {"name": "Mẹ"},
            "contact_sms": {"name": "Mẹ", "text": "Test"},
        }
        for route in ACTION_ROUTES:
            action = route.action.value
            phone.sc["incoming_call"] = True
            request_id = str(uuid4())
            body = {"device_id": "sim-glasses", "request_id": request_id, **params.get(action, {})}
            response = await client.post(route.path, json=body)
            assert response.status_code == 202
            assert await delivery.run_once() == 1
            async with asyncio.timeout(10):
                await asyncio.gather(*phone._tasks)  # noqa: SLF001
            status = (await client.get(response.json()["data"]["status_url"])).json()["data"]
            assert status["request_state"] == "succeeded", action
            assert await callback.run_once() == 1
            assert await callback.run_once() == 0
            assert reports[request_id]["operation"] == action
            assert reports[request_id]["result"] == status["result"]
            if action == "navigation_start":
                assert status["result"]["navigation_id"] == request_id
                params["navigation_stop"] = {"navigation_id": request_id}
        assert len(reports) == len(ACTION_ROUTES)
