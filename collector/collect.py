#!/usr/bin/env python3
"""집별 수집 엔트리포인트.

사용법:
  python collect.py              # 전체 수집 1회
  python collect.py --source applyhome  # 특정 소스만
  python collect.py --schedule   # APScheduler 데몬 모드
"""
import argparse
import logging
import sys
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).parent / "src"))

from jipbyul_collector.adapters.announcement_pdf import AnnouncementPdfAdapter
from jipbyul_collector.adapters.applyhome import (
    ApplyhomeAptAdapter,
    ApplyhomePblPvtRentAdapter,
    ApplyhomeUnrankedAdapter,
)
from jipbyul_collector.adapters.base import BaseAdapter, CollectResult, FailureReason, psycopg_json
from jipbyul_collector.adapters.ecos import EcosAdapter
from jipbyul_collector.adapters.juso_coordinate import JusoCoordinateAdapter
from jipbyul_collector.adapters.kapt import KaptBasicAdapter
from jipbyul_collector.adapters.lh import LhNoticeAdapter
from jipbyul_collector.adapters.molit import MolitAdapter
from jipbyul_collector.adapters.reb_complex import RebComplexIdentityAdapter
from jipbyul_collector.adapters.rone import RoneAptSaleIndexAdapter
from jipbyul_collector.common.db import close_pool
from jipbyul_collector.common.settings import (
    ANNOUNCEMENT_PDF_ENABLED,
    JUSO_COORD_KEY,
    JUSO_SEARCH_KEY,
    RONE_KEY,
    SAFETY_MARGIN_SHADOW_BATCH_SIZE,
    SAFETY_MARGIN_SHADOW_ENABLED,
)

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s — %(message)s",
    datefmt="%H:%M:%S",
)
# httpx INFO 로그에는 serviceKey 쿼리 파라미터가 포함되므로 외부 요청 URL을 기록하지 않는다.
logging.getLogger("httpx").setLevel(logging.WARNING)
logger = logging.getLogger("collect")

_ADAPTERS = {
    "applyhome_apt":         ApplyhomeAptAdapter,
    "applyhome_unranked":    ApplyhomeUnrankedAdapter,
    "applyhome_pblpvtrent":  ApplyhomePblPvtRentAdapter,
    "lh":                 LhNoticeAdapter,
    "molit":              MolitAdapter,
    "kapt":               KaptBasicAdapter,
    "ecos":               EcosAdapter,
    "reb_complex":        RebComplexIdentityAdapter,
    "juso_coordinate":    JusoCoordinateAdapter,
    "rone":               RoneAptSaleIndexAdapter,
}

if ANNOUNCEMENT_PDF_ENABLED:
    _ADAPTERS["announcement_pdf"] = AnnouncementPdfAdapter


def run_all(source_filter: str | None = None, trigger: str = "CRON") -> CollectResult:
    results = []
    with httpx.Client(timeout=30) as client:
        for name, cls in _ADAPTERS.items():
            if source_filter and source_filter not in name:
                continue
            logger.info("▶ %s 시작", name)
            result = cls(client).run_logged(trigger)
            results.append(result)
            logger.info("✓ %s 완료 status=%s", name, result.status)
    if not results:
        return CollectResult.build(
            attempted_count=0,
            fetched_count=0,
            succeeded_count=0,
            failed_count=0,
            new_count=0,
            failure_reasons=[
                FailureReason("collect", source_filter, None, None, "INVALID_SOURCE_FILTER")
            ],
        )
    return CollectResult.combine(results)


def run_scheduled() -> None:
    from apscheduler.schedulers.blocking import BlockingScheduler
    from apscheduler.triggers.cron import CronTrigger
    from apscheduler.triggers.interval import IntervalTrigger

    sched = BlockingScheduler(timezone="Asia/Seoul")
    # 운영자 수기 수집 잡(collection_job) 폴링 — 30초 간격
    sched.add_job(drain_collection_jobs, IntervalTrigger(seconds=30), id="manual_collect_drain")
    # 운영자 수동 SH 공고 큐(manual_announcement_queue) 폴링 — 30초 간격
    sched.add_job(drain_manual_announcements, IntervalTrigger(seconds=30), id="manual_announcement_drain")
    # 안전마진 identity review command — 30초 간격
    sched.add_job(drain_margin_review_commands, IntervalTrigger(seconds=30), id="margin_review_drain")
    # 청약홈 / LH — 1일 2회 (08:00, 20:00)
    sched.add_job(lambda: run_all("applyhome"), CronTrigger(hour="8,20", minute=0))
    if ANNOUNCEMENT_PDF_ENABLED:
        sched.add_job(lambda: run_all("announcement_pdf"), CronTrigger(hour="8,20", minute=20))
    else:
        logger.info("ANNOUNCEMENT_PDF_ENABLED=false: 모집공고 PDF 격리 수집 job 비활성")
    sched.add_job(lambda: run_all("lh"),        CronTrigger(hour="8,20", minute=5))
    # 실거래 — 1일 2회 (06:00, 18:00, 데이터량 많아 별도)
    sched.add_job(lambda: run_all("molit"),     CronTrigger(hour="6,18", minute=0))
    # K-apt 총세대수 — 매주 일요일 04:30 (단지 기본정보는 변동이 적음)
    sched.add_job(lambda: run_all("kapt"), CronTrigger(day_of_week="sun", hour=4, minute=30))
    # 공식 공동주택 identity — 매주 일요일 05:00
    sched.add_job(
        lambda: run_all("reb_complex"),
        CronTrigger(day_of_week="sun", hour=5, minute=0),
    )
    # 도로명주소 좌표 보강 — 두 승인키가 모두 있을 때 매일 05:30 batch 처리
    if JUSO_SEARCH_KEY and JUSO_COORD_KEY:
        sched.add_job(
            lambda: run_all("juso_coordinate"),
            CronTrigger(hour=5, minute=30),
        )
    else:
        logger.info(
            "JUSO_SEARCH_API_KEY/JUSO_COORD_API_KEY 미설정: 좌표 보강 job 비활성"
        )
    # ECOS — 1일 1회 (09:00)
    sched.add_job(lambda: run_all("ecos"),      CronTrigger(hour=9, minute=0))
    # R-ONE 월간 지수 — key가 있을 때만 매주 월요일 09:15
    if RONE_KEY:
        sched.add_job(
            lambda: run_all("rone"),
            CronTrigger(day_of_week="mon", hour=9, minute=15),
        )
    else:
        logger.info("RONE_API_KEY 미설정: R-ONE 정기 수집 job 비활성")
    if SAFETY_MARGIN_SHADOW_ENABLED:
        sched.add_job(
            run_margin_shadow,
            CronTrigger(hour=2, minute=30),
            id="safety_margin_shadow",
        )
    else:
        logger.info("SAFETY_MARGIN_SHADOW_ENABLED=false: 안전마진 SHADOW 계산 job 비활성")
    # 자체 지수(시장온도·전세온도) — 매주 월요일 10:00 (주간 실거래 반영)
    sched.add_job(run_indices, CronTrigger(day_of_week="mon", hour=10, minute=0))
    # API 소유 알림 데이터(03:30) 다음에 Collector 소유 데이터를 정리한다.
    sched.add_job(run_retention, CronTrigger(hour=3, minute=45), id="collector_retention")

    logger.info("스케줄러 시작 (Ctrl-C로 종료)")
    try:
        sched.start()
    except (KeyboardInterrupt, SystemExit):
        pass
    finally:
        close_pool()


def drain_collection_jobs() -> None:
    """PENDING 수집 잡을 1건 집어 실행한다(운영자 수기 트리거). 스케줄러가 주기 호출."""
    from jipbyul_collector.common.db import get_conn

    with get_conn() as conn:
        row = conn.execute(
            """
            SELECT id, source FROM collection_job
            WHERE status = 'PENDING'
            ORDER BY requested_at
            FOR UPDATE SKIP LOCKED
            LIMIT 1
            """
        ).fetchone()
        if row is None:
            return
        job_id, source = row["id"], row["source"]
        conn.execute(
            "UPDATE collection_job SET status='RUNNING', started_at=now() WHERE id=%s",
            (job_id,),
        )
        conn.commit()

    logger.info("▶ 수기 수집 잡 #%s (%s) 시작", job_id, source)
    try:
        if source == "margin_shadow":
            shadow = run_margin_shadow()
            reasons = (
                [
                    FailureReason(
                        "margin_shadow",
                        "announcement_batch",
                        None,
                        None,
                        "SHADOW_ANNOUNCEMENT_FAILURE",
                    )
                ]
                if shadow.failed_count
                else []
            )
            result = CollectResult.build(
                attempted_count=shadow.attempted_count,
                fetched_count=shadow.completed_count,
                succeeded_count=shadow.completed_count,
                failed_count=shadow.failed_count,
                new_count=shadow.completed_count,
                failure_reasons=reasons,
                details={
                    "attemptedCount": shadow.attempted_count,
                    "completedCount": shadow.completed_count,
                    "failedCount": shadow.failed_count,
                },
            )
        else:
            result = run_all(source, trigger="MANUAL")
        status = result.status
        message = None if status == "SUCCESS" else (
            f"{result.failed_count}/{result.attempted_count} scopes failed"
        )
    except Exception as e:  # noqa: BLE001 — 잡 실패는 기록하고 스케줄러는 계속
        status, message = "FAILED", type(e).__name__.upper()
        result = CollectResult.build(
            attempted_count=1,
            fetched_count=0,
            succeeded_count=0,
            failed_count=1,
            new_count=0,
            failure_reasons=[FailureReason("collection_job", source, None, None, message)],
        )
        logger.error("수기 수집 잡 #%s 실패 error_code=%s", job_id, message)

    with get_conn() as conn:
        conn.execute(
            """
            UPDATE collection_job
            SET status=%s, finished_at=now(), message=%s, result_json=%s
            WHERE id=%s
            """,
            (status, message, psycopg_json(result.as_json()), job_id),
        )
        conn.commit()
    logger.info("✓ 수기 수집 잡 #%s → %s", job_id, status)


def drain_margin_review_commands() -> None:
    """Phase 1 identity review command 큐를 tick마다 비운다."""
    from jipbyul_collector.review_command import (
        drain_margin_review_commands as drain_queue,
    )

    applied = drain_queue()
    if applied:
        logger.info("[MARGIN_REVIEW] command %d건 적용", applied)


class _ManualEmitter(BaseAdapter):
    """수동 공고 드레인 전용 — emit_event(domain_event 발행)만 재사용. 외부 호출 없음."""
    source_code = "ADMIN_MANUAL"

    def __init__(self) -> None:  # emit_event는 httpx client 불필요
        pass

    def run(self) -> int:
        return 0


def drain_manual_announcements() -> None:
    """운영자 수동 SH 공고 큐를 1건 처리. Spring은 큐에만 쓰고 본체 적재는 여기서.

    기존 upsert_announcement(이벤트 발행·캘린더 동기화) + upsert_units를 그대로 재사용한다.
    """
    from jipbyul_collector.common.db import get_conn
    from jipbyul_collector.normalize.announcement import _make_hash, upsert_announcement
    from jipbyul_collector.normalize.announcement_detail import replace_announcement_detail
    from jipbyul_collector.normalize.announcement_unit import upsert_units

    with get_conn() as conn:
        row = conn.execute(
            """
            SELECT id, payload FROM manual_announcement_queue
            WHERE status = 'PENDING'
            ORDER BY requested_at
            FOR UPDATE SKIP LOCKED
            LIMIT 1
            """
        ).fetchone()
        if row is None:
            return
        qid, payload = row["id"], row["payload"]
        conn.execute(
            "UPDATE manual_announcement_queue SET status='RUNNING' WHERE id=%s", (qid,)
        )
        conn.commit()

    source_ref_id = f"MANUAL-{qid}"
    logger.info("▶ 수동 공고 큐 #%s (%s) 처리", qid, payload.get("supplyType"))
    try:
        upsert_announcement(
            source_code="ADMIN_MANUAL",
            source_ref_id=source_ref_id,
            pblanc_no=None,
            title=payload.get("title"),
            supply_type=payload.get("supplyType"),
            gu_name=payload.get("guName"),
            bjd_code=None,
            apply_start=payload.get("applyStart"),
            apply_end=payload.get("applyEnd"),
            winner_date=payload.get("winnerDate"),
            contract_date=payload.get("contractDate"),
            source_url=payload.get("sourceUrl"),
            summary_json={"manual": True},
            emitter=_ManualEmitter().emit_event,
            dong_name=payload.get("dongName"),
        )
        supply_type = payload.get("supplyType")
        presentation_type = (
            "COMPLEX_RENTAL"
            if supply_type in {"HAPPY_HOUSE", "LONG_TERM_JEONSE"}
            else "SCATTERED_RENTAL"
        )
        schedules = []
        if payload.get("applyStart") or payload.get("applyEnd"):
            schedules.append({
                "schedule_type": "APPLICATION",
                "starts_at": (
                    f"{payload['applyStart']}T00:00:00+09:00" if payload.get("applyStart") else None
                ),
                "ends_at": (
                    f"{payload['applyEnd']}T23:59:00+09:00" if payload.get("applyEnd") else None
                ),
                "label": "청약 접수",
            })
        for event_type, field, label in (
            ("WINNER_ANNOUNCEMENT", "winnerDate", "당첨자 발표"),
            ("CONTRACT", "contractDate", "계약"),
        ):
            if payload.get(field):
                schedules.append({
                    "schedule_type": event_type,
                    "starts_at": f"{payload[field]}T00:00:00+09:00",
                    "label": label,
                })
        region_names = list(dict.fromkeys(
            [name for name in [payload.get("guName"), *(payload.get("regions") or [])] if name]
        ))
        sites = [
            {
                "source_site_ref": site.get("sourceSiteRef"),
                "site_kind": site.get("siteKind") or (
                    "COMPLEX" if presentation_type == "COMPLEX_RENTAL" else "PROPERTY"
                ),
                "name": site.get("name"),
                "address": site.get("address"),
                "gu_name": site.get("guName"),
                "dong_name": site.get("dongName"),
                "offerings": [
                    {
                        "target_group": offering.get("targetGroup"),
                        "house_type": offering.get("houseType"),
                        "area_m2": offering.get("areaM2"),
                        "total_count": offering.get("totalCount"),
                        "supply_count": offering.get("supplyCount"),
                        "waitlist_count": offering.get("waitlistCount"),
                        "deposit_min_won": offering.get("depositMinWon"),
                        "deposit_max_won": offering.get("depositMaxWon"),
                        "monthly_rent_min_won": offering.get("monthlyRentMinWon"),
                        "monthly_rent_max_won": offering.get("monthlyRentMaxWon"),
                        "terms_text": offering.get("termsText"),
                    }
                    for offering in (site.get("offerings") or [])
                ],
            }
            for site in (payload.get("sites") or [])
        ]
        attachments = [
            {
                "file_type": attachment.get("fileType"),
                "file_name": attachment.get("fileName"),
                "file_url": attachment.get("fileUrl"),
            }
            for attachment in (payload.get("attachments") or [])
            if attachment.get("fileName") and attachment.get("fileUrl")
        ]
        replace_announcement_detail(
            "ADMIN_MANUAL",
            source_ref_id,
            presentation_type=presentation_type,
            recruitment_type=payload.get("recruitmentType") or "NEW",
            target_groups=payload.get("targetGroups")
            or (["YOUTH"] if "청년" in (payload.get("title") or "") else []),
            published_date=payload.get("publishedDate"),
            notice_status=payload.get("noticeStatus") or "공고중",
            regions=[{"gu_name": name} for name in region_names],
            schedules=schedules,
            sites=sites,
            attachments=attachments,
        )
        units = [
            {
                "house_type": u.get("houseType"),
                "area_m2": u.get("areaM2"),
                "supply_count": u.get("supplyCount"),
                "supply_amount_manwon": u.get("supplyAmountManwon"),
            }
            for u in (payload.get("units") or [])
        ]
        upsert_units("ADMIN_MANUAL", source_ref_id, units)

        with get_conn() as conn:
            ann = conn.execute(
                "SELECT id FROM housing_announcements WHERE dedup_hash = %s",
                (_make_hash("ADMIN_MANUAL", source_ref_id),),
            ).fetchone()
            conn.execute(
                """
                UPDATE manual_announcement_queue
                SET status='DONE', announcement_id=%s, processed_at=now() WHERE id=%s
                """,
                (ann["id"] if ann else None, qid),
            )
            conn.commit()
        logger.info("✓ 수동 공고 큐 #%s → DONE (공고 #%s)", qid, ann["id"] if ann else None)
    except Exception as e:  # noqa: BLE001 — 잡 실패는 기록하고 스케줄러는 계속
        logger.exception("수동 공고 큐 #%s 실패", qid)
        with get_conn() as conn:
            conn.execute(
                """
                UPDATE manual_announcement_queue
                SET status='FAILED', message=%s, processed_at=now() WHERE id=%s
                """,
                (str(e)[:500], qid),
            )
            conn.commit()


def run_indices() -> None:
    """자체 산출 지수(시장온도·전세온도) 주간 배치."""
    from jipbyul_collector.indices.temperature import run_index_computation

    logger.info("▶ 자체 지수 산출 시작")
    run_index_computation()
    logger.info("✓ 자체 지수 산출 완료")


def run_retention() -> None:
    """Collector 소유 terminal event와 raw payload를 제한 배치로 정리한다."""
    from jipbyul_collector.retention import run_collector_retention

    run_collector_retention()


def run_margin_shadow():
    """CURRENT_COMPLETED_OWNERSHIP SHADOW 계산을 공고별로 격리 실행한다."""
    from jipbyul_collector.margin.shadow_runner import (
        run_completed_ownership_shadow_batch,
    )

    result = run_completed_ownership_shadow_batch(
        batch_size=SAFETY_MARGIN_SHADOW_BATCH_SIZE
    )
    logger.info(
        "안전마진 SHADOW 완료 attempted=%s completed=%s failed=%s",
        result.attempted_count,
        result.completed_count,
        result.failed_count,
    )
    return result


def backfill_calendar() -> None:
    """외부 호출 없이 기존 housing_announcements 날짜 필드에서 calendar_items 재생성."""
    from jipbyul_collector.common.db import get_conn
    from jipbyul_collector.normalize.calendar import sync_announcement_calendar

    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT id, gu_name, apply_start, apply_end,
                   winner_announce_date, contract_date
            FROM housing_announcements
            """
        ).fetchall()
        for r in rows:
            sync_announcement_calendar(
                conn, r["id"], r["gu_name"], r["apply_start"], r["apply_end"],
                r["winner_announce_date"], r["contract_date"],
            )
    logger.info("calendar 백필 완료: 공고 %d건", len(rows))


def backfill_complexes() -> None:
    """외부 호출·이벤트 발행 없이 housing_complex 검색 레지스트리를 재계산한다."""
    from jipbyul_collector.normalize.complex_registry import backfill_housing_complexes

    count = backfill_housing_complexes()
    logger.info("단지 레지스트리 백필 완료: %d개", count)


def backfill_announcement_region() -> None:
    """저장된 청약홈 원문에서 기존 공고의 법정동·bjd_code 재해석 (외부 호출 없음)."""
    from jipbyul_collector.normalize.announcement import backfill_announcement_region as run

    scanned, updated = run()
    logger.info("공고 지역 백필 완료: 원문 %d건 중 %d건 갱신", scanned, updated)


def backfill_rent(months: int) -> None:
    """전월세 실거래 과거 N개월 백필 (이벤트 미발행 — 알림·피드 안전)."""
    with httpx.Client(timeout=30) as client:
        MolitAdapter(client).backfill_rent(months)


def backfill_tx(months: int, sido: str | None) -> None:
    """전 거래유형 과거 N개월 백필 (이벤트 미발행). sido=LAWD 접두사(41=경기)."""
    with httpx.Client(timeout=30) as client:
        MolitAdapter(client).backfill_transactions(months, sido)


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument(
        "--source",
        help="특정 소스만 실행 (applyhome/lh/molit/ecos/kapt)",
    )
    p.add_argument("--schedule", action="store_true", help="스케줄러 데몬 모드")
    p.add_argument("--backfill-calendar", action="store_true",
                   help="기존 공고에서 calendar_items 재생성 (외부 호출 없음)")
    p.add_argument("--backfill-complexes", action="store_true",
                   help="기존 실거래에서 단지 검색 레지스트리 재생성 (이벤트 미발행)")
    p.add_argument("--backfill-announcement-region", action="store_true",
                   help="저장된 청약홈 원문에서 공고 법정동·bjd_code 재해석 (외부 호출 없음)")
    p.add_argument("--backfill-rent", type=int, metavar="MONTHS",
                   help="전월세 과거 N개월 백필 (예: 36 = 3년). 이벤트 미발행")
    p.add_argument("--backfill-tx", type=int, metavar="MONTHS",
                   help="전 거래유형 과거 N개월 백필 (V21 경기 편입 1회용). 이벤트 미발행")
    p.add_argument("--sido", metavar="LAWD_PREFIX",
                   help="--backfill-tx 대상 시/도 LAWD 접두사 (예: 41=경기). 생략 시 전체")
    p.add_argument("--indices", action="store_true",
                   help="자체 지수(시장온도·전세온도) 1회 산출")
    p.add_argument("--retention", action="store_true",
                   help="collector 소유 데이터 보존기간 작업 1회 실행")
    p.add_argument("--margin-shadow", action="store_true",
                   help="완료주택·입주 전 신축 안전마진 SHADOW batch 1회 실행")
    args = p.parse_args()

    if args.margin_shadow:
        run_margin_shadow()
        close_pool()
    elif args.retention:
        run_retention()
        close_pool()
    elif args.indices:
        run_indices()
        close_pool()
    elif args.backfill_complexes:
        backfill_complexes()
        close_pool()
    elif args.backfill_announcement_region:
        backfill_announcement_region()
        close_pool()
    elif args.backfill_tx:
        backfill_tx(args.backfill_tx, args.sido)
        close_pool()
    elif args.backfill_rent:
        backfill_rent(args.backfill_rent)
        close_pool()
    elif args.backfill_calendar:
        backfill_calendar()
        close_pool()
    elif args.schedule:
        run_scheduled()
    else:
        run_all(args.source)
        close_pool()


if __name__ == "__main__":
    main()
