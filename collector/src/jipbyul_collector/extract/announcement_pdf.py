"""모집공고 PDF의 보수적 규칙 기반 후보 추출.

PDF 표의 레이아웃은 발행자마다 달라 자동 결과를 곧바로 VERIFIED로 사용할 수 없다.
이 모듈은 근거 행을 함께 남기는 후보만 만들며, 찾지 못한 값을 추측하지 않는다.
"""

from __future__ import annotations

import io
import re
from dataclasses import asdict, dataclass

from pypdf import PdfReader

EXTRACTOR_VERSION = "announcement-pdf-v1"

_HOUSE_TYPE = r"(?P<house_type>\d{2,3}(?:\.\d{1,4})?[A-Z]?)"
_MOVE_IN_PATTERNS = (
    re.compile(r"입주(?:예정|시기)[^\d]{0,30}(?P<year>20\d{2})\s*[년.\-/]\s*(?P<month>0?[1-9]|1[0-2])\s*월?"),
    re.compile(r"입주[^\d]{0,30}(?P<ym>20\d{2}(?:0[1-9]|1[0-2]))"),
)
_REMAINING_COUNT = re.compile(r"(?:잔여|공급)\s*세대(?:수)?[^\d]{0,20}(?P<count>\d{1,4})\s*세대")
_REMAINING_COUNT_INLINE = re.compile(
    r"(?:일반분양\s*\d+\s*세대\s*중\s*)?잔여\s*(?P<count>\d{1,4})\s*세대"
)
_PRICE_ROW = re.compile(
    rf"^{_HOUSE_TYPE}\s+"
    r"(?:(?P<dong>\d{1,4}\s*동)\s+)?"
    r"(?:(?P<floor>\d{1,2}(?:\s*[~-]\s*\d{1,2})?\s*층)\s+)?"
    r"(?:(?P<count>\d{1,4})\s+)?"
    r"(?P<price>\d{2,3}(?:,\d{3})+)\s*(?:만원)?$"
)
_REQUIRED_OPTION_ROW = re.compile(
    rf"^{_HOUSE_TYPE}\s+.*?필수.*?(?P<amount>\d{{1,3}}(?:,\d{{3}})+)\s*만원"
)
_SUPPLY_TARGET_ROW = re.compile(
    r"\b\d{1,3}\s+(?P<house_type>\d{3}\.\d{4}[A-Z]?)\s+"
    r"(?P<short_type>\d{1,3}[A-Z]?)\s+(?P<count>\d{1,4})\b"
)
_LAYOUT_PRICE_ROW = re.compile(
    r"(?P<floor>\d{1,2}\s*[~-]\s*\d{1,2}\s*층)\s+"
    r"(?P<count>\d{1,4})\s+"
    r"(?P<land>\d{1,3}(?:,\d{3})+)\s+"
    r"(?P<building>\d{1,3}(?:,\d{3})+)\s+"
    r"(?P<total>\d{1,3}(?:,\d{3})+)"
)
_BUILDING_DONG_ROW = re.compile(
    r"^(?P<short_type>\d{1,3}[A-Z]?)\s+\d{1,4}\s+"
    r"(?P<dongs>\d{1,4}\s*동(?:\s*,\s*\d{1,4}\s*동)*)\s*$"
)
_BUILDING_DONG_CONTINUED_ROW = re.compile(
    r"^(?P<short_type>\d{1,3}[A-Z]?)\s+\d{1,4}\s+"
    r"(?P<first>\d{1,4}\s*동)\s*,\s*$"
)
_BUILDING_DONG_ONLY = re.compile(r"^(?P<dong>\d{1,4}\s*동)\s*$")


@dataclass(frozen=True)
class PriceTierCandidate:
    house_type: str
    price_manwon: int
    available_count: int | None
    building_dong: str | None
    floor_min: int | None
    floor_max: int | None
    required_fixed_option_manwon: int | None
    evidence: str


@dataclass(frozen=True)
class AnnouncementPdfExtraction:
    planned_move_in_ym: str | None
    remaining_household_count: int | None
    price_tiers: tuple[PriceTierCandidate, ...]
    required_options_by_house_type: dict[str, int]
    page_count: int

    def as_json(self) -> dict:
        return {
            "plannedMoveInYm": self.planned_move_in_ym,
            "remainingHouseholdCount": self.remaining_household_count,
            "priceTiers": [asdict(tier) for tier in self.price_tiers],
            "requiredOptionsByHouseType": self.required_options_by_house_type,
            "pageCount": self.page_count,
        }


def extract_pdf(pdf_bytes: bytes) -> AnnouncementPdfExtraction:
    """텍스트 레이어가 있는 PDF를 읽는다. OCR은 별도 검토 대상으로 남긴다."""
    reader = PdfReader(io.BytesIO(pdf_bytes), strict=False)
    page_texts = [
        page.extract_text(extraction_mode="layout") or ""
        for page in reader.pages
    ]
    if not any(text.strip() for text in page_texts):
        raise ValueError("PDF_TEXT_LAYER_MISSING")
    return extract_text("\n".join(page_texts), page_count=len(reader.pages))


def extract_text(text: str, *, page_count: int = 1) -> AnnouncementPdfExtraction:
    """PDF 추출 텍스트에서 명시적으로 식별되는 값만 후보로 반환한다."""
    lines = [_normalize_line(line) for line in text.splitlines()]
    lines = [line for line in lines if line]

    move_in = _extract_move_in("\n".join(lines))
    joined = "\n".join(lines)
    remaining = (
        _first_int(_REMAINING_COUNT, joined, "count")
        or _first_int(_REMAINING_COUNT_INLINE, joined, "count")
    )
    required_options = _extract_required_options(lines)

    tiers: list[PriceTierCandidate] = []
    seen: set[tuple] = set()
    for line in lines:
        match = _PRICE_ROW.match(line)
        if match is None:
            continue
        house_type = _normalize_house_type(match.group("house_type"))
        floor_min, floor_max = _parse_floor_range(match.group("floor"))
        candidate = PriceTierCandidate(
            house_type=house_type,
            price_manwon=_amount(match.group("price")),
            available_count=_optional_int(match.group("count")),
            building_dong=_compact(match.group("dong")),
            floor_min=floor_min,
            floor_max=floor_max,
            required_fixed_option_manwon=required_options.get(house_type),
            evidence=line[:600],
        )
        key = (
            candidate.house_type,
            candidate.price_manwon,
            candidate.building_dong,
            candidate.floor_min,
            candidate.floor_max,
        )
        if key not in seen:
            tiers.append(candidate)
            seen.add(key)

    for candidate in _extract_layout_price_tiers(lines, required_options):
        key = (
            candidate.house_type,
            candidate.price_manwon,
            candidate.building_dong,
            candidate.floor_min,
            candidate.floor_max,
        )
        if key not in seen:
            tiers.append(candidate)
            seen.add(key)

    if remaining is not None and len(tiers) == 1 and tiers[0].available_count is None:
        only = tiers[0]
        tiers[0] = PriceTierCandidate(
            **{**asdict(only), "available_count": remaining},
        )

    return AnnouncementPdfExtraction(
        planned_move_in_ym=move_in,
        remaining_household_count=remaining,
        price_tiers=tuple(tiers),
        required_options_by_house_type=required_options,
        page_count=page_count,
    )


def _extract_move_in(text: str) -> str | None:
    for pattern in _MOVE_IN_PATTERNS:
        match = pattern.search(text)
        if match is None:
            continue
        if match.groupdict().get("ym"):
            ym = match.group("ym")
            return f"{ym[:4]}-{ym[4:]}"
        return f"{match.group('year')}-{int(match.group('month')):02d}"
    return None


def _extract_required_options(lines: list[str]) -> dict[str, int]:
    values: dict[str, int] = {}
    for line in lines:
        match = _REQUIRED_OPTION_ROW.match(line)
        if match is None:
            continue
        house_type = _normalize_house_type(match.group("house_type"))
        amount = _amount(match.group("amount"))
        previous = values.get(house_type)
        values[house_type] = amount if previous is None else max(previous, amount)
    return values


def _extract_layout_price_tiers(
    lines: list[str],
    required_options: dict[str, int],
) -> list[PriceTierCandidate]:
    """청약홈 표가 layout text로 풀릴 때 반복 생략된 주택형을 보수적으로 복원한다."""
    full_by_short: dict[str, str] = {}
    dongs_by_short: dict[str, str] = {}
    for index, line in enumerate(lines):
        target = _SUPPLY_TARGET_ROW.search(line)
        if target is not None:
            full_by_short[target.group("short_type")] = _normalize_house_type(
                target.group("house_type")
            )
        dong = _BUILDING_DONG_ROW.search(line)
        if dong is not None:
            dongs_by_short[dong.group("short_type")] = _compact(dong.group("dongs")) or ""
            continue
        continued = _BUILDING_DONG_CONTINUED_ROW.search(line)
        if continued is not None and index + 1 < len(lines):
            following = _BUILDING_DONG_ONLY.match(lines[index + 1])
            if following is not None:
                dongs_by_short[continued.group("short_type")] = (
                    f"{_compact(continued.group('first'))},{_compact(following.group('dong'))}"
                )

    # 한 PDF에 단일 공급 타입만 있고 가격 행에서 타입 셀이 병합된 형식만 자동 복원한다.
    if len(full_by_short) != 1:
        return []
    short_type, house_type = next(iter(full_by_short.items()))
    building_dong = dongs_by_short.get(short_type)
    candidates: list[PriceTierCandidate] = []
    for line in lines:
        match = _LAYOUT_PRICE_ROW.search(line)
        if match is None:
            continue
        total_won = _amount(match.group("total"))
        if total_won < 10_000 or total_won % 10_000:
            continue
        floor_min, floor_max = _parse_floor_range(match.group("floor"))
        candidates.append(
            PriceTierCandidate(
                house_type=house_type,
                price_manwon=total_won // 10_000,
                available_count=int(match.group("count")),
                building_dong=building_dong,
                floor_min=floor_min,
                floor_max=floor_max,
                required_fixed_option_manwon=required_options.get(house_type),
                evidence=line[:600],
            )
        )
    return candidates


def _parse_floor_range(value: str | None) -> tuple[int | None, int | None]:
    if value is None:
        return None, None
    floors = [int(item) for item in re.findall(r"\d+", value)]
    if not floors:
        return None, None
    return floors[0], floors[-1]


def _normalize_line(value: str) -> str:
    return re.sub(r"\s+", " ", value).strip()


def _normalize_house_type(value: str) -> str:
    return value.lstrip("0") or "0"


def _compact(value: str | None) -> str | None:
    return re.sub(r"\s+", "", value) if value else None


def _amount(value: str) -> int:
    return int(value.replace(",", ""))


def _optional_int(value: str | None) -> int | None:
    return int(value) if value is not None else None


def _first_int(pattern: re.Pattern, text: str, group: str) -> int | None:
    match = pattern.search(text)
    return int(match.group(group)) if match else None
