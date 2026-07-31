"""Phase 2 SHADOW DB 입력·실행 통합 테스트."""

import hashlib
from contextlib import contextmanager
from datetime import date
from uuid import uuid4

import pytest

from jipbyul_collector.margin import shadow_runner
from jipbyul_collector.margin.shadow_loader import (
    ShadowInputUnavailable,
    evaluate_completed_ownership_shadow,
)

CALCULATION_DATE = date(2026, 7, 22)
BJD_CODE = "1168010100"
INDEX_CODE = "RONE_APT_SALE_11680"


def test_db_loader_publishes_included_and_excluded_comparable_audit(postgres_get_conn):
    ref = f"shadow-loader-{uuid4()}"
    with postgres_get_conn() as conn:
        announcement_id, unit_id = _seed_target(conn, ref)
        for index in range(5):
            _seed_transaction(conn, ref, index, dealing_type="중개거래")
        _seed_transaction(conn, ref, 5, dealing_type="직거래")

        publication_id = evaluate_completed_ownership_shadow(
            conn,
            announcement_id=announcement_id,
            calculation_date=CALCULATION_DATE,
        )

        snapshot = conn.execute(
            """
            SELECT snapshot.id, snapshot.candidate_policy_id,
                   snapshot.point_estimate_manwon, snapshot.market_as_of_date,
                   snapshot.evidence_cutoff_date, snapshot.comparable_end_date,
                   snapshot.index_code, snapshot.index_reference_month,
                   snapshot.comparison_cost_high_manwon
            FROM margin_evaluation_snapshot snapshot
            JOIN margin_evaluation_subject subject
              ON subject.id=snapshot.evaluation_subject_id
            JOIN margin_evaluation_publication publication
              ON publication.evaluation_announcement_id=subject.evaluation_announcement_id
            WHERE publication.id=%s
            """,
            (publication_id,),
        ).fetchone()
        audit = conn.execute(
            """
            SELECT included, inclusion_or_exclusion_reason, count(*) AS count
            FROM margin_evaluation_comparable
            WHERE evaluation_snapshot_id=%s
            GROUP BY included, inclusion_or_exclusion_reason
            ORDER BY included DESC
            """,
            (snapshot["id"],),
        ).fetchall()

        assert snapshot["candidate_policy_id"] == "CO_A06"
        assert snapshot["point_estimate_manwon"] == 100_000
        assert snapshot["market_as_of_date"] == date(2026, 6, 30)
        assert snapshot["evidence_cutoff_date"] == date(2026, 6, 7)
        assert snapshot["comparable_end_date"] == date(2026, 6, 7)
        assert snapshot["index_code"] == INDEX_CODE
        assert snapshot["index_reference_month"] == "2026-06"
        assert snapshot["comparison_cost_high_manwon"] == 70_000
        assert [dict(row) for row in audit] == [
            {"included": True, "inclusion_or_exclusion_reason": "INCLUDED", "count": 5},
            {"included": False, "inclusion_or_exclusion_reason": "DIRECT_DEAL", "count": 1},
        ]

        current_before_failure = publication_id
        conn.execute(
            """
            INSERT INTO announcement_unit_revision
                (announcement_id, announcement_unit_id, revision_no, known_at,
                 revision_action)
            VALUES (%s, %s, 2, '2026-07-20T00:00:00+09:00', 'RETRACT')
            """,
            (announcement_id, unit_id),
        )
        with pytest.raises(ShadowInputUnavailable, match="NO_ACTIVE_UNITS"):
            evaluate_completed_ownership_shadow(
                conn,
                announcement_id=announcement_id,
                calculation_date=CALCULATION_DATE,
            )
        current_after_failure = conn.execute(
            """
            SELECT publication_id
            FROM margin_evaluation_publication_current
            WHERE announcement_id=%s AND publication_scope='SHADOW'
            """,
            (announcement_id,),
        ).fetchone()["publication_id"]
        assert current_after_failure == current_before_failure


def test_shadow_batch_isolates_one_announcement_failure(monkeypatch):
    class _Rows:
        def fetchall(self):
            return [{"announcement_id": 10}, {"announcement_id": 20}]

    class _Connection:
        def execute(self, *_args, **_kwargs):
            return _Rows()

    @contextmanager
    def fake_get_conn():
        yield _Connection()

    completed = []

    def fake_evaluate(_conn, *, announcement_id, calculation_date):
        if announcement_id == 10:
            raise RuntimeError("fixture failure")
        completed.append((announcement_id, calculation_date))

    monkeypatch.setattr(shadow_runner, "get_conn", fake_get_conn)
    monkeypatch.setattr(
        shadow_runner, "evaluate_completed_ownership_shadow", fake_evaluate
    )

    result = shadow_runner.run_completed_ownership_shadow_batch(
        calculation_date=CALCULATION_DATE, batch_size=2
    )

    assert result == shadow_runner.ShadowBatchResult(2, 1, 1)
    assert completed == [(20, CALCULATION_DATE)]


def test_shadow_batch_routes_new_supply_to_reference_evaluation(monkeypatch):
    class _Rows:
        def fetchall(self):
            return [
                {
                    "announcement_id": 30,
                    "evaluation_mode": "NEW_SUPPLY_REFERENCE",
                }
            ]

    class _Connection:
        def execute(self, *_args, **_kwargs):
            return _Rows()

    @contextmanager
    def fake_get_conn():
        yield _Connection()

    completed = []

    def fake_evaluate(_conn, *, announcement_id, calculation_date):
        completed.append((announcement_id, calculation_date))

    monkeypatch.setattr(shadow_runner, "get_conn", fake_get_conn)
    monkeypatch.setattr(
        shadow_runner,
        "evaluate_private_new_supply_shadow",
        fake_evaluate,
    )

    result = shadow_runner.run_completed_ownership_shadow_batch(
        calculation_date=CALCULATION_DATE,
        batch_size=1,
    )

    assert result == shadow_runner.ShadowBatchResult(1, 1, 0)
    assert completed == [(30, CALCULATION_DATE)]


def _seed_target(conn, ref: str) -> tuple[int, int]:
    project_id = conn.execute(
        """
        INSERT INTO housing_project
            (project_key, property_type, identity_status, identity_source)
        VALUES (%s, 'APARTMENT', 'VERIFIED', 'TEST')
        RETURNING id
        """,
        (f"project-{ref}",),
    ).fetchone()["id"]
    complex_id = conn.execute(
        """
        INSERT INTO housing_complex_canonical
            (property_type, identity_status, identity_source)
        VALUES ('APARTMENT', 'VERIFIED', 'TEST')
        RETURNING id
        """
    ).fetchone()["id"]
    conn.execute(
        """
        INSERT INTO housing_complex_revision
            (complex_id, bjd_code, latitude, longitude, approval_date,
             household_count, identity_status, identity_source, known_at)
        VALUES (%s, %s, 37.498, 127.028, '2020-01-01', 500,
                'VERIFIED', 'TEST', '2026-01-01T00:00:00+09:00')
        """,
        (complex_id, BJD_CODE),
    )
    conn.execute(
        """
        INSERT INTO housing_project_complex_crosswalk_revision
            (project_id, complex_id, crosswalk_status, identity_source,
             known_at, reviewed_by, reviewed_at)
        VALUES (%s, %s, 'VERIFIED', 'TEST', '2026-01-01T00:00:00+09:00',
                'test', '2026-01-01T00:00:00+09:00')
        """,
        (project_id, complex_id),
    )
    announcement_id = conn.execute(
        """
        INSERT INTO housing_announcements
            (source_code, source_ref_id, dedup_hash, property_type, project_id)
        VALUES ('APPLYHOME_APT', %s, %s, 'APARTMENT', %s)
        RETURNING id
        """,
        (ref, hashlib.sha256(ref.encode()).hexdigest(), project_id),
    ).fetchone()["id"]
    conn.execute(
        """
        INSERT INTO housing_announcement_classification_revision
            (announcement_id, project_id, property_interest, resupply_reason,
             occupancy_state, known_at)
        VALUES (%s, %s, 'COMPLETED_OWNERSHIP', 'REMAINDER', 'POST_OCCUPANCY',
                '2026-01-01T00:00:00+09:00')
        """,
        (announcement_id, project_id),
    )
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
    conn.execute(
        """
        INSERT INTO announcement_unit_revision
            (announcement_id, announcement_unit_id, revision_no, house_type,
             exclusive_area_m2, supply_count, known_at, revision_action)
        VALUES (%s, %s, 1, '084.0000', 84, 5,
                '2026-01-01T00:00:00+09:00', 'UPSERT')
        """,
        (announcement_id, unit_id),
    )
    for base_month, value in (("2026-05", 100), ("2026-06", 100)):
        conn.execute(
            """
            INSERT INTO market_index_revision
                (index_code, base_month, revision_no, value,
                 first_seen_at, known_at)
            VALUES (%s, %s, 1, %s,
                    '2026-07-01T00:00:00+09:00', '2026-07-01T00:00:00+09:00')
            """,
            (INDEX_CODE, base_month, value),
        )
    return announcement_id, unit_id


def _seed_transaction(conn, ref: str, index: int, *, dealing_type: str) -> None:
    complex_id = conn.execute(
        """
        SELECT crosswalk.complex_id
        FROM housing_project_complex_crosswalk_revision crosswalk
        JOIN housing_announcements announcement ON announcement.project_id=crosswalk.project_id
        WHERE announcement.source_ref_id=%s
        """,
        (ref,),
    ).fetchone()["complex_id"]
    item_key = f"{ref}-tx-{index}"
    transaction_id = conn.execute(
        """
        INSERT INTO real_estate_transactions
            (source_code, source_item_key, source_occurrence, bjd_code, gu_name,
             trade_type, area_m2, price_manwon, contract_date, contract_month,
             dedup_hash, property_type, property_interest, complex_id,
             identity_status, source_status, dealing_type)
        VALUES ('MOLIT_APT_TRADE', %s, 1, %s, '강남구', 'SALE', 84, 100000,
                %s, '2026-05', %s, 'APARTMENT', 'COMPLETED_OWNERSHIP', %s,
                'VERIFIED', 'ACTIVE', %s)
        RETURNING id
        """,
        (
            item_key,
            BJD_CODE,
            date(2026, 5, index + 1),
            hashlib.sha256(item_key.encode()).hexdigest(),
            complex_id,
            dealing_type,
        ),
    ).fetchone()["id"]
    conn.execute(
        """
        INSERT INTO transaction_revision
            (transaction_id, revision_no, source_code, source_item_key,
             source_occurrence, property_type, property_interest, trade_type,
             bjd_code, complex_id, identity_status, area_m2, price_manwon,
             contract_date, dealing_type, source_status, known_at)
        VALUES (%s, 1, 'MOLIT_APT_TRADE', %s, 1, 'APARTMENT',
                'COMPLETED_OWNERSHIP', 'SALE', %s, %s, 'VERIFIED', 84, 100000,
                %s, %s, 'ACTIVE', '2026-06-15T00:00:00+09:00')
        """,
        (transaction_id, item_key, BJD_CODE, complex_id, date(2026, 5, index + 1), dealing_type),
    )
