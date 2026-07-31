"""LH/MOLIT의 부분 실패 상태와 기존 데이터 보존 회귀 테스트."""
from types import MethodType

import httpx
import pytest

from jipbyul_collector.adapters import base, lh, molit
from jipbyul_collector.adapters.lh import LhNoticeAdapter
from jipbyul_collector.adapters.molit import MolitAdapter
from jipbyul_collector.normalize.announcement import _make_hash


@pytest.mark.parametrize("failed_child", ["detail", "supply"])
def test_lh_child_failure_preserves_existing_detail(
    monkeypatch, postgres_get_conn, failed_child
):
    """child API 하나가 실패하면 기존 상세 전체를 그대로 유지한다."""
    source_ref_id = f"PAN-KEEP-{failed_child}"
    with postgres_get_conn() as conn:
        conn.execute("DELETE FROM raw_payload WHERE source_code = 'LH_NOTICE'")
        conn.execute(
            "DELETE FROM housing_announcements WHERE source_code = 'LH_NOTICE'"
        )
        announcement_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, pblanc_no, title, supply_type,
                 gu_name, summary_json, dedup_hash, presentation_type)
            VALUES
                ('LH_NOTICE', %s, %s, '기존 행복주택', 'HAPPY_HOUSE',
                 '강남구', '{}', %s, 'COMPLEX_RENTAL')
            RETURNING id
            """,
            (source_ref_id, source_ref_id, _make_hash("LH_NOTICE", source_ref_id)),
        ).fetchone()["id"]
        site_id = conn.execute(
            """
            INSERT INTO announcement_site
                (announcement_id, site_kind, name, address, gu_name, dedup_hash)
            VALUES (%s, 'COMPLEX', '기존 단지', '서울특별시 강남구 역삼동 1',
                    '강남구', %s)
            RETURNING id
            """,
            (announcement_id, _make_hash(announcement_id, "existing-site")),
        ).fetchone()["id"]
        conn.execute(
            """
            INSERT INTO announcement_offering
                (site_id, house_type, supply_count, dedup_hash)
            VALUES (%s, '26A', 10, %s)
            """,
            (site_id, _make_hash(site_id, "26A")),
        )
        conn.execute(
            """
            INSERT INTO announcement_attachment
                (announcement_id, file_type, file_name, file_url, dedup_hash)
            VALUES (%s, '공고문', '기존.pdf', 'https://example.com/existing.pdf', %s)
            """,
            (announcement_id, _make_hash(announcement_id, "existing-attachment")),
        )

    monkeypatch.setattr(lh, "get_conn", postgres_get_conn)
    monkeypatch.setattr(base, "get_conn", postgres_get_conn)
    monkeypatch.setattr(
        "jipbyul_collector.normalize.announcement.get_conn", postgres_get_conn
    )
    monkeypatch.setattr(
        "jipbyul_collector.normalize.announcement_detail.get_conn", postgres_get_conn
    )

    def respond(request: httpx.Request) -> httpx.Response:
        is_detail = "lhLeaseNoticeDtlInfo1" in str(request.url)
        is_supply = "lhLeaseNoticeSplInfo1" in str(request.url)
        if (failed_child == "detail" and is_detail) or (
            failed_child == "supply" and is_supply
        ):
            raise httpx.ReadTimeout(f"{failed_child} timeout", request=request)
        if is_detail:
            return httpx.Response(
                200,
                request=request,
                json=[{}, {"dsEtcInfo": [{"ARAG_RCR_HSH_CTS": "서울특별시 강남구"}]}],
            )
        return httpx.Response(200, request=request, json=[{}, {"dsList01": []}])

    item = {
        "PAN_ID": source_ref_id,
        "PAN_NM": "기존 행복주택 갱신 공고",
        "AIS_TP_CD_NM": "행복주택",
        "CNP_CD_NM": "서울특별시",
        "PAN_SS": "공고중",
        "DTL_URL": "https://example.com/notice",
    }
    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        LhNoticeAdapter(client)._process_item(item, ("강남구",))

    with postgres_get_conn() as conn:
        child_counts = conn.execute(
            """
            SELECT
                (SELECT count(*) FROM announcement_site WHERE announcement_id = %s) AS sites,
                (SELECT count(*) FROM announcement_offering o
                    JOIN announcement_site s ON s.id = o.site_id
                    WHERE s.announcement_id = %s) AS offerings,
                (SELECT count(*) FROM announcement_attachment
                    WHERE announcement_id = %s) AS attachments
            """,
            (announcement_id, announcement_id, announcement_id),
        ).fetchone()

    expected = {"sites": 1, "offerings": 1, "attachments": 1}
    actual = {key: child_counts[key] for key in expected}
    assert actual == expected


def test_replace_detail_binds_complex_norm_for_complex_sites_only(
    monkeypatch, postgres_get_conn
):
    """COMPLEX 사이트는 registry 규칙으로 complex_norm이 채워지고, PROPERTY는 null이다."""
    from jipbyul_collector.normalize import announcement_detail

    monkeypatch.setattr(announcement_detail, "get_conn", postgres_get_conn)
    source_ref_id = "PAN-COMPLEX-LINK"
    with postgres_get_conn() as conn:
        conn.execute(
            "DELETE FROM housing_announcements WHERE source_ref_id = %s", (source_ref_id,)
        )
        conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, pblanc_no, title, supply_type,
                 gu_name, summary_json, dedup_hash, presentation_type)
            VALUES ('LH_NOTICE', %s, %s, '결합 검증', 'PURCHASE_RENTAL',
                    '마포구', '{}', %s, 'SCATTERED_RENTAL')
            """,
            (source_ref_id, source_ref_id, _make_hash("LH_NOTICE", source_ref_id)),
        )

    announcement_detail.replace_announcement_detail(
        "LH_NOTICE",
        source_ref_id,
        presentation_type="SCATTERED_RENTAL",
        recruitment_type="NEW",
        target_groups=[],
        published_date=None,
        notice_status="공고중",
        regions=[],
        schedules=[],
        sites=[
            {"site_kind": "COMPLEX", "name": "마포 래미안 2차", "gu_name": "마포구"},
            {"site_kind": "PROPERTY", "name": "마포 다가구 매입 3호", "gu_name": "마포구"},
        ],
        attachments=[],
    )

    with postgres_get_conn() as conn:
        rows = conn.execute(
            """
            SELECT s.site_kind, s.complex_norm
            FROM announcement_site s
            JOIN housing_announcements a ON a.id = s.announcement_id
            WHERE a.source_ref_id = %s
            ORDER BY s.site_kind
            """,
            (source_ref_id,),
        ).fetchall()

    by_kind = {r["site_kind"]: r["complex_norm"] for r in rows}
    # '마포 래미안 2차' → 공백·숫자·'차' 제거 → '마포래미안'
    assert by_kind["COMPLEX"] == "마포래미안"
    assert by_kind["PROPERTY"] is None


def test_molit_partial_scope_is_not_reported_as_success(monkeypatch, postgres_get_conn):
    """일부 scope 실패는 job과 source health 모두 PARTIAL로 기록한다."""
    with postgres_get_conn() as conn:
        conn.execute(
            "DELETE FROM collect_job_log WHERE source_code = 'MOLIT_APT_TRADE'"
        )
        conn.execute(
            "DELETE FROM source_health_status WHERE source_code = 'MOLIT_APT_TRADE'"
        )

    monkeypatch.setattr(base, "get_conn", postgres_get_conn)
    monkeypatch.setattr(molit, "get_conn", postgres_get_conn)
    monkeypatch.setattr(molit, "collection_sigungu", lambda: {"11680": "강남구"})
    monkeypatch.setattr(molit, "_recent_months", lambda count: ["202607", "202606"])

    adapter = MolitAdapter(httpx.Client(transport=httpx.MockTransport(lambda request: None)))
    adapter._ENDPOINTS = [
        (
            "MOLIT_APT_TRADE",
            "RTMSDataSvcAptTradeDev",
            "getRTMSDataSvcAptTradeDev",
            "SALE",
        )
    ]
    attempted_scopes = []

    def collect_one(
        self, source_code, service_name, operation, lawd_cd, gu_name, deal_ymd, trade_type
    ):
        attempted_scopes.append((source_code, lawd_cd, deal_ymd))
        if deal_ymd == "202606":
            raise httpx.ReadTimeout("simulated region-month timeout")
        self._last_collect_total = 1
        return 1

    adapter._collect_one = MethodType(collect_one, adapter)
    adapter.run_logged()
    adapter.client.close()

    with postgres_get_conn() as conn:
        result = conn.execute(
            """
            SELECT status, fetched_count, new_count, attempted_count,
                   succeeded_count, failed_count, failure_reasons
            FROM collect_job_log
            WHERE source_code = 'MOLIT_APT_TRADE'
            ORDER BY id DESC
            LIMIT 1
            """
        ).fetchone()
        health = conn.execute(
            """
            SELECT last_status, last_partial_at, last_failure_scope
            FROM source_health_status
            WHERE source_code = 'MOLIT_APT_TRADE'
            """
        ).fetchone()

    assert attempted_scopes == [
        ("MOLIT_APT_TRADE", "11680", "202607"),
        ("MOLIT_APT_TRADE", "11680", "202606"),
    ]
    assert result["fetched_count"] == 1
    assert result["new_count"] == 1
    assert result["status"] == "PARTIAL"
    assert result["attempted_count"] == 2
    assert result["succeeded_count"] == 1
    assert result["failed_count"] == 1
    assert result["failure_reasons"][0]["period"] == "202606"
    assert result["failure_reasons"][0]["error_code"] == "HTTP_TIMEOUT"
    assert health["last_status"] == "PARTIAL"
    assert health["last_partial_at"] is not None
    assert health["last_failure_scope"][0]["region"] == "11680"
