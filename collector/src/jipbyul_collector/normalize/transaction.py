"""real_estate_transactions 정규화 + upsert + TRANSACTION_NEW 이벤트."""
import hashlib
import logging
from datetime import date, datetime

from ..contract_enums import TRADE_TYPES, require_contract_value
from .complex_registry import refresh_housing_complex

logger = logging.getLogger(__name__)


def _property_type(source_code: str) -> str:
    if source_code.startswith("MOLIT_APT_"):
        return "APARTMENT"
    if source_code.startswith("MOLIT_OFFI_"):
        return "OFFICETEL"
    if source_code.startswith("MOLIT_VILLA_"):
        return "MULTI_FAMILY"
    return "UNKNOWN"


def _property_interest(source_code: str, trade_type: str) -> str:
    # DATA-01 의미 검증 전에는 기존에 확정한 완공 아파트 매매만 분류한다.
    if source_code == "MOLIT_APT_TRADE" and trade_type == "SALE":
        return "COMPLETED_OWNERSHIP"
    return "UNKNOWN"


def _append_revision_if_changed(conn, transaction_id: int) -> int | None:
    """현재 read model이 직전 revision과 다를 때만 known-at 이력을 추가한다."""
    row = conn.execute(
        """
        WITH latest AS (
            SELECT *
            FROM transaction_revision
            WHERE transaction_id = %s
            ORDER BY revision_no DESC
            LIMIT 1
        )
        INSERT INTO transaction_revision
            (transaction_id, revision_no, source_code, source_item_key,
             source_occurrence, property_type, property_interest, trade_type,
             bjd_code, complex_id, project_id, identity_status, complex_name,
             area_m2, floor, build_year, price_manwon, contract_date,
             dealing_type, source_status, cancelled_at, known_at,
             supersedes_revision_id, source_snapshot_id)
        SELECT
            tx.id, COALESCE(latest.revision_no, 0) + 1,
            tx.source_code, tx.source_item_key, tx.source_occurrence,
            tx.property_type, tx.property_interest, tx.trade_type, tx.bjd_code,
            tx.complex_id, tx.project_id, tx.identity_status, tx.complex_name,
            tx.area_m2, tx.floor, tx.build_year, tx.price_manwon,
            tx.contract_date, tx.dealing_type, tx.source_status,
            tx.cancelled_at, now(), latest.id, tx.reconciliation_batch_id
        FROM real_estate_transactions tx
        LEFT JOIN latest ON true
        WHERE tx.id = %s
          AND (
            latest.id IS NULL
            OR ROW(
                latest.source_code, latest.source_item_key,
                latest.source_occurrence, latest.property_type,
                latest.property_interest, latest.trade_type, latest.bjd_code,
                latest.complex_id, latest.project_id, latest.identity_status,
                latest.complex_name, latest.area_m2, latest.floor,
                latest.build_year, latest.price_manwon, latest.contract_date,
                latest.dealing_type, latest.source_status, latest.cancelled_at
            ) IS DISTINCT FROM ROW(
                tx.source_code, tx.source_item_key, tx.source_occurrence,
                tx.property_type, tx.property_interest, tx.trade_type,
                tx.bjd_code, tx.complex_id, tx.project_id, tx.identity_status,
                tx.complex_name, tx.area_m2, tx.floor, tx.build_year,
                tx.price_manwon, tx.contract_date, tx.dealing_type,
                tx.source_status, tx.cancelled_at
            )
          )
        RETURNING id
        """,
        (transaction_id, transaction_id),
    ).fetchone()
    if row is None:
        return None

    revision_id = row["id"]
    conn.execute(
        """
        INSERT INTO transaction_price_component
            (transaction_revision_id, total_reported_price_manwon,
             market_price_coverage, component_reconciliation_status)
        SELECT id, price_manwon, 'TOTAL_REPORTED_RIGHT_PRICE', 'NOT_CHECKED'
        FROM transaction_revision
        WHERE id = %s
          AND trade_type = 'PRESALE'
          AND price_manwon > 0
        """,
        (revision_id,),
    )
    return revision_id


def unlink_complex_transactions(conn, complex_id) -> int:
    """단지 승격이 취소·반려될 때 그 단지에 붙은 실거래 연결을 해제한다.

    매칭 키로 다시 유도하지 않고 실제로 연결된 `complex_id`를 기준으로 지운다.
    승인 이후 원천 주소나 이름이 바뀌어 키가 달라졌더라도 남은 연결이 없어야 한다.
    revision은 삭제하지 않고 해제 사실을 새 revision으로 append한다.
    """
    rows = conn.execute(
        """
        UPDATE real_estate_transactions tx
        SET complex_id = NULL, identity_status = 'UNVERIFIED'
        WHERE tx.complex_id = %s
        RETURNING tx.id
        """,
        (complex_id,),
    ).fetchall()
    for row in rows:
        _append_revision_if_changed(conn, row["id"])
    return len(rows)


def link_verified_complex_transactions(conn, complex_id) -> int:
    """VERIFIED 승격된 canonical 단지의 실거래에 canonical identity를 부여한다.

    거래가 지번을 신고했으면 지번 키로만 판정한다. 지번이 다르면 표기명이 같아도
    연결하지 않는다(마곡엠밸리1~12단지처럼 이름이 겹치는 단지의 오연결 방지).
    지번이 없는 거래에 한해 정규화 단지명으로 판정하며, 그 이름이 자치구 안에서
    유일할 때만 인정한다. 두 키가 모두 모호하면 한 건도 연결하지 않는다.

    사람이 승인한 단지에서만 호출되며, known_at은 연결이 확정된 현재 시각이다.
    과거 시점의 계산은 이 연결을 보지 못한다(§17-1.4 과거 vintage 합성 금지).
    """
    rows = conn.execute(
        """
        UPDATE real_estate_transactions tx
        SET complex_id = %s, identity_status = 'VERIFIED'
        FROM margin_complex_match_key key
        WHERE key.complex_id = %s
          AND tx.gu_name = key.gu_name
          AND CASE
            WHEN nullif(tx.jibun, '') IS NOT NULL THEN
              key.jibun_unique
                AND tx.dong_name = key.dong_name
                AND tx.jibun = key.jibun
            ELSE
              key.name_unique
                AND regexp_replace(
                      regexp_replace(tx.complex_name, '\\([^)]*\\)', '', 'g'),
                      '[[:space:]]', '', 'g'
                    ) = key.complex_norm
          END
          AND (tx.complex_id IS DISTINCT FROM %s OR tx.identity_status <> 'VERIFIED')
        RETURNING tx.id
        """,
        (complex_id, complex_id, complex_id),
    ).fetchall()
    for row in rows:
        _append_revision_if_changed(conn, row["id"])
    return len(rows)


def _make_hash(*parts) -> str:
    raw = "|".join(str(p) for p in parts)
    return hashlib.sha256(raw.encode()).hexdigest()


def _parse_price(val: str | None) -> int | None:
    if not val:
        return None
    return int(val.replace(",", "").strip())


def _parse_rgst_date(val: str | None) -> date | None:
    """YY.MM.DD → date. 공백/None → None."""
    if not val or not val.strip():
        return None
    try:
        return datetime.strptime(val.strip(), "%y.%m.%d").date()
    except ValueError:
        return None


def transaction_fingerprint(
    bjd_code: str,
    complex_name: str | None,
    area_m2: float | None,
    contract_date: date,
    floor: int | None,
    price_manwon: int | None,
    trade_type: str,
) -> str:
    """취소 응답에도 공통으로 남는 업무 필드 기반 원천 식별 fingerprint."""
    return _make_hash(
        bjd_code,
        complex_name or "",
        str(area_m2 or ""),
        str(contract_date),
        str(floor or ""),
        str(price_manwon or ""),
        trade_type,
    )


def _occurrence_hash(fingerprint: str, occurrence: int) -> str:
    # occurrence=1은 V30까지의 dedup_hash와 완전히 같아야 기존 행과 충돌 갱신된다.
    return fingerprint if occurrence == 1 else _make_hash(fingerprint, f"occurrence:{occurrence}")


def upsert_transaction(
    conn,
    source_code: str,
    bjd_code: str,
    gu_name: str,
    dong_name: str | None,
    complex_name: str | None,
    trade_type: str,      # SALE / JEONSE / MONTHLY
    area_m2: float | None,
    floor: int | None,
    price_manwon: int | None,
    contract_year: int,
    contract_month: int,
    contract_day: int,
    rgst_date_str: str | None,
    emitter,
    build_year: int | None = None,  # 연식(안전마진 신축 보정, V10)
    building_dong: str | None = None,  # 건물 동(아파트 매매 aptDong)
    dealing_type: str | None = None,   # 거래유형(중개/직거래, 매매만)
    jibun: str | None = None,
    land_area_m2: float | None = None,  # 대지권면적(빌라 매매 landAr)
    monthly_rent_manwon: int | None = None,  # 월세액(월세만, price_manwon은 보증금)
    source_item_key: str | None = None,
    source_occurrence: int = 1,
    cancelled: bool = False,
    cancelled_at_str: str | None = None,
    reconciliation_batch_id: int | None = None,
) -> bool:
    """
    Returns True if INSERT (신규 등록 → TRANSACTION_NEW 발행).
    """
    require_contract_value("trade_type", trade_type, TRADE_TYPES)
    contract_date = date(contract_year, contract_month, contract_day)
    contract_month_str = f"{contract_year}-{contract_month:02d}"

    fingerprint = transaction_fingerprint(
        bjd_code,
        complex_name,
        area_m2,
        contract_date,
        floor,
        price_manwon,
        trade_type,
    )
    dedup_hash = _occurrence_hash(fingerprint, source_occurrence)

    registered_at = _parse_rgst_date(rgst_date_str)
    cancelled_at = _parse_rgst_date(cancelled_at_str)
    property_type = _property_type(source_code)
    property_interest = _property_interest(source_code, trade_type)

    if cancelled:
        # 동일 snapshot의 정상 행 또는 기존 적재 행 중 가장 낮은 미취소 occurrence를 갱신한다.
        # 이미 같은 occurrence가 취소됐다면 재수집은 멱등 갱신으로 끝난다.
        existing = conn.execute(
            """
            SELECT id, gu_name, complex_name, cancelled, cancelled_at
            FROM real_estate_transactions
            WHERE source_code = %s
              AND source_item_key = %s
              AND source_occurrence = %s
            FOR UPDATE
            """,
            (source_code, source_item_key, source_occurrence),
        ).fetchone()
        if (
            existing is not None
            and existing["cancelled"]
            and cancelled_at is not None
            and existing["cancelled_at"] != cancelled_at
        ):
            # 같은 fingerprint의 별도 취소일이면 다음 미취소 occurrence를 찾는다.
            existing = None
        if existing is None:
            existing = conn.execute(
                """
                SELECT id, gu_name, complex_name, cancelled, cancelled_at
                FROM real_estate_transactions
                WHERE source_code = %s
                  AND cancelled = false
                  AND (source_item_key = %s OR (source_item_key IS NULL AND dedup_hash = %s))
                ORDER BY source_occurrence, id
                LIMIT 1
                FOR UPDATE
                """,
                (source_code, source_item_key, fingerprint),
            ).fetchone()
        if existing is not None:
            conn.execute(
                """
                UPDATE real_estate_transactions
                SET source_item_key = COALESCE(source_item_key, %s),
                    property_type = %s,
                    property_interest = %s,
                    source_status = 'CANCELLED',
                    cancelled = true,
                    cancelled_at = COALESCE(%s, cancelled_at),
                    reconciliation_batch_id = %s,
                    collected_at = now()
                WHERE id = %s
                """,
                (
                    source_item_key,
                    property_type,
                    property_interest,
                    cancelled_at,
                    reconciliation_batch_id,
                    existing["id"],
                ),
            )
            _append_revision_if_changed(conn, existing["id"])
            refresh_housing_complex(conn, existing["gu_name"], existing["complex_name"])
            return False

    row = conn.execute(
        """
        INSERT INTO real_estate_transactions
            (source_code, bjd_code, gu_name, dong_name, complex_name,
             trade_type, area_m2, floor, price_manwon,
             contract_date, contract_month, registered_at, build_year, dedup_hash,
             building_dong, dealing_type, jibun, land_area_m2, monthly_rent_manwon,
             source_item_key, source_occurrence, source_status, cancelled, cancelled_at,
             reconciliation_batch_id, property_type, property_interest)
        VALUES
            (%s, %s, %s, %s, %s,
             %s, %s, %s, %s,
             %s, %s, %s, %s, %s,
             %s, %s, %s, %s, %s,
             %s, %s, %s, %s, %s,
             %s, %s, %s)
        ON CONFLICT (dedup_hash) DO UPDATE
            SET build_year = EXCLUDED.build_year,
                building_dong = EXCLUDED.building_dong,
                dealing_type = EXCLUDED.dealing_type,
                jibun = EXCLUDED.jibun,
                land_area_m2 = EXCLUDED.land_area_m2,
                monthly_rent_manwon = EXCLUDED.monthly_rent_manwon,
                source_item_key = COALESCE(real_estate_transactions.source_item_key,
                                           EXCLUDED.source_item_key),
                reconciliation_batch_id = EXCLUDED.reconciliation_batch_id,
                property_type = EXCLUDED.property_type,
                property_interest = EXCLUDED.property_interest,
                collected_at = now()
        RETURNING id, (xmax = 0) AS is_insert
        """,
        (
            source_code, bjd_code, gu_name, dong_name, complex_name,
            trade_type, area_m2, floor, price_manwon,
            contract_date, contract_month_str, registered_at, build_year, dedup_hash,
            building_dong, dealing_type, jibun, land_area_m2, monthly_rent_manwon,
            source_item_key, source_occurrence,
            "CANCELLED" if cancelled else "ACTIVE", cancelled, cancelled_at,
            reconciliation_batch_id, property_type, property_interest,
        ),
    ).fetchone()

    if row is None:
        return False

    tx_id     = row["id"]
    is_insert = row["is_insert"]

    _append_revision_if_changed(conn, tx_id)

    if is_insert and not cancelled:
        emitter(conn, "TRANSACTION_NEW", "TRANSACTION", tx_id,
                gu_name, bjd_code, 1, f"TX_NEW:{dedup_hash}")

    refresh_housing_complex(conn, gu_name, complex_name)

    return bool(is_insert and not cancelled)
