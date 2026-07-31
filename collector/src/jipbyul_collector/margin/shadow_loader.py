"""Phase 2 완료주택 SHADOW 계산의 known-at DB 입력 로더."""

from __future__ import annotations

from calendar import monthrange
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from ..common.regions import active_dong_index, active_gu_names
from ..normalize.complex_registry import normalize_complex_name
from .shadow import (
    ComparableResult,
    ComparableTransaction,
    CompletedTarget,
    ReferenceTransaction,
    select_completed_comparables,
    select_new_supply_reference,
)
from .shadow_writer import ShadowUnitResult, publish_completed_ownership_shadow

SEOUL = ZoneInfo("Asia/Seoul")
REPORTING_LAG_DAYS = 45
NEW_SUPPLY_REFERENCE_AREAS = {
    # 성남시·LH 공식 위치는 분당구 동원동 일원이다. 동원동에는 준공 APT
    # 표본이 없어 행정 생활권인 구미동과 인접 금곡동을 함께 사용한다.
    "성남낙생지구": ("성남시 분당구", ("구미동", "금곡동")),
    # 도로명주소의 법정동은 신동이다. 신동에는 해당 대형 평형의 준공 거래가
    # 없어 맞닿은 동탄2 생활권 목동·산척동을 참고 범위에 포함한다.
    "동탄신리천로8길 46": ("화성시", ("신동", "목동", "산척동")),
}


class ShadowInputUnavailable(RuntimeError):
    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class _UnitRevision:
    unit_id: int
    revision_id: int
    area_m2: Decimal | None
    supply_amount_manwon: int | None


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


def evaluate_private_new_supply_shadow(
    conn,
    *,
    announcement_id: int,
    calculation_date: date,
) -> int:
    """입주 전 신축의 자치구 준공주택 참고값을 개인용 SHADOW로 기록한다."""
    with conn.transaction():
        units = build_private_new_supply_shadow_units(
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


def build_private_new_supply_shadow_units(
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
        gu_name, bjd_prefix, dong_names = _load_new_supply_region(
            conn,
            announcement_id=announcement_id,
        )
        transactions = _load_new_supply_reference_transactions(
            conn,
            bjd_prefix=bjd_prefix,
            dong_names=dong_names,
            evidence_cutoff=evidence_cutoff,
            calculation_end=calculation_end,
        )
    except ShadowInputUnavailable as exc:
        unavailable = _unavailable(exc.reason)
        return [
            ShadowUnitResult(
                announcement_unit_id=unit.unit_id,
                announcement_unit_revision_id=unit.revision_id,
                comparable=unavailable,
                supply_amount_manwon=unit.supply_amount_manwon,
                valuation_basis="COMPLETED_HOME_REFERENCE",
                model_version="new-supply-reference-shadow-v1",
                evidence_cutoff_date=evidence_cutoff,
            )
            for unit in units
        ]

    market_as_of = max(
        (item.contract_date for item in transactions),
        default=evidence_cutoff,
    )
    results = []
    for unit in units:
        comparable = (
            _unavailable("TARGET_AREA_INVALID")
            if unit.area_m2 is None or unit.area_m2 <= 0
            else select_new_supply_reference(
                target_area_m2=unit.area_m2,
                transactions=transactions,
                comparable_end_date=evidence_cutoff,
            )
        )
        results.append(
            ShadowUnitResult(
                announcement_unit_id=unit.unit_id,
                announcement_unit_revision_id=unit.revision_id,
                comparable=comparable,
                supply_amount_manwon=unit.supply_amount_manwon,
                valuation_basis="COMPLETED_HOME_REFERENCE",
                model_version="new-supply-reference-shadow-v1",
                market_as_of_date=market_as_of,
                evidence_cutoff_date=evidence_cutoff,
                comparable_end_date=evidence_cutoff,
                index_code=(
                    f"RAW_APT_SALE_{bjd_prefix}_{gu_name}_"
                    f"{'+'.join(dong_names)}"
                ),
            )
        )
    return results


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
                supply_amount_manwon=unit.supply_amount_manwon,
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
                supply_amount_manwon=unit.supply_amount_manwon,
                market_as_of_date=context.market_as_of_date,
                evidence_cutoff_date=context.evidence_cutoff_date,
                comparable_end_date=context.comparable_end_date,
                index_code=context.index_code,
                index_reference_month=context.index_reference_month,
            )
        )
    return results


def _load_new_supply_region(
    conn,
    *,
    announcement_id: int,
) -> tuple[str, str, tuple[str, ...]]:
    row = conn.execute(
        """
        SELECT announcement.gu_name, announcement.bjd_code, announcement.title,
               raw.address
        FROM housing_announcements announcement
        LEFT JOIN LATERAL (
            SELECT item->>'HSSPLY_ADRES' AS address
            FROM raw_payload payload
            CROSS JOIN LATERAL jsonb_array_elements(payload.payload->'data') item
            WHERE payload.source_code=announcement.source_code
              AND item->>'PBLANC_NO'=announcement.source_ref_id
            ORDER BY payload.fetched_at DESC, payload.id DESC
            LIMIT 1
        ) raw ON true
        WHERE announcement.id=%s
        """,
        (announcement_id,),
    ).fetchone()
    if row is None:
        raise ShadowInputUnavailable("ANNOUNCEMENT_NOT_FOUND")

    evidence = f"{row['address'] or ''} {row['title'] or ''}"
    alias = next(
        (
            area
            for keyword, area in NEW_SUPPLY_REFERENCE_AREAS.items()
            if keyword in evidence
        ),
        None,
    )
    gu_name = (
        alias[0]
        if alias is not None
        else row["gu_name"] or _infer_gu_name(row["address"], row["title"])
    )
    if gu_name is None:
        raise ShadowInputUnavailable("TARGET_REGION_UNRESOLVED")
    root = conn.execute(
        """
        SELECT bjd_code
        FROM region_code
        WHERE gu_name=%s AND dong_name IS NULL AND is_active=true
        """,
        (gu_name,),
    ).fetchall()
    if len(root) != 1:
        raise ShadowInputUnavailable("TARGET_REGION_UNRESOLVED")
    dong_names = alias[1] if alias is not None else _infer_dong_names(gu_name, evidence)
    if not dong_names:
        raise ShadowInputUnavailable("TARGET_REGION_UNRESOLVED")
    return gu_name, root[0]["bjd_code"][:5], dong_names


def _infer_gu_name(address: str | None, title: str | None) -> str | None:
    evidence = f"{address or ''} {title or ''}".replace(" ", "")
    for gu_name in active_gu_names():
        packed = gu_name.replace(" ", "")
        if packed in evidence:
            return gu_name
        parts = gu_name.split()
        if len(parts) == 2:
            city, district = parts
            district_stem = district.removesuffix("구")
            if city in evidence and district_stem in evidence:
                return gu_name
    return None


def _infer_dong_names(gu_name: str, evidence: str) -> tuple[str, ...]:
    packed = evidence.replace(" ", "")
    return tuple(
        dong_name
        for dong_name, _bjd_code in active_dong_index().get(gu_name, ())
        if dong_name.replace(" ", "") in packed
    )


def _load_new_supply_reference_transactions(
    conn,
    *,
    bjd_prefix: str,
    dong_names: tuple[str, ...],
    evidence_cutoff: date,
    calculation_end: datetime,
) -> list[ReferenceTransaction]:
    start = _subtract_months(evidence_cutoff, 12)
    rows = conn.execute(
        """
        WITH latest_tx AS (
            SELECT DISTINCT ON (transaction_id) *
            FROM transaction_revision
            WHERE known_at < %s
            ORDER BY transaction_id, known_at DESC, revision_no DESC, id DESC
        )
        SELECT tx.id, tx.complex_name, tx.area_m2, tx.price_manwon,
               tx.contract_date, tx.dealing_type
        FROM latest_tx tx
        JOIN real_estate_transactions source ON source.id=tx.transaction_id
        WHERE left(tx.bjd_code, 5)=%s
          AND source.dong_name=ANY(%s)
          AND tx.contract_date > %s AND tx.contract_date <= %s
          AND tx.property_type='APARTMENT'
          AND tx.property_interest='COMPLETED_OWNERSHIP'
          AND tx.source_status='ACTIVE'
          AND tx.complex_name IS NOT NULL
          AND tx.area_m2 > 0
          AND tx.price_manwon > 0
        ORDER BY tx.contract_date, tx.id
        """,
        (calculation_end, bjd_prefix, list(dong_names), start, evidence_cutoff),
    ).fetchall()
    return [
        ReferenceTransaction(
            transaction_revision_id=row["id"],
            complex_key=normalize_complex_name(row["complex_name"])
            or f"transaction-{row['id']}",
            area_m2=row["area_m2"],
            price_manwon=Decimal(row["price_manwon"]),
            contract_date=row["contract_date"],
            dealing_type=row["dealing_type"],
        )
        for row in rows
    ]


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
        SELECT latest.id, latest.announcement_unit_id, latest.exclusive_area_m2,
               unit.supply_amount_manwon
        FROM latest
        JOIN announcement_unit unit ON unit.id=latest.announcement_unit_id
        WHERE revision_action='UPSERT'
        ORDER BY announcement_unit_id
        """,
        (announcement_id, calculation_end),
    ).fetchall()
    return [
        _UnitRevision(
            row["announcement_unit_id"],
            row["id"],
            row["exclusive_area_m2"],
            row["supply_amount_manwon"],
        )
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
