"""등록된 모집공고 PDF 첨부를 격리 수집하고 추출 후보를 만든다."""

from __future__ import annotations

import hashlib
import logging
from html.parser import HTMLParser
from urllib.parse import parse_qs, urlsplit

from ..artifact import download_pdf
from ..common import settings
from ..common.db import get_conn
from ..extract.announcement_pdf import EXTRACTOR_VERSION, extract_pdf
from ..normalize.announcement import _make_hash
from ..normalize.announcement_pdf import (
    persist_transient_extraction,
    record_transient_extraction_failure,
)
from .base import BaseAdapter, CollectResult, FailureReason

logger = logging.getLogger(__name__)
_APPLYHOME_SOURCES = ("APPLYHOME_APT", "APPLYHOME_UNRANKED")
_DETAIL_USER_AGENT = "Mozilla/5.0 (compatible; ZipByulCollector/1.0)"


class AnnouncementPdfAdapter(BaseAdapter):
    source_code = "ANNOUNCEMENT_PDF_PIPELINE"

    def run(self) -> int:
        discovered = self._discover_applyhome_attachments()
        candidates = self._candidates()
        succeeded = 0
        failures: list[FailureReason] = []
        for candidate in candidates:
            try:
                body = download_pdf(
                    self.client,
                    candidate["file_url"],
                    max_bytes=settings.ANNOUNCEMENT_PDF_MAX_BYTES,
                )
                content_hash = hashlib.sha256(body).hexdigest()
                try:
                    extraction = extract_pdf(body)
                except Exception as exc:
                    with get_conn() as conn:
                        record_transient_extraction_failure(
                            conn,
                            announcement_id=candidate["announcement_id"],
                            source_url=candidate["file_url"],
                            content_hash=content_hash,
                            byte_size=len(body),
                            error_code=_error_code(exc),
                        )
                    raise
                with get_conn() as conn:
                    persist_transient_extraction(
                        conn,
                        announcement_id=candidate["announcement_id"],
                        source_url=candidate["file_url"],
                        content_hash=content_hash,
                        byte_size=len(body),
                        extraction=extraction,
                    )
                succeeded += 1
            except Exception as exc:  # noqa: BLE001 - attachment 하나의 실패를 격리한다.
                code = _error_code(exc)
                logger.warning(
                    "[%s] PDF 처리 실패 announcement_id=%s error_code=%s",
                    self.source_code,
                    candidate["announcement_id"],
                    code,
                )
                failures.append(
                    FailureReason(
                        self.source_code,
                        "attachment",
                        None,
                        str(candidate["announcement_id"]),
                        code,
                    )
                )
        self.record_collect_result(
            CollectResult.build(
                attempted_count=len(candidates),
                fetched_count=len(candidates),
                succeeded_count=succeeded,
                failed_count=len(failures),
                new_count=succeeded,
                duplicate_count=0,
                failure_reasons=failures,
                details={
                    "discovered_attachment_count": discovered,
                    "evaluation_eligible": False,
                    "terms_status": "PENDING",
                },
            )
        )
        return succeeded

    def _discover_applyhome_attachments(self) -> int:
        with get_conn() as conn:
            announcements = conn.execute(
                """
                SELECT announcement.id, announcement.source_ref_id,
                       announcement.source_url
                FROM housing_announcements announcement
                WHERE announcement.source_code = ANY(%s)
                  AND announcement.source_ref_id IS NOT NULL
                  AND starts_with(
                    announcement.source_url,
                    'https://www.applyhome.co.kr/'
                  )
                  AND NOT EXISTS (
                    SELECT 1 FROM announcement_attachment attachment
                    WHERE attachment.announcement_id = announcement.id
                      AND (
                        strpos(lower(coalesce(attachment.file_type, '')), 'pdf') > 0
                        OR right(lower(attachment.file_name), 4) = '.pdf'
                      )
                  )
                ORDER BY coalesce(
                           announcement.published_date,
                           announcement.apply_start,
                           announcement.collected_at::date
                         ) DESC,
                         announcement.id DESC
                LIMIT %s
                """,
                (list(_APPLYHOME_SOURCES), settings.ANNOUNCEMENT_PDF_BATCH_SIZE),
            ).fetchall()

        discovered = 0
        for announcement in announcements:
            try:
                response = self.client.get(
                    announcement["source_url"],
                    headers={"User-Agent": _DETAIL_USER_AGENT},
                    timeout=30,
                    follow_redirects=False,
                )
                response.raise_for_status()
                pdf_url = _extract_official_pdf_url(
                    response.text,
                    expected_pblanc_no=str(announcement["source_ref_id"]),
                )
                if pdf_url is None:
                    continue
                with get_conn() as conn:
                    inserted = conn.execute(
                        """
                        INSERT INTO announcement_attachment
                            (announcement_id, file_type, file_name, file_url, dedup_hash)
                        VALUES (%s, '공고문(PDF)', %s, %s, %s)
                        ON CONFLICT (dedup_hash) DO NOTHING
                        RETURNING id
                        """,
                        (
                            announcement["id"],
                            f"{announcement['source_ref_id']} 모집공고문.pdf",
                            pdf_url,
                            _make_hash(announcement["id"], pdf_url),
                        ),
                    ).fetchone()
                if inserted is not None:
                    discovered += 1
            except Exception as exc:  # noqa: BLE001 - 상세 한 건의 실패를 격리한다.
                logger.warning(
                    "[%s] PDF 링크 발견 실패 announcement_id=%s error_code=%s",
                    self.source_code,
                    announcement["id"],
                    _error_code(exc),
                )
        return discovered

    def _candidates(self) -> list[dict]:
        with get_conn() as conn:
            return conn.execute(
                """
                SELECT attachment.id AS attachment_id,
                       announcement.id AS announcement_id,
                       announcement.source_code,
                       announcement.source_ref_id,
                       attachment.file_url
                FROM announcement_attachment attachment
                JOIN housing_announcements announcement
                  ON announcement.id = attachment.announcement_id
                WHERE (
                    strpos(lower(coalesce(attachment.file_type, '')), 'pdf') > 0
                    OR right(lower(attachment.file_name), 4) = '.pdf'
                )
                  AND starts_with(attachment.file_url, 'https://')
                  AND NOT EXISTS (
                    SELECT 1
                    FROM announcement_pdf_extraction_revision extraction
                    WHERE extraction.announcement_id = announcement.id
                      AND extraction.source_url = attachment.file_url
                      AND extraction.extractor_version = %s
                  )
                ORDER BY coalesce(
                           announcement.published_date,
                           announcement.apply_start,
                           announcement.collected_at::date
                         ) DESC,
                         attachment.id
                LIMIT %s
                """,
                (EXTRACTOR_VERSION, settings.ANNOUNCEMENT_PDF_BATCH_SIZE),
            ).fetchall()


class _AnchorParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.hrefs: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag.lower() != "a":
            return
        href = dict(attrs).get("href")
        if href:
            self.hrefs.append(href)


def _extract_official_pdf_url(html: str, *, expected_pblanc_no: str) -> str | None:
    parser = _AnchorParser()
    parser.feed(html)
    candidates: list[str] = []
    for href in parser.hrefs:
        parsed = urlsplit(href)
        query = parse_qs(parsed.query)
        if (
            parsed.scheme == "https"
            and parsed.hostname == "static.applyhome.co.kr"
            and parsed.path == "/ai/aia/getAtchmnfl.do"
            and query.get("pblancNo") == [expected_pblanc_no]
            and len(query.get("houseManageNo", [])) == 1
            and len(query.get("atchmnflSeqNo", [])) == 1
            and len(query.get("atchmnflSn", [])) == 1
        ):
            candidates.append(href)
    unique = list(dict.fromkeys(candidates))
    return unique[0] if len(unique) == 1 else None


def _error_code(exc: Exception) -> str:
    message = str(exc).strip().upper()
    if message and len(message) <= 80 and message.replace("_", "").isalnum():
        return message
    return type(exc).__name__.upper()[:80]
