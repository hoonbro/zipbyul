"""Phase 2 계산 결과를 SHADOW publication으로 원자적으로 기록한다."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date

from psycopg.types.json import Jsonb

from .shadow import ComparableAudit, ComparableResult

FORMULA_VERSION = "margin-formula-v2.4-shadow-1"
CONFIG_VERSION = "margin-config-v2.4-shadow-1"
VALIDATION_POLICY_VERSION = "margin-validation-v1"
MODEL_VERSION = "completed-ownership-shadow-v1"


@dataclass(frozen=True)
class ShadowUnitResult:
    announcement_unit_id: int
    announcement_unit_revision_id: int
    comparable: ComparableResult
    supply_amount_manwon: int | None = None
    valuation_basis: str = "CURRENT_COMPLETED_OWNERSHIP"
    model_version: str = MODEL_VERSION
    market_as_of_date: date | None = None
    evidence_cutoff_date: date | None = None
    comparable_end_date: date | None = None
    index_code: str | None = None
    index_reference_month: str | None = None


def publish_completed_ownership_shadow(
    conn,
    *,
    announcement_id: int,
    calculation_date: date,
    units: list[ShadowUnitResult],
) -> int:
    """한 공고의 완결된 PRIMARY 결과를 새 SHADOW publication으로 교체한다."""
    announcement = conn.execute(
        "SELECT id FROM housing_announcements WHERE id=%s FOR UPDATE",
        (announcement_id,),
    ).fetchone()
    if announcement is None:
        raise ValueError("ANNOUNCEMENT_NOT_FOUND")
    batch_id = conn.execute(
        """
        INSERT INTO margin_evaluation_batch
            (formula_version, config_version, validation_policy_version,
             calculation_date, status, expected_announcement_count)
        VALUES (%s, %s, %s, %s, 'RUNNING', 1)
        RETURNING id
        """,
        (FORMULA_VERSION, CONFIG_VERSION, VALIDATION_POLICY_VERSION, calculation_date),
    ).fetchone()["id"]
    evaluation_id = conn.execute(
        """
        INSERT INTO margin_evaluation_announcement
            (evaluation_batch_id, announcement_id,
             expected_primary_unit_count, status)
        VALUES (%s, %s, %s, 'RUNNING')
        RETURNING id
        """,
        (batch_id, announcement_id, len(units)),
    ).fetchone()["id"]

    unavailable_count = 0
    for unit in units:
        subject_id = conn.execute(
            """
            INSERT INTO margin_evaluation_subject
                (evaluation_announcement_id, announcement_id,
                 announcement_unit_id, announcement_unit_revision_id,
                 reference_planned)
            VALUES (%s, %s, %s, %s, false)
            RETURNING id
            """,
            (
                evaluation_id,
                announcement_id,
                unit.announcement_unit_id,
                unit.announcement_unit_revision_id,
            ),
        ).fetchone()["id"]
        result = unit.comparable
        reason = result.unavailable_reason or "MODEL_UNCALIBRATED"
        unavailable_count += 1
        snapshot_id = conn.execute(
            """
            INSERT INTO margin_evaluation_snapshot
                (evaluation_subject_id, announcement_id, announcement_unit_id,
                 evaluation_role, valuation_basis, model_version,
                 validation_policy_version, candidate_policy_id, evidence_basis,
                 basis_months, market_as_of_date, evidence_cutoff_date,
                 comparable_end_date, index_policy_version, index_code,
                 index_reference_month, captured_model_status, price_verdict,
                 unavailable_reason, point_estimate_manwon,
                 evidence_p25_manwon, evidence_p75_manwon,
                 comparison_cost_high_manwon, price_range_coverage,
                 supply_cost_coverage, cost_upper_bound_verified, limitations,
                 transaction_count, distinct_complex_count,
                 market_price_coverage, failed_gate_reasons)
            VALUES (%s, %s, %s, 'PRIMARY', %s,
                    %s, %s, %s, %s, %s, %s, %s,
                    %s, %s, %s, %s, %s, 'UNAVAILABLE', %s,
                    %s, %s, %s,
                    %s, %s, %s, false, %s,
                    %s, %s, 'COMPLETED_ASSET_TRANSACTION_PRICE', %s)
            RETURNING id
            """,
            (
                subject_id,
                announcement_id,
                unit.announcement_unit_id,
                unit.valuation_basis,
                unit.model_version if result.candidate_policy_id else None,
                VALIDATION_POLICY_VERSION if result.candidate_policy_id else None,
                result.candidate_policy_id,
                result.evidence_basis,
                _basis_months(result.candidate_policy_id),
                unit.market_as_of_date,
                unit.evidence_cutoff_date,
                unit.comparable_end_date,
                "rone-apt-sale-gu-v1" if unit.index_code else None,
                unit.index_code,
                unit.index_reference_month,
                "SHADOW" if result.candidate_policy_id else None,
                reason,
                result.point_estimate_manwon,
                result.evidence_p25_manwon,
                result.evidence_p75_manwon,
                unit.supply_amount_manwon,
                "TOP_ONLY" if unit.supply_amount_manwon is not None else "UNKNOWN",
                (
                    "BASE_SUPPLY_ONLY"
                    if unit.supply_amount_manwon is not None
                    else "UNKNOWN"
                ),
                Jsonb(
                    ["PRIVATE_BASE_SUPPLY_ONLY"]
                    if unit.supply_amount_manwon is not None
                    else ["SUPPLY_AMOUNT_UNAVAILABLE"]
                ),
                result.transaction_count,
                result.distinct_complex_count,
                Jsonb([reason]),
            ),
        ).fetchone()["id"]
        audits = result.audited or tuple(_included_audit(item) for item in result.included)
        included_rank = 0
        for audit in audits:
            if audit.included:
                included_rank += 1
            conn.execute(
                """
                INSERT INTO margin_evaluation_comparable
                    (evaluation_snapshot_id, transaction_revision_id, included,
                     inclusion_or_exclusion_reason, model_input_price,
                     time_adjusted_price, candidate_value, complex_id,
                     property_interest, distance_m, rank)
                VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                """,
                (
                    snapshot_id,
                    audit.transaction_revision_id,
                    audit.included,
                    audit.reason,
                    audit.model_input_price,
                    audit.time_adjusted_price,
                    audit.candidate_value,
                    audit.complex_id,
                    audit.property_interest,
                    audit.distance_m,
                    included_rank if audit.included else None,
                ),
            )

    conn.execute(
        """
        UPDATE margin_evaluation_announcement
        SET completed_primary_unit_count=expected_primary_unit_count,
            status='COMPLETED', failed_gate_reasons=%s
        WHERE id=%s
        """,
        (Jsonb(["MODEL_UNCALIBRATED"] if unavailable_count else []), evaluation_id),
    )
    conn.execute(
        """
        UPDATE margin_evaluation_batch
        SET completed_announcement_count=1, status='COMPLETED'
        WHERE id=%s
        """,
        (batch_id,),
    )
    current = conn.execute(
        """
        SELECT publication_id
        FROM margin_evaluation_publication_current
        WHERE announcement_id=%s AND publication_scope='SHADOW'
        FOR UPDATE
        """,
        (announcement_id,),
    ).fetchone()
    publication_id = conn.execute(
        """
        INSERT INTO margin_evaluation_publication
            (announcement_id, publication_scope, evaluation_announcement_id,
             supersedes_publication_id)
        VALUES (%s, 'SHADOW', %s, %s)
        RETURNING id
        """,
        (announcement_id, evaluation_id, current["publication_id"] if current else None),
    ).fetchone()["id"]
    conn.execute(
        """
        INSERT INTO margin_evaluation_publication_current
            (announcement_id, publication_scope, publication_id)
        VALUES (%s, 'SHADOW', %s)
        ON CONFLICT (announcement_id, publication_scope) DO UPDATE
            SET publication_id=EXCLUDED.publication_id, updated_at=now()
        """,
        (announcement_id, publication_id),
    )
    return publication_id


def _basis_months(policy_id: str | None) -> int | None:
    if policy_id is None:
        return None
    return 6 if "06" in policy_id else 12


def _included_audit(evidence) -> ComparableAudit:
    return ComparableAudit(
        transaction_revision_id=evidence.transaction_revision_id,
        included=True,
        reason="INCLUDED",
        complex_id=None,
        property_interest="COMPLETED_OWNERSHIP",
        distance_m=None,
        model_input_price=evidence.model_input_price,
        time_adjusted_price=evidence.time_adjusted_price,
        candidate_value=evidence.candidate_value,
    )
