"""Phone simulator coverage for the local inbox and media stream."""

from pathlib import Path

from httpx import ASGITransport, AsyncClient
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
