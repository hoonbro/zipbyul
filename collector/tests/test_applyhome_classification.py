"""공공지원민간임대 분류 제외와 count 보존 회귀 테스트."""

import httpx
import pytest

from jipbyul_collector.adapters import applyhome, base
from jipbyul_collector.adapters.applyhome import (
    ApplyhomePblPvtRentAdapter,
    _map_supply,
    _unranked_summary,
)


@pytest.mark.parametrize(
    "raw_name, expected",
    [
        # 청약홈 ApplyhomeInfoDetailSvc가 실제로 주는 HOUSE_DTL_SECD_NM/HOUSE_SECD_NM 값.
        ("민영", "PRIVATE_SALE"),
        ("국민", "PUBLIC_SALE"),          # 국민주택(공공분양·신혼희망타운 재원) 회귀 방지
        ("신혼희망타운", "PUBLIC_SALE"),
        ("국민임대", "NATIONAL_RENTAL"),  # '국민' 부분일치보다 우선해야 함
        ("무순위", "UNRANKED"),
        ("불법행위 재공급", "UNRANKED"),
    ],
)
def test_map_supply_covers_applyhome_house_secd_values(raw_name, expected):
    assert _map_supply(raw_name) == expected


def test_unranked_summary_keeps_project_review_evidence():
    item = {
        "HSSPLY_ADRES": "서울특별시 중구 황학동 1756번지 일원",
        "TOT_SUPLY_HSHLDCO": 19,
        "MVN_PREARNGE_YM": "202807",
        "BSNS_MBY_NM": "황학동청계지역주택조합",
    }

    assert _unranked_summary(item) == {
        "공급위치": "서울특별시 중구 황학동 1756번지 일원",
        "총공급세대수": 19,
        "입주예정월": "202807",
        "사업주체": "황학동청계지역주택조합",
    }


def test_generic_public_support_rental_stays_raw_and_is_counted_as_excluded(
    monkeypatch, postgres_get_conn
):
    explicit = _item("YOUTH-1", "강동구 청년안심주택 추가모집", "강동구 성내동 1")
    generic = _item("GENERIC-1", "은평뉴타운 공공지원민간임대", "은평구 진관동 1")

    def respond(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, request=request, json={"data": [explicit, generic]})

    monkeypatch.setattr(base, "get_conn", postgres_get_conn)
    monkeypatch.setattr(applyhome, "get_conn", postgres_get_conn)
    monkeypatch.setattr("jipbyul_collector.normalize.announcement.get_conn", postgres_get_conn)
    monkeypatch.setattr(applyhome, "active_sido_names", lambda: ("서울",))
    monkeypatch.setattr(applyhome, "active_gu_names", lambda: ("강동구", "은평구"))
    monkeypatch.setattr(applyhome, "active_dong_index", lambda: {
        "강동구": (("성내동", "1174010200"),),
        "은평구": (("진관동", "1138011000"),),
    })
    with postgres_get_conn() as conn:
        conn.execute("DELETE FROM notification_logs")
        conn.execute("DELETE FROM domain_event")
        conn.execute("DELETE FROM housing_announcements WHERE source_code='APPLYHOME_PBLPVTRENT'")
        conn.execute("DELETE FROM raw_payload WHERE source_code='APPLYHOME_PBLPVTRENT'")
        conn.execute("DELETE FROM collect_job_log WHERE source_code='APPLYHOME_PBLPVTRENT'")
        conn.execute("DELETE FROM source_health_status WHERE source_code='APPLYHOME_PBLPVTRENT'")

    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        result = ApplyhomePblPvtRentAdapter(client).run_logged()

    assert result.status == "SUCCESS"
    assert result.fetched_count == 2
    assert result.new_count == 1
    assert result.excluded_count == 1
    assert result.duplicate_count == 0

    with postgres_get_conn() as conn:
        announcements = conn.execute(
            """
            SELECT source_ref_id, supply_type FROM housing_announcements
            WHERE source_code='APPLYHOME_PBLPVTRENT'
            """
        ).fetchall()
        raw_count = conn.execute(
            "SELECT count(*) FROM raw_payload WHERE source_code='APPLYHOME_PBLPVTRENT'"
        ).fetchone()["count"]
        log_excluded = conn.execute(
            """
            SELECT excluded_count FROM collect_job_log
            WHERE source_code='APPLYHOME_PBLPVTRENT' ORDER BY id DESC LIMIT 1
            """
        ).fetchone()["excluded_count"]

    assert [dict(row) for row in announcements] == [
        {"source_ref_id": "YOUTH-1", "supply_type": "YOUTH_SAFE_HOUSE"}
    ]
    assert raw_count == 1
    assert log_excluded == 1


def _item(ref: str, title: str, address: str) -> dict:
    return {
        "PBLANC_NO": ref,
        "HOUSE_NM": title,
        "HSSPLY_ADRES": f"서울특별시 {address}",
        "SUBSCRPT_AREA_CODE_NM": "서울",
        "SUBSCRPT_RCEPT_BGNDE": "20250916",
        "SUBSCRPT_RCEPT_ENDDE": "20250917",
        "PRZWNER_PRESNATN_DE": "20250922",
    }
