"""Store one encrypted Android phone address book per owner."""

import sqlalchemy as sa

from alembic import op

revision = "20261209_0017"
down_revision = "20261209_0016"
branch_labels = None
depends_on = None


def upgrade() -> None:
    """Create the encrypted snapshot and its source device reference."""
    op.create_table(
        "phone_contacts",
        sa.Column("user_id", sa.String(), primary_key=True),
        sa.Column(
            "device_id",
            sa.String(),
            sa.ForeignKey("devices.device_id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("ciphertext", sa.Text(), nullable=False),
        sa.Column("hash", sa.CHAR(64), nullable=False),
        sa.Column("synced_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_index("ix_phone_contacts_device_id", "phone_contacts", ["device_id"])


def downgrade() -> None:
    """Drop the snapshots, leaving the phone and account tables intact."""
    op.drop_table("phone_contacts")
