-- 집별 V25 — 관심단지별 새 실거래 알림 토글.
-- 기존 관심단지는 기존 동작을 유지하도록 기본값 true.
ALTER TABLE user_watch_complexes
  ADD COLUMN tx_alert_enabled boolean NOT NULL DEFAULT true;
