-- 집별 V32 — 구조화 수집 결과, PARTIAL 상태, 공고 일정 타입 분리.

UPDATE collect_job_log SET status = 'FAILED' WHERE status = 'FAIL';

ALTER TABLE collect_job_log
  ADD COLUMN attempted_count integer NOT NULL DEFAULT 0 CHECK (attempted_count >= 0),
  ADD COLUMN succeeded_count integer NOT NULL DEFAULT 0 CHECK (succeeded_count >= 0),
  ADD COLUMN failed_count integer NOT NULL DEFAULT 0 CHECK (failed_count >= 0),
  ADD COLUMN excluded_count integer NOT NULL DEFAULT 0 CHECK (excluded_count >= 0),
  ADD COLUMN failure_reasons jsonb NOT NULL DEFAULT '[]'::jsonb;

UPDATE collect_job_log
SET attempted_count = 1,
    succeeded_count = CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END,
    failed_count = CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END
WHERE attempted_count = 0;

ALTER TABLE collection_job
  ADD COLUMN result_json jsonb;

ALTER TABLE source_health_status
  ADD COLUMN last_status varchar(10),
  ADD COLUMN last_partial_at timestamptz,
  ADD COLUMN last_failure_scope jsonb NOT NULL DEFAULT '[]'::jsonb;

UPDATE source_health_status
SET last_status = CASE
  WHEN last_failure_at IS NOT NULL AND
       (last_success_at IS NULL OR last_failure_at > last_success_at) THEN 'FAILED'
  WHEN last_success_at IS NOT NULL THEN 'SUCCESS'
  ELSE NULL
END;

-- 원천 공고의 일정 분류는 domain_event.event_type과 별개인 계약이다.
ALTER TABLE announcement_schedule
  RENAME COLUMN event_type TO announcement_schedule_type;

ALTER INDEX idx_ann_schedule_start RENAME TO idx_ann_schedule_type_start;

COMMENT ON COLUMN announcement_schedule.announcement_schedule_type IS
  '원천 공고 일정 분류. domain_event.event_type과 별도 enum';

UPDATE source_registry
SET name = '청약홈 공공지원민간임대(청년안심주택 선별)'
WHERE source_code = 'APPLYHOME_PBLPVTRENT';

UPDATE housing_announcements
SET is_displayable = false,
    updated_at = now()
WHERE source_code = 'APPLYHOME_PBLPVTRENT'
  AND title NOT LIKE '%청년안심주택%'
  AND title NOT LIKE '%역세권청년주택%';
