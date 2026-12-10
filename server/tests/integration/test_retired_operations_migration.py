"""PostgreSQL upgrade and rollback with commands created before action retirement."""

from __future__ import annotations

from typing import TYPE_CHECKING
from uuid import uuid4

import pytest
from sqlalchemy import select, text
from sqlalchemy.exc import IntegrityError

from app.models.operation import RetiredOperation
from tests.integration.conftest import run_migration

if TYPE_CHECKING:
    from sqlalchemy.ext.asyncio import AsyncEngine

PREVIOUS_REVISION = "20261209_0017"
_INSERT = text(
    """
    INSERT INTO operations (
        request_id, client_id, user_id, operation, action, params, request_fingerprint,
        callback_state, expires_at, next_delivery_at
    )
    VALUES (
        :request_id, 'migration-client', 'migration-user', :action, :action,
        '{"destination":{"address":"test"}}', repeat('a', 64),
        'not_required', now() + interval '1 minute', now()
    )
    """
)
_SELECT = text(
    "SELECT request_id, to_jsonb(operations) FROM operations WHERE client_id = 'migration-client'"
)


async def test_upgrade_archives_old_queue_rows_and_downgrade_restores_them(
    postgres_engine: AsyncEngine, test_database_url: str
) -> None:
    """Preserve every field, keep live operations, and reject new retired operations."""
    quote_id = uuid4()
    retired_ids = {quote_id: "ride_quote", uuid4(): "ride_confirm"}
    active_id = uuid4()
    run_migration(test_database_url, "downgrade", PREVIOUS_REVISION)
    try:
        async with postgres_engine.begin() as connection:
            for request_id, action in (retired_ids | {active_id: "music_stop"}).items():
                await connection.execute(_INSERT, {"request_id": request_id, "action": action})
            await connection.execute(
                text(
                    "UPDATE operations SET request_state = 'succeeded',"
                    ' result = \'{"quote_id":"old-quote"}\', completed_at = now()'
                    " WHERE request_id = :quote_id"
                ),
                {"quote_id": quote_id},
            )
            before = dict((await connection.execute(_SELECT)).tuples().all())

        run_migration(test_database_url, "upgrade", "head")
        async with postgres_engine.connect() as connection:
            assert dict((await connection.execute(_SELECT)).tuples().all()) == {
                active_id: before[active_id]
            }
            archived = await connection.execute(
                select(RetiredOperation.request_id, RetiredOperation.record)
            )
            assert dict(archived.tuples().all()) == {key: before[key] for key in retired_ids}

        async with postgres_engine.connect() as connection:
            with pytest.raises(IntegrityError, match=r"ck_operations_(operation|action)"):
                await connection.execute(_INSERT, {"request_id": uuid4(), "action": "ride_quote"})

        run_migration(test_database_url, "downgrade", PREVIOUS_REVISION)
        async with postgres_engine.connect() as connection:
            assert dict((await connection.execute(_SELECT)).tuples().all()) == before
    finally:
        run_migration(test_database_url, "downgrade", PREVIOUS_REVISION)
        async with postgres_engine.begin() as connection:
            await connection.execute(
                text("DELETE FROM operations WHERE client_id = 'migration-client'")
            )
        run_migration(test_database_url, "upgrade", "head")
