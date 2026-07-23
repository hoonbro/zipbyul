-- 집별 안전마진 v2 Phase 1 도로명주소 좌표 원천과 멱등 재시도 상태.

INSERT INTO source_registry
    (source_code, name, grade, collect_type, license, base_url)
VALUES
    ('JUSO_COORDINATE', '행정안전부 도로명주소 좌표제공 API', 'A', 'API',
     '주소기반산업지원서비스 API 이용조건',
     'https://business.juso.go.kr/addrlink')
ON CONFLICT (source_code) DO NOTHING;

CREATE TABLE housing_complex_geocode_status (
  complex_id uuid PRIMARY KEY REFERENCES housing_complex_canonical(id),
  source_code varchar(40) NOT NULL REFERENCES source_registry(source_code),
  source_address_hash char(64) NOT NULL
    CHECK (source_address_hash ~ '^[0-9a-f]{64}$'),
  status varchar(20) NOT NULL
    CHECK (status IN ('MATCHED', 'NO_MATCH', 'AMBIGUOUS', 'FAILED')),
  attempt_count integer NOT NULL DEFAULT 1 CHECK (attempt_count > 0),
  matched_address_key varchar(100),
  last_error_code varchar(80),
  last_attempted_at timestamptz NOT NULL,
  retry_after timestamptz,
  CHECK ((status = 'MATCHED') = (matched_address_key IS NOT NULL)),
  CHECK ((status = 'FAILED') = (last_error_code IS NOT NULL))
);

CREATE INDEX idx_housing_complex_geocode_retry
  ON housing_complex_geocode_status(status, retry_after)
  WHERE status <> 'MATCHED';

COMMENT ON TABLE housing_complex_geocode_status IS
  '도로명주소 검색·좌표 매칭 결과와 재시도 시점. canonical 검증 상태를 자동 승격하지 않음';
