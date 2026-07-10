-- 집별 V24 — 백오피스 B1: 수집 실행 로그에 트리거 구분(CRON 스케줄 / MANUAL 수동)을 남긴다.
-- 실행 로그 조회(GET /internal/admin/collect/logs)에서 CRON/MANUAL을 구분하기 위함.
ALTER TABLE collect_job_log
  ADD COLUMN trigger varchar(10) NOT NULL DEFAULT 'CRON';  -- CRON / MANUAL

CREATE INDEX idx_collect_job_log_recent ON collect_job_log(source_code, started_at DESC);
