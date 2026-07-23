"""모집공고 PDF DATA-02 추출·provenance 회귀 테스트."""

import hashlib
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

import httpx

from jipbyul_collector.adapters import announcement_pdf
from jipbyul_collector.adapters.announcement_pdf import (
    AnnouncementPdfAdapter,
    _extract_official_pdf_url,
)
from jipbyul_collector.extract.announcement_pdf import extract_text
from jipbyul_collector.normalize.announcement_pdf import persist_transient_extraction


def test_extracts_price_tiers_required_option_remaining_count_and_move_in():
    fixture = Path(__file__).parents[1] / "fixtures" / "applyhome_announcement_pdf_text.txt"

    result = extract_text(fixture.read_text(encoding="utf-8"), page_count=12)

    assert result.planned_move_in_ym == "2028-07"
    assert result.remaining_household_count == 19
    assert result.required_options_by_house_type == {"39.6950": 1_500}
    assert result.page_count == 12
    assert [tier.price_manwon for tier in result.price_tiers] == [72_420, 74_826]
    assert [tier.available_count for tier in result.price_tiers] == [7, 12]
    assert result.price_tiers[0].building_dong == "101동"
    assert (result.price_tiers[0].floor_min, result.price_tiers[0].floor_max) == (3, 5)
    assert all(tier.required_fixed_option_manwon == 1_500 for tier in result.price_tiers)


def test_extracts_real_applyhome_layout_price_tiers_without_treating_options_as_required():
    fixture = (
        Path(__file__).parents[1]
        / "fixtures"
        / "applyhome_cheonggye10_layout_text.txt"
    )

    result = extract_text(fixture.read_text(encoding="utf-8"), page_count=16)

    assert result.planned_move_in_ym == "2028-07"
    assert result.remaining_household_count == 19
    assert [
        (
            tier.house_type,
            tier.price_manwon,
            tier.available_count,
            tier.floor_min,
            tier.floor_max,
        )
        for tier in result.price_tiers
    ] == [
        ("39.6950", 72_826, 2, 6, 7),
        ("39.6950", 73_826, 12, 8, 12),
        ("39.6950", 74_826, 5, 14, 17),
    ]
    assert {tier.building_dong for tier in result.price_tiers} == {"101동,104동"}
    assert result.required_options_by_house_type == {}
    assert all(tier.required_fixed_option_manwon is None for tier in result.price_tiers)


def test_discovers_only_unique_official_applyhome_pdf_for_same_announcement():
    expected = (
        "https://static.applyhome.co.kr/ai/aia/getAtchmnfl.do"
        "?houseManageNo=2026910175&pblancNo=2026910175"
        "&atchmnflSeqNo=1877044&atchmnflSn=2"
    )
    html = f"""
    <html><body>
      <a href="{expected}">모집공고문 보기</a>
      <a href="https://example.com/notice.pdf">외부 링크</a>
    </body></html>
    """

    assert (
        _extract_official_pdf_url(html, expected_pblanc_no="2026910175")
        == expected
    )
    assert (
        _extract_official_pdf_url(html, expected_pblanc_no="DIFFERENT")
        is None
    )


def test_discovers_and_registers_official_applyhome_attachment(
    monkeypatch,
    postgres_get_conn,
):
    source_ref_id = f"2099{uuid4().int % 10**6:06d}"
    source_url = (
        "https://www.applyhome.co.kr/ai/aia/"
        "selectAPTRemndrLttotPblancDetailView.do"
        f"?houseManageNo={source_ref_id}&pblancNo={source_ref_id}"
    )
    pdf_url = (
        "https://static.applyhome.co.kr/ai/aia/getAtchmnfl.do"
        f"?houseManageNo={source_ref_id}&pblancNo={source_ref_id}"
        "&atchmnflSeqNo=1&atchmnflSn=2"
    )
    html = f'<html><body><a href="{pdf_url}">모집공고문 보기</a></body></html>'

    def respond(request: httpx.Request) -> httpx.Response:
        assert request.headers["user-agent"].startswith("Mozilla/5.0")
        return httpx.Response(
            200,
            request=request,
            headers={"content-type": "text/html;charset=UTF-8"},
            text=html,
        )

    monkeypatch.setattr(announcement_pdf, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        announcement_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, source_url, dedup_hash, property_type)
            VALUES ('APPLYHOME_UNRANKED', %s, %s, %s, 'APARTMENT')
            RETURNING id
            """,
            (
                source_ref_id,
                source_url,
                hashlib.sha256(f"discovery-{source_ref_id}".encode()).hexdigest(),
            ),
        ).fetchone()["id"]

    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        adapter = AnnouncementPdfAdapter(client)
        assert adapter._discover_applyhome_attachments() == 1
        assert adapter._discover_applyhome_attachments() == 0

    with postgres_get_conn() as conn:
        attachment = conn.execute(
            """
            SELECT file_type, file_name, file_url
            FROM announcement_attachment
            WHERE announcement_id=%s
            """,
            (announcement_id,),
        ).fetchone()
    assert dict(attachment) == {
        "file_type": "공고문(PDF)",
        "file_name": f"{source_ref_id} 모집공고문.pdf",
        "file_url": pdf_url,
    }


def test_persists_only_hash_and_unverified_candidates_idempotently(postgres_get_conn):
    source_ref_id = f"pdf-{uuid4()}"
    body = b"%PDF-fixture"
    content_hash = hashlib.sha256(body).hexdigest()
    extraction = extract_text(
        """
        잔여 세대수 2세대
        입주시기 2028년 7월 예정
        039.6950 101동 3층 2 74,826만원
        039.6950 시스템에어컨 필수 유상옵션 1,500만원
        """
    )
    captured_at = datetime(2026, 7, 22, tzinfo=timezone.utc)

    with postgres_get_conn() as conn:
        artifact_count_before = conn.execute(
            "SELECT count(*) AS count FROM margin_source_artifact"
        ).fetchone()["count"]
        announcement_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, dedup_hash, property_type)
            VALUES ('APPLYHOME_UNRANKED', %s, %s, 'APARTMENT')
            RETURNING id
            """,
            (source_ref_id, hashlib.sha256(source_ref_id.encode()).hexdigest()),
        ).fetchone()["id"]
        unit_id = conn.execute(
            """
            INSERT INTO announcement_unit
                (announcement_id, house_type, area_m2, supply_count,
                 supply_amount_manwon, dedup_hash)
            VALUES (%s, '039.6950', 39.695, 2, 74826, %s)
            RETURNING id
            """,
            (announcement_id, hashlib.sha256(f"unit-{source_ref_id}".encode()).hexdigest()),
        ).fetchone()["id"]

        persist_transient_extraction(
            conn,
            announcement_id=announcement_id,
            source_url="https://example.com/notice.pdf",
            content_hash=content_hash,
            byte_size=len(body),
            extraction=extraction,
            known_at=captured_at,
        )
        persist_transient_extraction(
            conn,
            announcement_id=announcement_id,
            source_url="https://example.com/notice.pdf",
            content_hash=content_hash,
            byte_size=len(body),
            extraction=extraction,
            known_at=captured_at,
        )

        extraction_row = conn.execute(
            """
            SELECT source_artifact_id, content_hash, byte_size, media_type,
                   source_url, extraction_status
            FROM announcement_pdf_extraction_revision
            WHERE announcement_id=%s
            """,
            (announcement_id,),
        ).fetchone()
        assert dict(extraction_row) == {
            "source_artifact_id": None,
            "content_hash": content_hash,
            "byte_size": len(body),
            "media_type": "application/pdf",
            "source_url": "https://example.com/notice.pdf",
            "extraction_status": "EXTRACTED",
        }
        artifact_count = conn.execute(
            "SELECT count(*) AS count FROM margin_source_artifact"
        ).fetchone()["count"]
        assert artifact_count == artifact_count_before
        tier = conn.execute(
            """
            SELECT price_manwon, required_fixed_option_manwon,
                   comparison_cost_manwon, available_count, review_status
            FROM announcement_unit_price_tier_revision
            WHERE announcement_unit_id=%s
            """,
            (unit_id,),
        ).fetchone()
        assert dict(tier) == {
            "price_manwon": 74_826,
            "required_fixed_option_manwon": 1_500,
            "comparison_cost_manwon": 76_326,
            "available_count": 2,
            "review_status": "UNVERIFIED",
        }
        coverage = conn.execute(
            """
            SELECT price_range_coverage, supply_cost_coverage,
                   cost_upper_bound_manwon, cost_upper_bound_verified, review_status
            FROM announcement_unit_cost_coverage_revision
            WHERE announcement_unit_id=%s
            """,
            (unit_id,),
        ).fetchone()
        assert dict(coverage) == {
            "price_range_coverage": "TOP_ONLY",
            "supply_cost_coverage": "SUPPLY_PLUS_REQUIRED_OPTIONS",
            "cost_upper_bound_manwon": 76_326,
            "cost_upper_bound_verified": False,
            "review_status": "UNVERIFIED",
        }
