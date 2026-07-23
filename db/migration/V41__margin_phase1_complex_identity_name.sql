-- 집별 안전마진 v2 Phase 1 단지 identity 충돌 검토 기반.
-- 공식 단지명을 revision에 보존해 legacy registry 충돌을 원문 재조회 없이 재현한다.

ALTER TABLE housing_complex_revision
  ADD COLUMN display_name varchar(300);

COMMENT ON COLUMN housing_complex_revision.display_name IS
  '원천이 제공한 당시 단지명. identity 충돌 검토용이며 단독 canonical key로 사용하지 않음';
