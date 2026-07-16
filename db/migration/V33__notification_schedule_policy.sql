-- 집별 V33 — 알림 일정 lifecycle과 기본 방해금지 정책.

ALTER TABLE user_preferences
  ALTER COLUMN dnd_start SET DEFAULT '22:00',
  ALTER COLUMN dnd_end SET DEFAULT '08:00';

UPDATE user_preferences
SET dnd_start = '22:00',
    dnd_end = '08:00',
    updated_at = now()
WHERE dnd_start IS NULL AND dnd_end IS NULL;

ALTER TABLE domain_event
  ADD COLUMN schedule_revision_count integer NOT NULL DEFAULT 0
    CHECK (schedule_revision_count >= 0),
  ADD COLUMN last_schedule_revision_at timestamptz;

COMMENT ON COLUMN domain_event.milestone IS
  '예약 알림 business key 단계: D3/D1/D0/ON_DATE';
COMMENT ON COLUMN domain_event.schedule_revision_count IS
  '예약 event가 최초 일정과 다르게 정정된 횟수';
