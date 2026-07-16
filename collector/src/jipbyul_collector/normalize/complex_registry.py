"""실거래 기반 단지 canonical key와 검색 레지스트리 writer."""

import re

from ..common.db import get_conn


def normalize_complex_name(name: str | None) -> str | None:
    """공백·괄호·숫자·'차'를 제거하는 V10 canonical 규칙."""
    if not name:
        return None
    normalized = re.sub(r"[\s()0-9차]", "", name)
    return normalized or None


def refresh_housing_complex(conn, gu_name: str, complex_name: str | None) -> None:
    """한 단지의 active 실거래 집계를 같은 transaction에서 갱신한다."""
    complex_norm = normalize_complex_name(complex_name)
    if complex_norm is None:
        return
    row = conn.execute(
        """
        SELECT
            (array_agg(complex_name ORDER BY contract_date DESC, id DESC))[1] AS display_name,
            (array_agg(dong_name ORDER BY contract_date DESC, id DESC)
                FILTER (WHERE dong_name IS NOT NULL))[1] AS dong_name,
            (array_agg(build_year ORDER BY contract_date DESC, id DESC)
                FILTER (WHERE build_year IS NOT NULL))[1] AS build_year,
            count(*) AS transaction_count,
            count(DISTINCT source_code) AS source_count,
            max(contract_date) AS last_contract_date,
            (array_agg(price_manwon ORDER BY contract_date DESC, id DESC)
                FILTER (WHERE trade_type='SALE' AND price_manwon IS NOT NULL))[1]
                AS latest_sale_price_manwon
        FROM real_estate_transactions
        WHERE cancelled=false AND gu_name=%s
          AND regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g')=%s
        """,
        (gu_name, complex_norm),
    ).fetchone()
    if row["transaction_count"] == 0:
        conn.execute(
            "DELETE FROM housing_complex WHERE gu_name=%s AND complex_norm=%s",
            (gu_name, complex_norm),
        )
        return
    conn.execute(
        """
        INSERT INTO housing_complex
            (gu_name, complex_norm, display_name, dong_name, build_year,
             transaction_count, source_count, last_contract_date, latest_sale_price_manwon)
        VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
        ON CONFLICT (gu_name, complex_norm) DO UPDATE
        SET display_name=EXCLUDED.display_name,
            dong_name=EXCLUDED.dong_name,
            build_year=EXCLUDED.build_year,
            transaction_count=EXCLUDED.transaction_count,
            source_count=EXCLUDED.source_count,
            last_contract_date=EXCLUDED.last_contract_date,
            latest_sale_price_manwon=EXCLUDED.latest_sale_price_manwon,
            updated_at=now()
        """,
        (
            gu_name,
            complex_norm,
            row["display_name"],
            row["dong_name"],
            row["build_year"],
            row["transaction_count"],
            row["source_count"],
            row["last_contract_date"],
            row["latest_sale_price_manwon"],
        ),
    )


def backfill_housing_complexes() -> int:
    """외부 호출·domain event 없이 전체 registry를 멱등 재계산한다."""
    with get_conn() as conn:
        conn.execute("DELETE FROM housing_complex")
        result = conn.execute(
            """
            INSERT INTO housing_complex
                (gu_name, complex_norm, display_name, dong_name, build_year,
                 transaction_count, source_count, last_contract_date, latest_sale_price_manwon)
            SELECT gu_name,
                   regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g'),
                   (array_agg(complex_name ORDER BY contract_date DESC, id DESC))[1],
                   (array_agg(dong_name ORDER BY contract_date DESC, id DESC)
                       FILTER (WHERE dong_name IS NOT NULL))[1],
                   (array_agg(build_year ORDER BY contract_date DESC, id DESC)
                       FILTER (WHERE build_year IS NOT NULL))[1],
                   count(*), count(DISTINCT source_code), max(contract_date),
                   (array_agg(price_manwon ORDER BY contract_date DESC, id DESC)
                       FILTER (WHERE trade_type='SALE' AND price_manwon IS NOT NULL))[1]
            FROM real_estate_transactions
            WHERE cancelled=false AND complex_name IS NOT NULL
              AND regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g') <> ''
            GROUP BY gu_name, regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g')
            """
        )
        return result.rowcount
