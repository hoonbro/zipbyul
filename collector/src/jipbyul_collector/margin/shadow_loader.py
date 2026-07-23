"""Phase 2 완료주택 SHADOW 계산의 known-at DB 입력 로더."""

from __future__ import annotations

from calendar import monthrange
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from .shadow import (
    ComparableResult,
    ComparableTransaction,
    CompletedTarget,
    select_completed_comparables,
)
from .shadow_writer import ShadowUnitResult, publish_completed_ownership_shadow

SEOUL = ZoneInfo("Asia/Seoul")
REPORTING_LAG_DAYS = 45


class ShadowInputUnavailable(RuntimeError):
    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class _UnitRevision:
    unit_id: int
    revision_id: int
    area_m2: Decimal | None


@dataclass(frozen=True)
class _EvaluationContext:
    target: CompletedTarget
    transactions: list[ComparableTransaction]
    evidence_cutoff_date: date
    market_as_of_date: date
    comparable_end_date: date
    reference_index: Decimal
    index_code: str
    index_reference_month: str


def evaluate_completed_ownership_shadow(
    conn,
    *,
    announcement_id: int,
    calculation_date: date,
) -> int:
    """한 공고를 하나의 트랜잭션에서 계산하고 SHADOW pointer를 교체한다."""
    with conn.transaction():
        units = build_completed_ownership_shadow_units(
            conn,
            announcement_id=announcement_id,
            calculation_date=calculation_date,
        )
        return publish_completed_ownership_shadow(
            conn,
            announcement_id=announcement_id,
            calculation_date=calculation_date,
            units=units,
        )


def build_completed_ownership_shadow_units(
    conn,
    *,
    announcement_id: int,
    calculation_date: date,
) -> list[ShadowUnitResult]:
    calculation_end = datetime.combine(
        calculation_date + timedelta(days=1), time.min, tzinfo=SEOUL
    )
    units = _load_units(conn, announcement_id, calculation_end)
    if not units:
        raise ShadowInputUnavailable("NO_ACTIVE_UNITS")

    evidence_cutoff = calculation_date - timedelta(days=REPORTING_LAG_DAYS)
    try:
        context = _load_context(
            conn,
            announcement_id=announcement_id,
            calculation_date=calculation_date,
            calculation_end=calculation_end,
            evidence_cutoff=evidence_cutoff,
        )
    except ShadowInputUnavailable as exc:
        unavailable = _unavailable(exc.reason)
        return [
            ShadowUnitResult(
                announcement_unit_id=unit.unit_id,
                announcement_unit_revision_id=unit.revision_id,
                comparable=unavailable,
                evidence_cutoff_date=evidence_cutoff,
            )
            for unit in units
        ]

    results = []
    for unit in units:
        if unit.area_m2 is None or unit.area_m2 <= 0:
            comparable = _unavailable("TARGET_AREA_INVALID")
        else:
            target = CompletedTarget(
                complex_id=context.target.complex_id,
                bjd_code=context.target.bjd_code,
                area_m2=unit.area_m2,
                approval_year=context.target.approval_year,
                household_count=context.target.household_count,
            )
            comparable = select_completed_comparables(
                target=target,
                transactions=context.transactions,
                calculation_date=calculation_date,
                comparable_end_date=context.comparable_end_date,
                reference_index=context.reference_index,
            )
        results.append(
            ShadowUnitResult(
                announcement_unit_id=unit.unit_id,
                announcement_unit_revision_id=unit.revision_id,
                comparable=comparable,
                market_as_of_date=context.market_as_of_date,
                evidence_cutoff_date=context.evidence_cutoff_date,
                comparable_end_date=context.comparable_end_date,
                index_code=context.index_code,
                index_reference_month=context.index_reference_month,
            )
        )
    return results


def _load_units(conn, announcement_id: int, calculation_end: datetime) -> list[_UnitRevision]:
    rows = conn.execute(
        """
        WITH latest AS (
            SELECT DISTINCT ON (announcement_unit_id)
                   id, announcement_unit_id, exclusive_area_m2, revision_action
            FROM announcement_unit_revision
            WHERE announcement_id=%s AND known_at < %s
            ORDER BY announcement_unit_id, known_at DESC, revision_no DESC, id DESC
        )
        SELECT id, announcement_unit_id, exclusive_area_m2
        FROM latest
        WHERE revision_action='UPSERT'
        ORDER BY announcement_unit_id
        """,
        (announcement_id, calculation_end),
    ).fetchall()
    return [
        _UnitRevision(row["announcement_unit_id"], row["id"], row["exclusive_area_m2"])
        for row in rows
    ]


def _load_context(
    conn,
    *,
    announcement_id: int,
    calculation_date: date,
    calculation_end: datetime,
    evidence_cutoff: date,
) -> _EvaluationContext:
    classification = conn.execute(
        """
        SELECT project_id, property_interest, occupancy_state
        FROM housing_announcement_classification_revision
        WHERE announcement_id=%s AND known_at < %s
        ORDER BY known_at DESC, id DESC
        LIMIT 1
        """,
        (announcement_id, calculation_end),
    ).fetchone()
    if classification is None or (
        classification["property_interest"] != "COMPLETED_OWNERSHIP"
        or classification["occupancy_state"] != "POST_OCCUPANCY"
    ):
        raise ShadowInputUnavailable("VALUATION_BASIS_UNKNOWN")

    target_complex_id = _load_verified_crosswalk(
        conn, classification["project_id"], calculation_end
    )
    target_revision = conn.execute(
        """
        SELECT complex_id, bjd_code, approval_date, household_count,
               latitude, longitude
        FROM housing_complex_revision
        WHERE complex_id=%s AND known_at < %s
        ORDER BY known_at DESC, id DESC
        LIMIT 1
        """,
        (target_complex_id, calculation_end),
    ).fetchone()
    if target_revision is None or (
        target_revision["bjd_code"] is None
        or target_revision["approval_date"] is None
        or target_revision["household_count"] is None
        or target_revision["latitude"] is None
        or target_revision["longitude"] is None
    ):
        raise ShadowInputUnavailable("TARGET_ATTRIBUTES_INCOMPLETE")

    bjd_code = target_revision["bjd_code"]
    index_code = f"RONE_APT_SALE_{bjd_code[:5]}"
    reference = _load_reference_index(
        conn, index_code, calculation_date, calculation_end
    )
    market_as_of = _month_end(reference["base_month"])
    if target_revision["approval_date"] > market_as_of:
        raise ShadowInputUnavailable("VALUATION_DATE_MISMATCH")
    comparable_end = min(evidence_cutoff, market_as_of)

    transactions = _load_transactions(
        conn,
        target_complex_id=str(target_complex_id),
        target_bjd_code=bjd_code,
        target_latitude=target_revision["latitude"],
        target_longitude=target_revision["longitude"],
        index_code=index_code,
        comparable_end=comparable_end,
        calculation_end=calculation_end,
    )
    target = CompletedTarget(
        complex_id=str(target_complex_id),
        bjd_code=bjd_code,
        area_m2=Decimal("1"),
        approval_year=target_revision["approval_date"].year,
        household_count=target_revision["household_count"],
    )
    return _EvaluationContext(
        target=target,
        transactions=transactions,
        evidence_cutoff_date=evidence_cutoff,
        market_as_of_date=market_as_of,
        comparable_end_date=comparable_end,
        reference_index=reference["value"],
        index_code=index_code,
        index_reference_month=reference["base_month"],
    )


def _load_verified_crosswalk(conn, project_id, calculation_end: datetime) -> str:
    rows = conn.execute(
        """
        WITH latest AS (
            SELECT DISTINCT ON (complex_id) complex_id, crosswalk_status
            FROM housing_project_complex_crosswalk_revision
            WHERE project_id=%s AND known_at < %s
            ORDER BY complex_id, known_at DESC, id DESC
        )
        SELECT complex_id FROM latest WHERE crosswalk_status='VERIFIED'
        """,
        (project_id, calculation_end),
    ).fetchall()
    if len(rows) != 1:
        raise ShadowInputUnavailable("TARGET_IDENTITY_UNVERIFIED")
    return rows[0]["complex_id"]


def _load_reference_index(
    conn, index_code: str, calculation_date: date, calculation_end: datetime
):
    row = conn.execute(
        """
        WITH latest AS (
            SELECT DISTINCT ON (base_month) base_month, value, published_at, known_at
            FROM market_index_revision
            WHERE index_code=%s AND known_at < %s
            ORDER BY base_month, known_at DESC, revision_no DESC, id DESC
        )
        SELECT base_month, value
        FROM latest
        WHERE base_month <= %s
          AND (published_at IS NULL OR published_at < %s)
        ORDER BY base_month DESC
        LIMIT 1
        """,
        (index_code, calculation_end, calculation_date.strftime("%Y-%m"), calculation_end),
    ).fetchone()
    if row is None or row["value"] <= 0:
        raise ShadowInputUnavailable("INDEX_SERIES_UNAVAILABLE")
    return row


def _load_transactions(
    conn,
    *,
    target_complex_id: str,
    target_bjd_code: str,
    target_latitude: Decimal,
    target_longitude: Decimal,
    index_code: str,
    comparable_end: date,
    calculation_end: datetime,
) -> list[ComparableTransaction]:
    start = _subtract_months(comparable_end, 12)
    rows = conn.execute(
        """
        WITH latest_tx AS (
            SELECT DISTINCT ON (transaction_id) *
            FROM transaction_revision
            WHERE known_at < %s
            ORDER BY transaction_id, known_at DESC, revision_no DESC, id DESC
        ), latest_complex AS (
            SELECT DISTINCT ON (complex_id)
                   complex_id, approval_date, household_count, location
            FROM housing_complex_revision
            WHERE known_at < %s
            ORDER BY complex_id, known_at DESC, id DESC
        ), latest_index AS (
            SELECT DISTINCT ON (base_month) base_month, value
            FROM market_index_revision
            WHERE index_code=%s AND known_at < %s
            ORDER BY base_month, known_at DESC, revision_no DESC, id DESC
        )
        SELECT tx.id, tx.complex_id, tx.bjd_code, tx.area_m2, tx.price_manwon,
               tx.contract_date, tx.known_at, tx.property_type,
               tx.property_interest, tx.source_status, tx.identity_status,
               tx.dealing_type, complex.approval_date, complex.household_count,
               idx.value AS contract_index,
               CASE WHEN complex.location IS NULL THEN NULL ELSE ST_Distance(
                   complex.location::geography,
                   ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography
               ) END AS distance_m
        FROM latest_tx tx
        LEFT JOIN latest_complex complex ON complex.complex_id=tx.complex_id
        LEFT JOIN latest_index idx
          ON idx.base_month=to_char(tx.contract_date, 'YYYY-MM')
        WHERE tx.contract_date > %s AND tx.contract_date <= %s
          AND (tx.complex_id=%s OR tx.bjd_code=%s)
        ORDER BY tx.contract_date, tx.id
        """,
        (
            calculation_end,
            calculation_end,
            index_code,
            calculation_end,
            target_longitude,
            target_latitude,
            start,
            comparable_end,
            target_complex_id,
            target_bjd_code,
        ),
    ).fetchall()
    return [
        ComparableTransaction(
            transaction_revision_id=row["id"],
            complex_id=str(row["complex_id"]) if row["complex_id"] else None,
            bjd_code=row["bjd_code"],
            area_m2=row["area_m2"],
            price_manwon=Decimal(row["price_manwon"]) if row["price_manwon"] else None,
            contract_date=row["contract_date"],
            known_at=row["known_at"],
            approval_year=(row["approval_date"].year if row["approval_date"] else None),
            household_count=row["household_count"],
            distance_m=row["distance_m"],
            identity_status=row["identity_status"],
            property_type=row["property_type"],
            property_interest=row["property_interest"],
            source_status=row["source_status"],
            dealing_type=row["dealing_type"],
            contract_index=row["contract_index"],
        )
        for row in rows
    ]


def _month_end(base_month: str) -> date:
    year, month = (int(part) for part in base_month.split("-"))
    return date(year, month, monthrange(year, month)[1])


def _subtract_months(value: date, months: int) -> date:
    month_index = value.year * 12 + value.month - 1 - months
    year, month_zero = divmod(month_index, 12)
    month = month_zero + 1
    return date(year, month, min(value.day, monthrange(year, month)[1]))


def _unavailable(reason: str) -> ComparableResult:
    return ComparableResult(None, None, None, None, None, 0, 0, (), reason, ())
