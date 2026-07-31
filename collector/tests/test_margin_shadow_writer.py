"""Phase 2 SHADOW snapshot/publication DB 회귀 테스트."""

import hashlib
from datetime import date
from decimal import Decimal
from uuid import uuid4

from jipbyul_collector.margin.shadow import ComparableEvidence, ComparableResult
from jipbyul_collector.margin.shadow_writer import (
    ShadowUnitResult,
    publish_completed_ownership_shadow,
)


def test_shadow_publication_is_complete_and_atomically_superseded(postgres_get_conn):
    ref = f"shadow-{uuid4()}"
    with postgres_get_conn() as conn:
        announcement_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, dedup_hash, property_type)
            VALUES ('APPLYHOME_APT', %s, %s, 'APARTMENT')
            RETURNING id
            """,
            (ref, hashlib.sha256(ref.encode()).hexdigest()),
        ).fetchone()["id"]
        unit_id = conn.execute(
            """
            INSERT INTO announcement_unit
                (announcement_id, house_type, area_m2, supply_count,
                 supply_amount_manwon, dedup_hash)
            VALUES (%s, '084.0000', 84, 5, 70000, %s)
            RETURNING id
            """,
            (announcement_id, hashlib.sha256(f"unit-{ref}".encode()).hexdigest()),
        ).fetchone()["id"]
        unit_revision_id = conn.execute(
            """
            INSERT INTO announcement_unit_revision
                (announcement_id, announcement_unit_id, revision_no,
                 house_type, exclusive_area_m2, supply_count,
                 known_at, revision_action)
            VALUES (%s, %s, 1, '084.0000', 84, 5, now(), 'UPSERT')
            RETURNING id
            """,
            (announcement_id, unit_id),
        ).fetchone()["id"]
        tx_revision_ids = [_insert_transaction_revision(conn, ref, index) for index in range(5)]
        comparable = ComparableResult(
            candidate_policy_id="CO_A06",
            evidence_basis="SAME_COMPLEX",
            point_estimate_manwon=Decimal("100000"),
            evidence_p25_manwon=Decimal("95000"),
            evidence_p75_manwon=Decimal("105000"),
            transaction_count=5,
            distinct_complex_count=1,
            included=tuple(
                ComparableEvidence(tx_id, "fixture", Decimal("100000"), Decimal("100000"), Decimal("100000"))
                for tx_id in tx_revision_ids
            ),
            unavailable_reason=None,
            attempted_policies=("CO_A06",),
        )
        unit = ShadowUnitResult(
            unit_id,
            unit_revision_id,
            comparable,
            supply_amount_manwon=70_000,
        )

        first = publish_completed_ownership_shadow(
            conn,
            announcement_id=announcement_id,
            calculation_date=date(2026, 7, 22),
            units=[unit],
        )
        second = publish_completed_ownership_shadow(
            conn,
            announcement_id=announcement_id,
            calculation_date=date(2026, 7, 22),
            units=[unit],
        )

        current = conn.execute(
            """
            SELECT publication_id FROM margin_evaluation_publication_current
            WHERE announcement_id=%s AND publication_scope='SHADOW'
            """,
            (announcement_id,),
        ).fetchone()["publication_id"]
        publication = conn.execute(
            "SELECT supersedes_publication_id FROM margin_evaluation_publication WHERE id=%s",
            (second,),
        ).fetchone()
        snapshot = conn.execute(
            """
            SELECT price_verdict, unavailable_reason, captured_model_status,
                   point_estimate_manwon, comparison_cost_high_manwon,
                   price_range_coverage, supply_cost_coverage,
                   cost_upper_bound_verified, limitations, transaction_count
            FROM margin_evaluation_snapshot snapshot
            JOIN margin_evaluation_subject subject ON subject.id=snapshot.evaluation_subject_id
            JOIN margin_evaluation_announcement evaluation
              ON evaluation.id=subject.evaluation_announcement_id
            JOIN margin_evaluation_publication publication
              ON publication.evaluation_announcement_id=evaluation.id
            WHERE publication.id=%s
            """,
            (second,),
        ).fetchone()
        comparable_count = conn.execute(
            """
            SELECT count(*) AS count
            FROM margin_evaluation_comparable comparable
            JOIN margin_evaluation_snapshot snapshot
              ON snapshot.id=comparable.evaluation_snapshot_id
            JOIN margin_evaluation_subject subject
              ON subject.id=snapshot.evaluation_subject_id
            JOIN margin_evaluation_publication publication
              ON publication.evaluation_announcement_id=subject.evaluation_announcement_id
            WHERE publication.id=%s
            """,
            (second,),
        ).fetchone()["count"]

        assert current == second
        assert publication["supersedes_publication_id"] == first
        assert dict(snapshot) == {
            "price_verdict": "UNAVAILABLE",
            "unavailable_reason": "MODEL_UNCALIBRATED",
            "captured_model_status": "SHADOW",
            "point_estimate_manwon": Decimal("100000.00000000"),
            "comparison_cost_high_manwon": Decimal("70000.00000000"),
            "price_range_coverage": "TOP_ONLY",
            "supply_cost_coverage": "BASE_SUPPLY_ONLY",
            "cost_upper_bound_verified": False,
            "limitations": ["PRIVATE_BASE_SUPPLY_ONLY"],
            "transaction_count": 5,
        }
        assert comparable_count == 5


def _insert_transaction_revision(conn, ref: str, index: int) -> int:
    item_key = f"{ref}-tx-{index}"
    transaction_id = conn.execute(
        """
        INSERT INTO real_estate_transactions
            (source_code, source_item_key, source_occurrence, bjd_code, gu_name,
             trade_type, area_m2, price_manwon, contract_date, contract_month,
             dedup_hash, property_type, property_interest, identity_status,
             source_status)
        VALUES ('MOLIT_APT_TRADE', %s, 1, '1111000000', '종로구',
                'SALE', 84, 100000, '2026-05-01', '2026-05', %s,
                'APARTMENT', 'COMPLETED_OWNERSHIP', 'VERIFIED', 'ACTIVE')
        RETURNING id
        """,
        (item_key, hashlib.sha256(item_key.encode()).hexdigest()),
    ).fetchone()["id"]
    return conn.execute(
        """
        INSERT INTO transaction_revision
            (transaction_id, revision_no, source_code, source_item_key,
             source_occurrence, property_type, property_interest, trade_type,
             bjd_code, identity_status, area_m2, price_manwon, contract_date,
             source_status, known_at)
        VALUES (%s, 1, 'MOLIT_APT_TRADE', %s, 1, 'APARTMENT',
                'COMPLETED_OWNERSHIP', 'SALE', '1111000000', 'VERIFIED',
                84, 100000, '2026-05-01', 'ACTIVE', now())
        RETURNING id
        """,
        (transaction_id, item_key),
    ).fetchone()["id"]
