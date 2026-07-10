-- 집별 V26 — 백오피스 B2: 수동 공고 입력에 임시저장(DRAFT) 상태를 명시한다.
-- collector는 PENDING 행만 드레인하므로 DRAFT는 운영자가 발행하기 전까지 적재되지 않는다.
COMMENT ON COLUMN manual_announcement_queue.status IS 'DRAFT/PENDING/RUNNING/DONE/FAILED';
