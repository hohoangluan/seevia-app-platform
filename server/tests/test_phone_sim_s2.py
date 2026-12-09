"""Phone simulator coverage for the local inbox and media stream."""

import json
from pathlib import Path

from httpx import ASGITransport, AsyncClient, MockTransport, Request, Response
from scripts.phone_sim import DEFAULT_SCENARIO, PhoneSim, build_app


async def test_volume_moves_real_steps_and_reports_bounds(tmp_path: Path) -> None:
    """Round the relative step once and report the actual stream indices."""
    sim = PhoneSim(
        app_url="http://test",
        token="fixture",
        user_id="u",
        device_id="d",
        scenario=dict(DEFAULT_SCENARIO),
        log_path=tmp_path / "phone.jsonl",
    )
    try:
        for direction, before, after, level in (
            ("up", 9, 11, 73),
            ("down", 11, 9, 60),
            ("down", 9, 7, 47),
        ):
            ok, result = sim.execute("music_volume", {"direction": direction})
            assert ok
            assert result == {
                "volume_state": "changed",
                "level": level,
                "before_step": before,
                "after_step": after,
                "max_step": 15,
            }
        sim.execute("music_volume", {"level": 100})
        _, result = sim.execute("music_volume", {"direction": "up"})
        assert result["before_step"] == result["after_step"] == 15
    finally:
        await sim._http.aclose()  # noqa: SLF001


async def test_load_sms_and_app_notifications_into_running_sim(tmp_path: Path) -> None:
    """Replace inbox contents only after validating the complete new payload."""
    sim = PhoneSim(
        app_url="http://test",
        token="fixture",
        user_id="u",
        device_id="d",
        scenario=dict(DEFAULT_SCENARIO),
        log_path=tmp_path / "phone.jsonl",
    )
    body = {
        "messages": [
            {
                "id": "app",
                "text": "Tin app",
                "from": "Mẹ",
                "app": "Zalo",
                "received_at": "2026-12-09T00:00:02Z",
            },
            {"id": "sms", "text": "Tin SMS", "from": "Bố", "received_at": "2026-12-09T00:00:01Z"},
        ]
    }
    try:
        transport = ASGITransport(app=build_app(sim))
        async with AsyncClient(transport=transport, base_url="http://sim") as client:
            assert (await client.put("/inbox", json=body)).status_code == 403
            headers = {"X-Push-Token": "sim"}
            assert (await client.put("/inbox", json=body, headers=headers)).status_code == 200
            invalid = await client.put("/inbox", json={"messages": [{}]}, headers=headers)
            assert invalid.status_code == 422
            assert sim.execute("sms_read", {}) == (True, body)
            empty = await client.put("/inbox", json={"messages": []}, headers=headers)
            assert empty.status_code == 200
            assert sim.execute("sms_read", {}) == (True, {"messages": []})
    finally:
        await sim._http.aclose()  # noqa: SLF001


async def test_contacts_update_only_sends_masked_metadata_and_tail_disambiguates(
    tmp_path: Path,
) -> None:
    """The simulator uploads once per hash and selects only an exact name and tail."""
    seen = []

    def receive(request: Request) -> Response:
        assert request.method == "PUT"
        assert request.url.path == "/api/v1/device/contacts"
        seen.append(json.loads(request.content))
        return Response(200, json={"status": "ok"})

    sim = PhoneSim(
        app_url="http://test",
        token="fixture",
        user_id="u",
        device_id="d",
        scenario=dict(DEFAULT_SCENARIO),
        log_path=tmp_path / "phone.jsonl",
    )
    await sim._http.aclose()  # noqa: SLF001
    async with AsyncClient(transport=MockTransport(receive), base_url="http://test") as app:
        sim._http = app  # noqa: SLF001
        async with AsyncClient(
            transport=ASGITransport(app=build_app(sim)), base_url="http://sim"
        ) as client:
            book = {"Nam": ["0911111123", "0922222456"], "em iu": ["0900000101"]}
            headers = {"X-Push-Token": "sim"}
            assert (await client.put("/contacts", json=book)).status_code == 403
            assert (await client.put("/contacts", json=book, headers=headers)).status_code == 200
            assert (await client.put("/contacts", json=book, headers=headers)).status_code == 200
            assert len(seen) == 1
            assert seen[0]["contacts"] == [
                {"name": "Nam", "number_tails": ["***123", "***456"]},
                {"name": "em iu", "number_tails": ["***101"]},
            ]
            assert "0911111123" not in json.dumps(seen)
            assert sim.execute("contact_call", {"name": "em yêu"})[0] is False
            assert (
                sim.execute("contact_call", {"name": "Nam"})[1]["code"] == "MULTIPLE_CONTACTS_FOUND"
            )
            ok, result = sim.execute("contact_call", {"name": "Nam", "number_tail": "***456"})
            assert ok
            assert result["phone_number"] == "***456"
            assert (
                await client.put("/contacts", json={"Anh Bình": ["0900000107"]}, headers=headers)
            ).status_code == 200
            assert len(seen) == 2
            assert seen[1]["hash"] != seen[0]["hash"]
            assert sim.execute("contact_call", {"name": "Anh Bình"})[0] is True
