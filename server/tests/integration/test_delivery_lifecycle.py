"""Exercise failed deliveries, stale leases and callback retries on real PostgreSQL."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING
from unittest.mock import AsyncMock

import pytest

from app.adapters.callback import CallbackAdapter, CallbackOutcome, CallbackOutcomeStatus
from app.adapters.delivery import DeliveryOutcome, DeliveryOutcomeStatus, FakeDeliveryAdapter
from app.models.enums import CallbackState, DeliveryState, DeviceStatus, RequestState
from app.repositories.operation import OperationRepository
from app.workers.callback import CallbackWorker
from app.workers.delivery import DeliveryWorker
from tests.integration.test_operation_delivery_claim import (
    _direct_operation,
    _register_active_device,
)

if TYPE_CHECKING:
    from sqlalchemy.ext.asyncio import AsyncSession

    from app.config import Settings
    from app.database import AsyncSessionFactory


async def test_delivery_retry_starts_at_five_seconds(
    db_session: AsyncSession,
    postgres_session_factory: AsyncSessionFactory,
    settings: Settings,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """A transient first push must leave time to retry short-lived commands."""
    now = datetime.now(UTC)
    await _register_active_device(db_session, user_id="owner", device_id="phone")
    op = _direct_operation(user_id="owner", next_delivery_at=now)
    db_session.add(op)
    await db_session.commit()
    send = AsyncMock(
        side_effect=[
            DeliveryOutcome(DeliveryOutcomeStatus.TRANSIENT_FAILURE),
            DeliveryOutcome(DeliveryOutcomeStatus.SENT),
        ]
    )
    monkeypatch.setattr(FakeDeliveryAdapter, "send_command", send)
    worker = DeliveryWorker(postgres_session_factory, settings)
    before = datetime.now(UTC)
    assert await worker.run_once() == 1
    await db_session.refresh(op)
    assert op.next_delivery_at is not None
    assert (
        before + timedelta(seconds=5)
        <= op.next_delivery_at
        <= datetime.now(UTC) + timedelta(seconds=5)
    )
    assert op.delivery_state.value == "retry"
    op.next_delivery_at = now
    await db_session.commit()
    assert await worker.run_once() == 1
    await db_session.refresh(op)
    assert op.delivery_state == DeliveryState.SENT
    assert send.await_count == 2


async def test_permanent_delivery_error_schedules_callback_and_retires_invalid_token(
    db_session: AsyncSession,
    postgres_session_factory: AsyncSessionFactory,
    settings: Settings,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Failed delivery must reach the client exactly once without disclosing provider details."""
    device = await _register_active_device(db_session, user_id="owner", device_id="phone")
    op = _direct_operation(user_id="owner", next_delivery_at=datetime.now(UTC))
    op.callback_state = CallbackState.PENDING
    db_session.add(op)
    await db_session.commit()
    send = AsyncMock(
        return_value=DeliveryOutcome(
            DeliveryOutcomeStatus.PERMANENT_FAILURE,
            error_reason="provider-private-info",
            invalid_token=True,
        )
    )
    callback = AsyncMock(return_value=CallbackOutcome(CallbackOutcomeStatus.DELIVERED))
    monkeypatch.setattr(FakeDeliveryAdapter, "send_command", send)
    monkeypatch.setattr(CallbackAdapter, "send_callback", callback)
    assert await DeliveryWorker(postgres_session_factory, settings).run_once() == 1
    worker = CallbackWorker(postgres_session_factory, settings)
    assert await worker.run_once() == 1
    assert await worker.run_once() == 0
    callback.assert_awaited_once()
    await db_session.refresh(op)
    await db_session.refresh(device)
    assert op.request_state is RequestState.FAILED
    assert op.error is not None
    assert op.error["code"] == "DELIVERY_FAILED"
    assert "provider-private-info" not in str(op.error)
    assert op.callback_state == CallbackState.DELIVERED
    assert device.status is DeviceStatus.INACTIVE


@pytest.mark.parametrize(("attempts", "delay"), [(0, 10), (1, 60), (2, 300), (3, 1800), (4, None)])
async def test_callback_retry_schedule_ends_with_dead_letter(  # noqa: PLR0913, PLR0917
    db_session: AsyncSession,
    postgres_session_factory: AsyncSessionFactory,
    settings: Settings,
    monkeypatch: pytest.MonkeyPatch,
    attempts: int,
    delay: int | None,
) -> None:
    """No infinite retry and no change to the business outcome on repeated HTTP failures."""
    now = datetime.now(UTC)
    op = _direct_operation(
        user_id="owner",
        request_state=RequestState.SUCCEEDED,
        result={"ok": True},
        completed_at=now,
        delivery_state=DeliveryState.REPORT_RECEIVED,
    )
    op.callback_state = CallbackState.RETRY if attempts else CallbackState.PENDING
    op.callback_attempts = attempts
    op.next_callback_at = now
    db_session.add(op)
    await db_session.commit()
    callback = AsyncMock(return_value=CallbackOutcome(CallbackOutcomeStatus.RETRY))
    monkeypatch.setattr(CallbackAdapter, "send_callback", callback)
    worker = CallbackWorker(postgres_session_factory, settings)
    assert await worker.run_once() == 1
    assert await worker.run_once() == 0
    callback.assert_awaited_once()
    await db_session.refresh(op)
    assert op.request_state is RequestState.SUCCEEDED
    if delay is None:
        assert op.callback_state == CallbackState.DEAD_LETTER
        assert op.next_callback_at is None
    else:
        assert op.callback_state == CallbackState.RETRY
        assert op.next_callback_at is not None
        wait = timedelta(seconds=delay)
        assert now + wait <= op.next_callback_at <= datetime.now(UTC) + wait


async def test_phone_change_after_claim_does_not_misroute_payload(
    db_session: AsyncSession,
    postgres_session_factory: AsyncSessionFactory,
    settings: Settings,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """A new phone requires a fresh claim with the correct command device identifier."""
    now = datetime.now(UTC)
    await _register_active_device(db_session, user_id="owner", device_id="old")
    op = _direct_operation(user_id="owner", next_delivery_at=now)
    db_session.add(op)
    await db_session.commit()
    repo = OperationRepository(db_session)
    claimed = await repo.claim_due_deliveries(
        now=now, lease_until=now + timedelta(seconds=30), limit=1
    )
    await db_session.commit()
    await _register_active_device(db_session, user_id="owner", device_id="new")
    await db_session.commit()
    send = AsyncMock(return_value=DeliveryOutcome(DeliveryOutcomeStatus.SENT))
    monkeypatch.setattr(FakeDeliveryAdapter, "send_command", send)
    worker = DeliveryWorker(postgres_session_factory, settings)
    await worker._process_claimed_delivery(claimed[0])  # noqa: SLF001
    send.assert_not_awaited()
    assert await worker.run_once() == 1
    send.assert_awaited_once()
    assert send.await_args is not None
    sent = send.await_args.kwargs
    assert sent["device"].device_id == sent["operation"].device_id == "new"
