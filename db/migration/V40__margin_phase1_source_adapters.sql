-- 집별 안전마진 v2 Phase 1 source adapter 기반.
-- 공식 단지 식별정보와 R-ONE 월간 자치구 지수 source를 등록하고
-- 수집 실행별 coverage 세부정보를 보존한다.

INSERT INTO source_registry
    (source_code, name, grade, collect_type, license, base_url)
VALUES
    ('REB_COMPLEX_IDENTITY', '한국부동산원 공동주택 단지 식별정보', 'A', 'API',
     '이용허락범위 제한 없음',
     'https://api.odcloud.kr/api/AptIdInfoSvc/v1'),
    ('REB_RONE_APT_INDEX', '한국부동산원 월간 아파트 매매가격지수', 'A', 'API',
     '이용허락범위 제한 없음',
     'https://www.reb.or.kr/r-one/openapi')
ON CONFLICT (source_code) DO NOTHING;

ALTER TABLE collect_job_log
  ADD COLUMN details_json jsonb NOT NULL DEFAULT '{}'::jsonb;

INSERT INTO market_indices (index_code, name, region, source_code, phase)
SELECT 'RONE_APT_SALE_' || sigungu_code,
       gu_name || ' 아파트 월간 매매가격지수',
       gu_name,
       'REB_RONE_APT_INDEX',
       'V2'
  FROM region_code
 WHERE left(bjd_code, 2) = '11'
   AND dong_name IS NULL
ON CONFLICT (index_code) DO NOTHING;

COMMENT ON COLUMN collect_job_log.details_json IS
  'source adapter의 coverage·결측·충돌 집계. 비밀값이나 원문 payload는 저장하지 않음';
