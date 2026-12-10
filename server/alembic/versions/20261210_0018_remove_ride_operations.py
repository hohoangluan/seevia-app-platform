"""Retire the two ride actions while preserving operation history for downgrade.

Revision ID: 20261210_0018
Revises: 20261209_0017
"""

from collections.abc import Sequence

import sqlalchemy as sa
from sqlalchemy.dialects import postgresql

from alembic import op

revision: str = "20261210_0018"
down_revision: str | None = "20261209_0017"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

ACTIVE_VALUES = (
    "music_play",
    "music_stop",
    "music_volume",
    "navigation_start",
    "navigation_stop",
    "emergency_call",
    "contact_call",
    "location_get",
    "capabilities_get",
    "call_answer",
    "call_reject",
    "contact_sms",
    "sms_read",
)
RETIRED_VALUES = ("ride_quote", "ride_confirm")


def _replace_checks(values: tuple[str, ...]) -> None:
    literals = ", ".join(f"'{value}'" for value in values)
    for column in ("operation", "action"):
        name = f"ck_operations_{column}"
        op.drop_constraint(name, "operations", type_="check")
        op.create_check_constraint(name, "operations", f"{column} IN ({literals})")


def upgrade() -> None:
    """Remove old operations from the active queue before narrowing its allowed actions."""
    op.execute("LOCK TABLE operations IN ACCESS EXCLUSIVE MODE")
    op.create_table(
        "retired_operations",
        sa.Column("request_id", postgresql.UUID(), primary_key=True),
        sa.Column("record", postgresql.JSONB(), nullable=False),
    )
    op.execute(
        """
        WITH archived AS (
            DELETE FROM operations
            WHERE action IN ('ride_quote', 'ride_confirm')
            RETURNING *
        )
        INSERT INTO retired_operations (request_id, record)
        SELECT request_id, to_jsonb(archived) FROM archived
        """
    )
    _replace_checks(ACTIVE_VALUES)


def downgrade() -> None:
    """Restore the previous constraints and every archived row."""
    _replace_checks(RETIRED_VALUES + ACTIVE_VALUES)
    op.execute(
        """
        INSERT INTO operations
        SELECT restored.*
        FROM retired_operations
        CROSS JOIN LATERAL jsonb_populate_record(NULL::operations, record) AS restored
        """
    )
    op.drop_table("retired_operations")
