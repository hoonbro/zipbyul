-- 집별 안전마진 v2 Phase 1 R-ONE 정밀도 보존.
-- R-ONE 지수는 소수점 2자리를 넘으므로 snapshot과 revision의 6자리 계약을 맞춘다.

ALTER TABLE market_index_snapshots
  ALTER COLUMN value TYPE numeric(18,6);

COMMENT ON COLUMN market_index_snapshots.value IS
  '원천 지수값. R-ONE material change 비교와 revision 재현을 위해 소수점 6자리 보존';
