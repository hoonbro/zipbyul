"""순수 매핑/파싱 헬퍼 테스트 (외부 의존 없음)."""
from datetime import date

import pytest

from jipbyul_collector.adapters import applyhome
from jipbyul_collector.adapters.applyhome import (
    _dong_from_addr,
    _gu_from_addr,
    _legal_dong_from_addr,
    _map_mdl_unit,
    _map_supply,
    _pblpvtrent_fields,
    _price_cap,
)
from jipbyul_collector.adapters.lh import (
    _detail_fields,
)
from jipbyul_collector.adapters.lh import (
    _map_supply as lh_map_supply,
)
from jipbyul_collector.normalize.announcement import _make_hash, _parse_date
from jipbyul_collector.normalize.announcement_detail import classify_site_kind

# active_gu_names()와 동일 규칙: 긴 이름 우선 정렬(부분 문자열 오매칭 방지)
_GU_NAMES = ("성남시 분당구", "마포구", "강동구", "은평구", "구리시")


def test_gu_from_addr_extracts_seoul_district():
    assert _gu_from_addr("서울특별시 마포구 합정동 123", _GU_NAMES) == "마포구"
    assert _gu_from_addr("서울특별시 강동구 천호동", _GU_NAMES) == "강동구"


def test_gu_from_addr_extracts_gyeonggi_sigungu():
    assert _gu_from_addr("경기도 구리시 갈매동", _GU_NAMES) == "구리시"
    assert _gu_from_addr("경기도 성남시 분당구 삼평동", _GU_NAMES) == "성남시 분당구"


def test_gu_from_addr_returns_none_for_unknown_region():
    assert _gu_from_addr("부산광역시 해운대구 우동", _GU_NAMES) is None
    assert _gu_from_addr("", _GU_NAMES) is None


def test_dong_from_addr_extracts_legal_dong():
    assert _dong_from_addr("서울특별시 은평구 진관동 144") == "진관동"
    assert _dong_from_addr("서울특별시 마포구 합정동 1") == "합정동"
    # 어간이 '동'으로 끝나는 자치구(강동구·성동구)는 자치구가 아니라 법정동을 잡아야 한다.
    assert _dong_from_addr("서울특별시 강동구 천호동 123") == "천호동"
    assert _dong_from_addr("서울특별시 성동구 행당동 45") == "행당동"
    assert _dong_from_addr(None) is None


@pytest.fixture
def dong_index(monkeypatch):
    """active_dong_index() 대역 — 실제 region_code처럼 긴 이름 우선 정렬."""
    index = {
        "강남구":   (("자곡동", "1168010700"),),
        "강동구":   (("천호동", "1174010100"),),
        "강서구":   (("화곡동", "1150010200"),),
        "양천구":   (("신정동", "1147010200"),),
        "중구":     (("인현동2가", "1114016400"), ("인현동1가", "1114016300")),
        "관악구":   (("신림동", "1162010100"),),
        # 경기 읍면 지역은 법정리 이름 자체에 공백이 있다(실거래 dong_name과 동일 표기).
        "남양주시": (("진접읍 연평리", "4136025329"),),
    }
    monkeypatch.setattr(applyhome, "active_dong_index", lambda: index)
    return index


def test_legal_dong_resolves_real_applyhome_address_shapes(dong_index):
    # 지번 주소에 공백이 없는 원천 표기
    assert _legal_dong_from_addr("서울특별시 강남구 자곡동347-5번지 일원", "강남구") \
        == ("자곡동", "1168010700")
    # 전각 공백·전각 괄호가 섞인 도로명 주소
    assert _legal_dong_from_addr("서울특별시　강서구　화곡로　３０５（화곡동）", "강서구") \
        == ("화곡동", "1150010200")
    # 행정동('신정3동')이 적혀도 법정동('신정동')으로 해석한다.
    assert _legal_dong_from_addr("서울특별시 양천구 신정3동 1150-41번지 일원", "양천구") \
        == ("신정동", "1147010200")
    # 'N가' 법정동은 접두인 '인현동'이 아니라 최장일치를 잡아야 한다.
    assert _legal_dong_from_addr("서울특별시 중구 인현동2가 151-1", "중구") \
        == ("인현동2가", "1114016400")
    # 자치구 어간('강동')을 법정동으로 오인하지 않는다.
    assert _legal_dong_from_addr("서울특별시 강동구 천호동 123", "강동구") \
        == ("천호동", "1174010100")
    # 경기 법정리는 이름에 공백이 있어도 매칭되고, 반환은 실거래와 같은 원래 표기다.
    assert _legal_dong_from_addr("경기도 남양주시 진접읍 연평리 일원", "남양주시") \
        == ("진접읍 연평리", "4136025329")


def test_legal_dong_falls_back_when_address_has_no_legal_dong(dong_index):
    # 동 정보가 없는 도로명 주소는 bjd_code 없이 자치구 폴백에 맡긴다.
    assert _legal_dong_from_addr("서울특별시 관악구 신림로 185", "관악구") == (None, None)
    assert _legal_dong_from_addr(None, "강남구") == (None, None)
    assert _legal_dong_from_addr("서울특별시 강남구 자곡동 347-5", None) == ("자곡동", None)


def test_applyhome_supply_mapping():
    assert _map_supply("APT") == "PRIVATE_SALE"
    assert _map_supply("오피스텔") == "OFFICETEL"
    assert _map_supply("무순위") == "UNRANKED"
    assert _map_supply("공공분양") == "PUBLIC_SALE"
    assert _map_supply(None) == "PRIVATE_SALE"


def test_lh_supply_mapping():
    assert lh_map_supply({"AIS_TP_CD_NM": "행복주택"}) == "HAPPY_HOUSE"
    assert lh_map_supply({"AIS_TP_CD_NM": "매입임대"}) == "PURCHASE_RENTAL"
    assert lh_map_supply({"AIS_TP_CD_NM": "전세임대"}) == "JEONSE_RENTAL"
    assert lh_map_supply({"AIS_TP_CD_NM": "분양주택", "UPP_AIS_TP_CD": "05"}) == "PUBLIC_SALE"
    assert lh_map_supply({}) is None
    assert lh_map_supply({"AIS_TP_CD_NM": "토지"}) is None


def test_lh_detail_uses_actual_application_dates_and_rental_supply_rows():
    item = {
        "PAN_NM": "서울 청년 행복주택 예비입주자 모집",
        "PAN_DT": "20260624",
        "PAN_SS": "공고중",
        "AIS_TP_CD_NM": "행복주택",
        "CNP_CD_NM": "서울특별시",
        "PAN_NT_ST_DT": "2026.06.24",
        "CLSG_DT": "2026.07.20",
    }
    detail = [{}, {
        "dsSplScdl": [{
            "SBSC_ACP_ST_DT": "2026.07.06",
            "SBSC_ACP_CLSG_DT": "2026.07.08",
            "ACP_DTTM": "2026.07.06 10:00 ~ 2026.07.08 16:00",
            "PPR_ACP_ST_DT": "2026.07.13",
            "PPR_ACP_CLSG_DT": "2026.07.15",
        }],
        "dsEtcInfo": [{"ARAG_RCR_HSH_CTS": "서울특별시 강동구"}],
        "dsSbd": [{
            "LCC_NT_NM": "강동 행복주택",
            "LGDN_ADR": "서울특별시 강동구 천호동",
            "LGDN_DTL_ADR": "123",
        }],
        "dsAhflInfo": [{
            "SL_PAN_AHFL_DS_CD_NM": "공고문(PDF)",
            "CMN_AHFL_NM": "공고문.pdf",
            "AHFL_URL": "https://example.com/notice.pdf",
        }],
    }]
    supply = [{}, {"dsList01": [{
        "SBD_LGO_NM": "강동 행복주택",
        "HTY_NNA": "26(청년)",
        "DDO_AR": "26.12",
        "HSH_CNT": "100",
        "NOW_HSH_CNT": "12",
        "LS_GMY": "21000000",
        "RFE": "85000",
    }]}]

    out = _detail_fields(item, detail, supply, ("강동구", "마포구"))

    assert out["apply_start"] == "2026-07-06"
    assert out["apply_end"] == "2026-07-08"
    assert out["presentation_type"] == "COMPLEX_RENTAL"
    assert out["recruitment_type"] == "WAITLIST"
    assert out["target_groups"] == ["YOUTH"]
    assert out["regions"] == [{"gu_name": "강동구"}]
    assert out["schedules"][0] == {
        "schedule_type": "APPLICATION",
        "starts_at": "2026-07-06T10:00:00+09:00",
        "ends_at": "2026-07-08T16:00:00+09:00",
        "label": "청약 접수",
    }
    offering = out["sites"][0]["offerings"][0]
    assert out["sites"][0]["address"] == "서울특별시 강동구 천호동 123"
    assert out["sites"][0]["dong_name"] == "천호동"
    assert offering["supply_count"] == 12
    assert offering["deposit_min_won"] == 21_000_000
    assert offering["monthly_rent_min_won"] == 85_000
    assert out["attachments"][0]["file_name"] == "공고문.pdf"


def test_classify_site_kind_uses_site_data_not_program_type():
    # 원천이 단지로 별도 등록(dsSbd)했거나 한 (name, address)에 주택형이 2개 이상이면 COMPLEX
    assert classify_site_kind(0, matched_named_entity=True) == "COMPLEX"
    assert classify_site_kind(2) == "COMPLEX"
    # 단일 주소·단일 오퍼링·등록 근거 없음 → 개별 물건
    assert classify_site_kind(1) == "PROPERTY"
    assert classify_site_kind(0) == "PROPERTY"


def test_lh_rental_without_named_complex_derives_scattered_and_property_sites():
    # 매입임대인데 dsSbd 등록 없이 단일 오퍼링 주소만 흩어져 있으면
    # 사이트는 PROPERTY, 공고 presentation_type은 SCATTERED_RENTAL로 파생돼야 한다.
    item = {
        "PAN_NM": "서울 청년 매입임대 3차",
        "PAN_DT": "20260624",
        "PAN_SS": "공고중",
        "AIS_TP_CD_NM": "매입임대",
        "CNP_CD_NM": "서울특별시",
    }
    supply = [{}, {"dsList01": [
        {"SBD_LGO_NM": "마포 다가구 1", "HTY_NNA": "17A", "HSH_CNT": "1", "NOW_HSH_CNT": "1"},
        {"SBD_LGO_NM": "은평 다가구 2", "HTY_NNA": "29B", "HSH_CNT": "1", "NOW_HSH_CNT": "1"},
    ]}]

    out = _detail_fields(item, [{}, {}], supply, ("마포구", "은평구"))

    assert [site["site_kind"] for site in out["sites"]] == ["PROPERTY", "PROPERTY"]
    assert out["presentation_type"] == "SCATTERED_RENTAL"


def test_lh_list_fallback_drops_inverted_application_start():
    item = {
        "PAN_NM": "정정공고",
        "PAN_DT": "20260119",
        "PAN_SS": "접수마감",
        "PAN_NT_ST_DT": "2026.06.02",
        "CLSG_DT": "2026.02.06",
    }

    out = _detail_fields(item, [{}, {}], [{}, {}], ())

    assert out["apply_start"] is None
    assert out["apply_end"] == "2026-02-06"


def test_parse_date_formats():
    assert _parse_date("2026-05-07") == date(2026, 5, 7)
    assert _parse_date("20260507") == date(2026, 5, 7)
    assert _parse_date("2026.05.07") == date(2026, 5, 7)
    assert _parse_date(None) is None
    assert _parse_date("not-a-date") is None


def test_map_mdl_unit_extracts_fields_manwon():
    # area_m2는 SUPLY_AR(공급면적)이 아니라 HOUSE_TY에서 전용면적을 파싱한다.
    row = {
        "PBLANC_NO": "2025000585",
        "HOUSE_TY": "059.9500A",
        "SUPLY_AR": "89.94",  # 공급면적 — 무시됨
        "SUPLY_HSHLDCO": "120",
        "LTTOT_TOP_AMOUNT": "65000",  # 분양최고금액, 만원 단위 그대로
    }
    assert _map_mdl_unit(row) == {
        "house_type": "059.9500A",
        "area_m2": 59.95,
        "supply_count": 120,
        "supply_amount_manwon": 65000,
    }


def test_map_mdl_unit_handles_missing_and_commas():
    out = _map_mdl_unit({"HOUSE_TY": "084.9941B", "LTTOT_TOP_AMOUNT": "1,250,000"})
    assert out["house_type"] == "084.9941B"
    assert out["supply_amount_manwon"] == 1250000
    assert out["area_m2"] == 84.9941
    assert out["supply_count"] is None
    # 주택형 없으면 전용 파싱 불가 → None
    assert _map_mdl_unit({})["area_m2"] is None


def test_pblpvtrent_fields_excludes_generic_public_support_rental():
    item = {
        "PBLANC_NO": "2025850026",
        "HOUSE_NM": "서울은평뉴타운 디에트르 더 퍼스트(3-14BL)",
        "HSSPLY_ADRES": "서울특별시 은평구 진관동 144",
        "SUBSCRPT_RCEPT_BGNDE": "20250916",
        "SUBSCRPT_RCEPT_ENDDE": "20250917",
        "PRZWNER_PRESNATN_DE": "20250922",
        "RCRIT_PBLANC_DE": "20250911",
        "TOT_SUPLY_HSHLDCO": "4",
        "PBLANC_URL": "https://www.applyhome.co.kr/x",
    }
    out = _pblpvtrent_fields(item, _GU_NAMES)
    assert out is None


def test_pblpvtrent_fields_maps_explicit_youth_safe_house():
    item = {
        "PBLANC_NO": "2025850027",
        "HOUSE_NM": "강동구 청년안심주택 추가모집",
        "HSSPLY_ADRES": "서울특별시 강동구 성내동 1",
        "SUBSCRPT_RCEPT_BGNDE": "20250916",
        "SUBSCRPT_RCEPT_ENDDE": "20250917",
        "PRZWNER_PRESNATN_DE": "20250922",
        "PBLANC_URL": "https://www.applyhome.co.kr/youth",
    }
    out = _pblpvtrent_fields(item, _GU_NAMES)
    assert out is not None
    assert out["supply_type"] == "YOUTH_SAFE_HOUSE"
    assert out["gu_name"] == "강동구"
    assert out["dong_name"] == "성내동"


def test_pblpvtrent_explicit_fields_are_preserved():
    item = {
        "PBLANC_NO": "2025850026",
        "HOUSE_NM": "은평구 청년안심주택",
        "HSSPLY_ADRES": "서울특별시 은평구 진관동 144",
        "SUBSCRPT_RCEPT_BGNDE": "20250916",
        "SUBSCRPT_RCEPT_ENDDE": "20250917",
        "PRZWNER_PRESNATN_DE": "20250922",
        "PBLANC_URL": "https://www.applyhome.co.kr/x",
    }
    out = _pblpvtrent_fields(item, _GU_NAMES)
    assert out is not None
    assert out["gu_name"] == "은평구"
    assert out["dong_name"] == "진관동"
    assert out["source_ref_id"] == "2025850026"
    assert out["apply_start"] == "20250916"
    assert out["apply_end"] == "20250917"
    assert out["winner_date"] == "20250922"
    assert out["source_url"] == "https://www.applyhome.co.kr/x"


def test_price_cap_accepts_english_and_korean_keys():
    assert _price_cap({"PARCPRC_ULS_AT": "Y"}) is True
    assert _price_cap({"PARCPRC_ULS_AT": "N"}) is False
    assert _price_cap({"분양가상한제": "Y"}) is True
    assert _price_cap({}) is None


def test_make_hash_is_deterministic_64hex():
    h1 = _make_hash("A", "B", 1)
    h2 = _make_hash("A", "B", 1)
    assert h1 == h2
    assert len(h1) == 64
    assert _make_hash("A", "B", 2) != h1


def test_collection_sigungu_expands_cities_molit_serves_only_by_district(monkeypatch):
    """국토부가 시 단위 LAWD로 0건을 주는 부천·화성은 구 코드로 나눠 수집한다."""
    from jipbyul_collector.common import regions

    monkeypatch.setattr(regions, "active_sigungu",
                        lambda: {"41190": "부천시", "41590": "화성시", "41135": "성남시 분당구"})
    regions.collection_sigungu.cache_clear()
    try:
        codes = regions.collection_sigungu()
    finally:
        regions.collection_sigungu.cache_clear()

    assert codes["41192"] == "부천시"
    assert codes["41194"] == "부천시"
    assert codes["41196"] == "부천시"
    assert codes["41597"] == "화성시"
    # 세분이 필요없는 지역은 그대로 두고, 0건만 주는 시 코드는 수집 대상에서 빠진다.
    assert codes["41135"] == "성남시 분당구"
    assert "41190" not in codes
    assert "41590" not in codes


def test_region_bjd_code_maps_district_collection_back_to_city_level():
    """거래 bjd_code는 region_code에 FK가 걸려 있어 시 단위 코드로 되돌려야 한다."""
    from jipbyul_collector.common.regions import region_bjd_code

    assert region_bjd_code("41192") == "4119000000"   # 부천 원미구 → 부천시
    assert region_bjd_code("41597") == "4159000000"   # 화성 동탄구 → 화성시
    assert region_bjd_code("11680") == "1168000000"   # 세분 대상 아님
