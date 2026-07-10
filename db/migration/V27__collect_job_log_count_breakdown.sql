-- 집별 V27 — 백오피스 B1: 수집 실행 로그 건수를 수집/신규/중복으로 분리한다.
-- fetched_count는 원천에서 읽어 대상 범위로 처리한 건수, new_count는 신규 적재 건수,
-- duplicate_count는 이미 적재되어 멱등 upsert로 넘어간 건수다.
ALTER TABLE collect_job_log
  ADD COLUMN new_count int,
  ADD COLUMN duplicate_count int;

UPDATE collect_job_log
SET new_count = fetched_count
WHERE new_count IS NULL AND fetched_count IS NOT NULL;

COMMENT ON COLUMN collect_job_log.fetched_count IS '원천에서 읽어 대상 범위로 처리한 건수';
COMMENT ON COLUMN collect_job_log.new_count IS '신규 적재 건수';
COMMENT ON COLUMN collect_job_log.duplicate_count IS '이미 적재되어 중복 처리된 건수';
