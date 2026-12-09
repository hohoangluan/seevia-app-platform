"""Contract and simulator coverage for reading SMS."""

from __future__ import annotations

from datetime import UTC
from typing import TYPE_CHECKING

import pytest
from pydantic import ValidationError
from scripts.phone_sim import DEFAULT_SCENARIO, PhoneSim

from app.schemas.service_results import SmsReadResult

if TYPE_CHECKING:
    from pathlib import Path

MESSAGE = {"id": "1", "from": "Viettel", "text": "Tin mẫu", "received_at": "2026-12-09T01:00:00Z"}


def test_sms_read_result_accepts_empty_inbox_and_utc() -> None:
    """Empty inbox is successful, and each sender uses the wire alias."""
    assert SmsReadResult.model_validate({"messages": []}).messages == []
    result = SmsReadResult.model_validate({"messages": [MESSAGE]})
    assert result.messages[0].received_at.tzinfo is UTC
    assert result.model_dump(mode="json", by_alias=True) == {"messages": [MESSAGE]}


@pytest.mark.parametrize(
    "messages",
    [
        [MESSAGE | {"text": "x" * 1001}],
        [MESSAGE | {"received_at": "2026-12-09T01:00:00"}],
        [MESSAGE | {"received_at": "2026-12-09T00:59:00Z"}, MESSAGE],
    ],
)
def test_sms_read_result_rejects_out_of_contract_messages(messages: list[dict[str, str]]) -> None:
    """Reject long bodies, naive timestamps and oldest-first reports."""
    with pytest.raises(ValidationError):
        SmsReadResult.model_validate({"messages": messages})


async def test_phone_sim_sms_read(tmp_path: Path) -> None:
    """Simulate inbox success and denied permission without a handset."""
    sim = PhoneSim(
        app_url="http://test",
        token="test",
        user_id="sim",
        device_id="sim",
        scenario=DEFAULT_SCENARIO | {"sms_messages": [MESSAGE]},
        log_path=tmp_path / "sim.jsonl",
    )
    try:
        assert sim.execute("sms_read", {}) == (True, {"messages": [MESSAGE]})
        sim.sc["capabilities"] = {"read_sms": False}
        ok, error = sim.execute("sms_read", {})
        assert not ok
        assert error["code"] == "SMS_READ_PERMISSION_DENIED"
    finally:
        await sim._http.aclose()  # noqa: SLF001
