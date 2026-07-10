-- 집별 V20 — display_available 자동 전환 규칙 고정(백엔드보완기획안 §2.1).
-- 연속 실패 3회 시 false, 성공 시 true. 판단 근거인 연속 실패 카운트를 저장한다.
-- 전환 주체는 콜렉터(_mark_source_health) 한 곳으로 고정.
ALTER TABLE source_health_status
  ADD COLUMN consecutive_failure_count int NOT NULL DEFAULT 0;
