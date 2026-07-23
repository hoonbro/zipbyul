"""모집공고 PDF를 디스크에 쓰지 않고 제한된 메모리로 다운로드한다."""

from __future__ import annotations

import ipaddress
import re
import socket
from urllib.parse import urlsplit

import httpx

_SECRET_QUERY = re.compile(r"(?:servicekey|api[_-]?key|token)=", re.IGNORECASE)


def download_pdf(client: httpx.Client, url: str, *, max_bytes: int) -> bytes:
    """자격증명 없는 public HTTPS PDF만 제한된 크기로 읽는다."""
    _validate_public_url(url)
    if _SECRET_QUERY.search(url):
        raise ValueError("PDF_URL_CONTAINS_SECRET")
    with client.stream("GET", url, timeout=30, follow_redirects=False) as response:
        if response.is_redirect:
            raise ValueError("PDF_REDIRECT_NOT_ALLOWED")
        response.raise_for_status()
        content_type = response.headers.get("content-type", "").lower()
        chunks: list[bytes] = []
        size = 0
        for chunk in response.iter_bytes():
            size += len(chunk)
            if size > max_bytes:
                raise ValueError("PDF_TOO_LARGE")
            chunks.append(chunk)
    body = b"".join(chunks)
    if not body.startswith(b"%PDF-"):
        raise ValueError("PDF_SIGNATURE_INVALID")
    if content_type and "pdf" not in content_type and "octet-stream" not in content_type:
        raise ValueError("PDF_MEDIA_TYPE_INVALID")
    return body


def _validate_public_url(url: str) -> None:
    parsed = urlsplit(url)
    if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("PDF_URL_MUST_BE_PUBLIC_HTTPS")
    try:
        addresses = socket.getaddrinfo(parsed.hostname, parsed.port or 443, type=socket.SOCK_STREAM)
    except socket.gaierror as exc:
        raise ValueError("PDF_HOST_RESOLUTION_FAILED") from exc
    for address in addresses:
        ip = ipaddress.ip_address(address[4][0])
        if not ip.is_global:
            raise ValueError("PDF_HOST_NOT_PUBLIC")
