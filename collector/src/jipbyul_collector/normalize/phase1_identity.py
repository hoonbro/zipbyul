"""Phase 1 source-neutral complex/project identity candidate writers."""

from __future__ import annotations

import hashlib
import re
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation

from ..common.db import get_conn
from .complex_registry import normalize_complex_name

COMPLEX_SOURCE = "REB_COMPLEX_IDENTITY"
PROJECT_IDENTITY_SOURCE = "APPLYHOME_PROJECT_CANDIDATE_V1"
CROSSWALK_IDENTITY_SOURCE = "EXACT_GU_ADDRESS_CANDIDATE_V1"


def _text(value: object) -> str | None:
    if value is None:
        return None
    text = str(value).strip()
    return text or None


def _positive_int(value: object) -> int | None:
    text = _text(value)
    if text is None:
        return None
    try:
        number = Decimal(text.replace(",", ""))
    except InvalidOperation:
        return None
    if not number.is_finite() or number != number.to_integral_value():
        return None
    parsed = int(number)
    return parsed if parsed > 0 else None


def _date(value: object) -> date | None:
    text = _text(value)
    if text is None:
        return None
    digits = re.sub(r"[^0-9]", "", text)
    if len(digits) != 8:
        return None
    try:
        return datetime.strptime(digits, "%Y%m%d").date()
    except ValueError:
        return None


def _planned_move_in_ym(value: object) -> str | None:
    text = _text(value)
    if text is None:
        return None
    digits = re.sub(r"[^0-9]", "", text)
    if len(digits) != 6 or not 1 <= int(digits[4:]) <= 12:
        return None
    return f"{digits[:4]}-{digits[4:]}"


def _address_key(value: str | None) -> str | None:
    if value is None:
        return None
    normalized = re.sub(r"[\s,().-]", "", value).lower()
    return normalized or None


def _source_hash(item: dict) -> str:
    keys = (
        "COMPLEX_PK",
        "PNU",
        "ADRES",
        "COMPLEX_NM1",
        "COMPLEX_NM2",
        "COMPLEX_NM3",
        "COMPLEX_GB_CD",
        "DONG_CNT",
        "UNIT_CNT",
        "USEAPR_DT",
    )
    canonical = "|".join(str(item.get(key) or "") for key in keys)
    return hashlib.sha256(canonical.encode()).hexdigest()


def _root_bjd_code(conn, *, pnu: str | None = None, gu_name: str | None = None) -> str | None:
    if pnu and len(pnu) >= 5 and pnu[:5].isdigit():
        candidate = f"{pnu[:5]}00000"
        if conn.execute(
            "SELECT 1 FROM region_code WHERE bjd_code=%s AND is_active=true",
            (candidate,),
        ).fetchone():
            return candidate
    if gu_name:
        rows = conn.execute(
            """
            SELECT bjd_code
            FROM region_code
            WHERE gu_name=%s AND dong_name IS NULL AND is_active=true
            """,
            (gu_name,),
        ).fetchall()
        if len(rows) == 1:
            return rows[0]["bjd_code"]
    return None


def _latest_complex_revision(conn, complex_id):
    return conn.execute(
        """
        SELECT revision.*
        FROM housing_complex_revision revision
        WHERE revision.complex_id=%s
          AND NOT EXISTS (
            SELECT 1 FROM housing_complex_revision next_revision
            WHERE next_revision.supersedes_revision_id=revision.id
          )
        ORDER BY revision.known_at DESC, revision.id DESC
        LIMIT 1
        """,
        (complex_id,),
    ).fetchone()


def append_complex_coordinates(
    conn,
    *,
    complex_id,
    easting: Decimal,
    northing: Decimal,
    known_at: datetime,
    source_payload_hash: str,
) -> bool:
    """UTM-K(GRS80) 좌표를 WGS84로 변환해 단지 revision에 append한다."""
    conn.execute(
        "SELECT pg_advisory_xact_lock(hashtextextended(%s, 0))",
        (f"JUSO_COORDINATE:{complex_id}",),
    )
    latest = _latest_complex_revision(conn, complex_id)
    if latest is None:
        raise ValueError("COMPLEX_REVISION_MISSING")

    point = conn.execute(
        """
        SELECT round(ST_Y(wgs84)::numeric, 6) AS latitude,
               round(ST_X(wgs84)::numeric, 6) AS longitude
        FROM (
            SELECT ST_Transform(
                ST_SetSRID(ST_MakePoint(%s, %s), 5179),
                4326
            ) AS wgs84
        ) converted
        """,
        (easting, northing),
    ).fetchone()
    latitude = point["latitude"]
    longitude = point["longitude"]
    if not (Decimal("37.0") <= latitude <= Decimal("38.0")):
        raise ValueError("COORDINATE_OUTSIDE_SEOUL_LATITUDE")
    if not (Decimal("126.0") <= longitude <= Decimal("128.0")):
        raise ValueError("COORDINATE_OUTSIDE_SEOUL_LONGITUDE")

    if (latest["latitude"], latest["longitude"]) == (latitude, longitude):
        return False

    conn.execute(
        """
        INSERT INTO housing_complex_revision
            (complex_id, bjd_code, exact_address, display_name, latitude, longitude,
             approval_date, household_count, identity_status, identity_source,
             known_at, supersedes_revision_id, source_payload_hash)
        VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, 'JUSO_COORDINATE',
                %s, %s, %s)
        """,
        (
            complex_id,
            latest["bjd_code"],
            latest["exact_address"],
            latest["display_name"],
            latitude,
            longitude,
            latest["approval_date"],
            latest["household_count"],
            latest["identity_status"],
            known_at,
            latest["id"],
            source_payload_hash,
        ),
    )
    return True


def _latest_complex_alias(conn, complex_id, source_complex_key: str):
    return conn.execute(
        """
        SELECT alias.*
        FROM housing_complex_source_alias_revision alias
        WHERE alias.complex_id=%s
          AND alias.source_code=%s
          AND alias.source_complex_key=%s
          AND NOT EXISTS (
            SELECT 1 FROM housing_complex_source_alias_revision next_alias
            WHERE next_alias.supersedes_revision_id=alias.id
          )
        ORDER BY alias.known_at DESC, alias.id DESC
        LIMIT 1
        """,
        (complex_id, COMPLEX_SOURCE, source_complex_key),
    ).fetchone()


def upsert_official_complex(
    conn,
    item: dict,
    *,
    known_at: datetime | None = None,
) -> dict:
    """공식 COMPLEX_PK를 canonical UUID의 UNVERIFIED source alias로 멱등 적재한다."""
    observed_at = known_at or datetime.now(timezone.utc)
    source_key = _text(item.get("COMPLEX_PK"))
    pnu = _text(item.get("PNU"))
    address = _text(item.get("ADRES"))
    property_type = "APARTMENT" if _text(item.get("COMPLEX_GB_CD")) == "1" else "UNKNOWN"
    preferred_name = next(
        (
            value
            for value in (
                _text(item.get("COMPLEX_NM1")),
                _text(item.get("COMPLEX_NM2")),
                _text(item.get("COMPLEX_NM3")),
            )
            if value
        ),
        None,
    )
    bjd_code = _root_bjd_code(conn, pnu=pnu)
    if source_key is None or address is None or bjd_code is None:
        return {
            "accepted": False,
            "reason": "MISSING_IDENTITY_FIELD",
            "missing_address": address is None,
            "missing_bjd": bjd_code is None,
        }
    if property_type != "APARTMENT":
        return {"accepted": False, "reason": "PROPERTY_TYPE_OUT_OF_SCOPE"}

    conn.execute(
        "SELECT pg_advisory_xact_lock(hashtextextended(%s, 0))",
        (f"{COMPLEX_SOURCE}:{source_key}",),
    )
    aliases = conn.execute(
        """
        SELECT alias.complex_id
        FROM housing_complex_source_alias_revision alias
        WHERE alias.source_code=%s
          AND alias.source_complex_key=%s
          AND alias.alias_action='UPSERT'
          AND NOT EXISTS (
            SELECT 1 FROM housing_complex_source_alias_revision next_alias
            WHERE next_alias.supersedes_revision_id=alias.id
          )
        """,
        (COMPLEX_SOURCE, source_key),
    ).fetchall()
    if len(aliases) > 1:
        return {"accepted": False, "reason": "SOURCE_ALIAS_CONFLICT"}

    canonical_created = not aliases
    if canonical_created:
        complex_id = conn.execute(
            """
            INSERT INTO housing_complex_canonical
                (property_type, identity_status, identity_source)
            VALUES ('APARTMENT', 'UNVERIFIED', %s)
            RETURNING id
            """,
            (COMPLEX_SOURCE,),
        ).fetchone()["id"]
    else:
        complex_id = aliases[0]["complex_id"]

    payload_hash = _source_hash(item)
    latest_alias = _latest_complex_alias(conn, complex_id, source_key)
    alias_appended = latest_alias is None or (
        latest_alias["source_ref_id"],
        latest_alias["alias_action"],
    ) != (pnu, "UPSERT")
    if alias_appended:
        conn.execute(
            """
            INSERT INTO housing_complex_source_alias_revision
                (complex_id, source_code, source_complex_key, source_ref_id,
                 alias_action, identity_review_status, known_at,
                 supersedes_revision_id, source_payload_hash)
            VALUES (%s, %s, %s, %s, 'UPSERT', 'UNVERIFIED', %s, %s, %s)
            """,
            (
                complex_id,
                COMPLEX_SOURCE,
                source_key,
                pnu,
                observed_at,
                latest_alias["id"] if latest_alias else None,
                payload_hash,
            ),
        )

    approval_date = _date(item.get("USEAPR_DT"))
    household_count = _positive_int(item.get("UNIT_CNT"))
    latest_revision = _latest_complex_revision(conn, complex_id)
    material = (
        bjd_code,
        address,
        preferred_name,
        approval_date,
        household_count,
        "UNVERIFIED",
    )
    previous = (
        (
            latest_revision["bjd_code"],
            latest_revision["exact_address"],
            latest_revision["display_name"],
            latest_revision["approval_date"],
            latest_revision["household_count"],
            latest_revision["identity_status"],
        )
        if latest_revision
        else None
    )
    revision_appended = previous != material
    if revision_appended:
        conn.execute(
            """
            INSERT INTO housing_complex_revision
                (complex_id, bjd_code, exact_address, display_name, approval_date,
                 household_count, identity_status, identity_source, known_at,
                 supersedes_revision_id, source_payload_hash)
            VALUES (%s, %s, %s, %s, %s, %s, 'UNVERIFIED', %s, %s, %s, %s)
            """,
            (
                complex_id,
                bjd_code,
                address,
                preferred_name,
                approval_date,
                household_count,
                COMPLEX_SOURCE,
                observed_at,
                latest_revision["id"] if latest_revision else None,
                payload_hash,
            ),
        )

    legacy_linked = False
    legacy_conflict = False
    complex_norm = normalize_complex_name(preferred_name)
    if complex_norm:
        legacy_rows = conn.execute(
            """
            SELECT id, canonical_complex_id
            FROM housing_complex
            WHERE gu_name=(SELECT gu_name FROM region_code WHERE bjd_code=%s)
              AND complex_norm=%s
            FOR UPDATE
            """,
            (bjd_code, complex_norm),
        ).fetchall()
        if len(legacy_rows) == 1:
            legacy = legacy_rows[0]
            if legacy["canonical_complex_id"] in (None, complex_id):
                conn.execute(
                    """
                    UPDATE housing_complex
                    SET canonical_complex_id=%s, updated_at=now()
                    WHERE id=%s AND canonical_complex_id IS DISTINCT FROM %s
                    """,
                    (complex_id, legacy["id"], complex_id),
                )
                legacy_linked = True
            else:
                legacy_conflict = True
        elif len(legacy_rows) > 1:
            legacy_conflict = True

    return {
        "accepted": True,
        "complex_id": complex_id,
        "canonical_created": canonical_created,
        "alias_appended": alias_appended,
        "revision_appended": revision_appended,
        "legacy_linked": legacy_linked,
        "legacy_conflict": legacy_conflict,
        "missing_approval_date": approval_date is None,
        "missing_household_count": household_count is None,
        "missing_coordinates": True,
    }


def _latest_project_revision(conn, project_id):
    return conn.execute(
        """
        SELECT revision.*
        FROM housing_project_revision revision
        WHERE revision.project_id=%s
          AND NOT EXISTS (
            SELECT 1 FROM housing_project_revision next_revision
            WHERE next_revision.supersedes_revision_id=revision.id
          )
        ORDER BY revision.known_at DESC, revision.id DESC
        LIMIT 1
        """,
        (project_id,),
    ).fetchone()


def _latest_project_alias(conn, project_id, source_code: str, source_ref_id: str):
    return conn.execute(
        """
        SELECT alias.*
        FROM housing_project_source_alias_revision alias
        WHERE alias.project_id=%s
          AND alias.source_code=%s
          AND alias.source_ref_id=%s
          AND NOT EXISTS (
            SELECT 1 FROM housing_project_source_alias_revision next_alias
            WHERE next_alias.supersedes_revision_id=alias.id
          )
        ORDER BY alias.known_at DESC, alias.id DESC
        LIMIT 1
        """,
        (project_id, source_code, source_ref_id),
    ).fetchone()


def upsert_applyhome_project_candidate(
    *,
    source_code: str,
    source_ref_id: str,
    house_manage_no: str | None,
    pblanc_no: str | None,
    title: str | None,
    gu_name: str | None,
    address: str | None,
    planned_move_in: str | None,
    known_at: datetime | None = None,
) -> dict:
    """청약 차수를 내부 UNVERIFIED project와 연결한다. 외부 번호를 project key로 쓰지 않는다."""
    observed_at = known_at or datetime.now(timezone.utc)
    complex_norm = normalize_complex_name(title)
    address_key = _address_key(address)
    if not source_ref_id or not gu_name or not complex_norm or not address or not address_key:
        return {"accepted": False, "reason": "MISSING_PROJECT_EVIDENCE"}
    project_key_hash = hashlib.sha256(
        f"APARTMENT|{gu_name}|{address_key}|{complex_norm}".encode()
    ).hexdigest()
    project_key = f"applyhome-candidate:{project_key_hash}"

    with get_conn() as conn:
        conn.execute(
            "SELECT pg_advisory_xact_lock(hashtextextended(%s, 0))",
            (project_key,),
        )
        project = conn.execute(
            """
            INSERT INTO housing_project
                (project_key, property_type, identity_status, identity_source)
            VALUES (%s, 'APARTMENT', 'UNVERIFIED', %s)
            ON CONFLICT (project_key) DO NOTHING
            RETURNING id
            """,
            (project_key, PROJECT_IDENTITY_SOURCE),
        ).fetchone()
        project_created = project is not None
        if project is None:
            project = conn.execute(
                "SELECT id FROM housing_project WHERE project_key=%s",
                (project_key,),
            ).fetchone()
        project_id = project["id"]
        bjd_code = _root_bjd_code(conn, gu_name=gu_name)
        move_in_ym = _planned_move_in_ym(planned_move_in)
        occupancy_state = "PRE_OCCUPANCY" if move_in_ym else "UNKNOWN"

        latest_revision = _latest_project_revision(conn, project_id)
        material = (
            bjd_code,
            address,
            move_in_ym,
            occupancy_state,
            "UNVERIFIED",
        )
        previous = (
            (
                latest_revision["bjd_code"],
                latest_revision["exact_address"],
                latest_revision["planned_move_in_ym"],
                latest_revision["occupancy_state"],
                latest_revision["identity_status"],
            )
            if latest_revision
            else None
        )
        revision_appended = previous != material
        if revision_appended:
            conn.execute(
                """
                INSERT INTO housing_project_revision
                    (project_id, bjd_code, exact_address, planned_move_in_ym,
                     occupancy_state, identity_status, identity_source, known_at,
                     supersedes_revision_id)
                VALUES (%s, %s, %s, %s, %s, 'UNVERIFIED', %s, %s, %s)
                """,
                (
                    project_id,
                    bjd_code,
                    address,
                    move_in_ym,
                    occupancy_state,
                    PROJECT_IDENTITY_SOURCE,
                    observed_at,
                    latest_revision["id"] if latest_revision else None,
                ),
            )

        latest_alias = _latest_project_alias(conn, project_id, source_code, source_ref_id)
        alias_material = (
            complex_norm,
            _text(house_manage_no),
            _text(pblanc_no),
            "UPSERT",
        )
        alias_previous = (
            (
                latest_alias["source_project_key"],
                latest_alias["house_manage_no"],
                latest_alias["pblanc_no"],
                latest_alias["alias_action"],
            )
            if latest_alias
            else None
        )
        alias_appended = alias_previous != alias_material
        if alias_appended:
            conn.execute(
                """
                INSERT INTO housing_project_source_alias_revision
                    (project_id, source_code, source_project_key, house_manage_no,
                     pblanc_no, source_ref_id, alias_action, known_at,
                     supersedes_revision_id, identity_review_status)
                VALUES (%s, %s, %s, %s, %s, %s, 'UPSERT', %s, %s, 'UNVERIFIED')
                """,
                (
                    project_id,
                    source_code,
                    complex_norm,
                    _text(house_manage_no),
                    _text(pblanc_no),
                    source_ref_id,
                    observed_at,
                    latest_alias["id"] if latest_alias else None,
                ),
            )

        announcement = conn.execute(
            """
            SELECT id, project_id
            FROM housing_announcements
            WHERE source_code=%s AND source_ref_id=%s
            FOR UPDATE
            """,
            (source_code, source_ref_id),
        ).fetchone()
        announcement_conflict = (
            announcement is not None
            and announcement["project_id"] not in (None, project_id)
        )
        if announcement is not None and not announcement_conflict:
            conn.execute(
                """
                UPDATE housing_announcements
                SET project_id=%s, updated_at=now()
                WHERE id=%s
                """,
                (project_id, announcement["id"]),
            )

        candidate_count = refresh_project_complex_candidates(conn, observed_at=observed_at)
        return {
            "accepted": not announcement_conflict,
            "project_id": project_id,
            "project_created": project_created,
            "revision_appended": revision_appended,
            "alias_appended": alias_appended,
            "announcement_conflict": announcement_conflict,
            "crosswalk_candidates_created": candidate_count,
        }


def refresh_project_complex_candidates(conn, *, observed_at: datetime | None = None) -> int:
    """같은 자치구·정규화 주소에서 양쪽이 유일한 pair만 UNVERIFIED 후보로 만든다."""
    known_at = observed_at or datetime.now(timezone.utc)
    projects = conn.execute(
        """
        SELECT revision.project_id, revision.bjd_code, revision.exact_address
        FROM housing_project_revision revision
        WHERE revision.identity_status <> 'REJECTED'
          AND NOT EXISTS (
            SELECT 1 FROM housing_project_revision next_revision
            WHERE next_revision.supersedes_revision_id=revision.id
          )
        """
    ).fetchall()
    complexes = conn.execute(
        """
        SELECT revision.complex_id, revision.bjd_code, revision.exact_address
        FROM housing_complex_revision revision
        WHERE revision.identity_status <> 'REJECTED'
          AND NOT EXISTS (
            SELECT 1 FROM housing_complex_revision next_revision
            WHERE next_revision.supersedes_revision_id=revision.id
          )
        """
    ).fetchall()

    projects_by_key: dict[tuple[str, str], list] = {}
    complexes_by_key: dict[tuple[str, str], list] = {}
    for row in projects:
        address_key = _address_key(row["exact_address"])
        if row["bjd_code"] and address_key:
            projects_by_key.setdefault((row["bjd_code"], address_key), []).append(row)
    for row in complexes:
        address_key = _address_key(row["exact_address"])
        if row["bjd_code"] and address_key:
            complexes_by_key.setdefault((row["bjd_code"], address_key), []).append(row)

    created = 0
    for key, project_rows in projects_by_key.items():
        complex_rows = complexes_by_key.get(key, [])
        if len(project_rows) != 1 or len(complex_rows) != 1:
            continue
        project_id = project_rows[0]["project_id"]
        complex_id = complex_rows[0]["complex_id"]
        current = conn.execute(
            """
            SELECT revision.id
            FROM housing_project_complex_crosswalk_revision revision
            WHERE revision.project_id=%s AND revision.complex_id=%s
              AND NOT EXISTS (
                SELECT 1 FROM housing_project_complex_crosswalk_revision next_revision
                WHERE next_revision.supersedes_revision_id=revision.id
              )
            LIMIT 1
            """,
            (project_id, complex_id),
        ).fetchone()
        if current is not None:
            continue
        conn.execute(
            """
            INSERT INTO housing_project_complex_crosswalk_revision
                (project_id, complex_id, crosswalk_status,
                 identity_source, known_at)
            VALUES (%s, %s, 'UNVERIFIED', %s, %s)
            """,
            (project_id, complex_id, CROSSWALK_IDENTITY_SOURCE, known_at),
        )
        created += 1
    return created
