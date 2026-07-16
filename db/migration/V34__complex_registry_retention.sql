-- 집별 V34 — 단지 검색 레지스트리와 신규 데이터 보존기간 기반.

CREATE TABLE housing_complex (
  id bigserial PRIMARY KEY,
  gu_name varchar(40) NOT NULL,
  complex_norm varchar(120) NOT NULL,
  display_name varchar(200) NOT NULL,
  dong_name varchar(60),
  build_year smallint,
  transaction_count bigint NOT NULL DEFAULT 0 CHECK (transaction_count >= 0),
  source_count integer NOT NULL DEFAULT 0 CHECK (source_count >= 0),
  last_contract_date date,
  latest_sale_price_manwon bigint,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (gu_name, complex_norm)
);

-- migration backfill은 domain_event를 만들지 않으며 collector writer와 같은 정규화식을 사용한다.
INSERT INTO housing_complex
    (gu_name, complex_norm, display_name, dong_name, build_year,
     transaction_count, source_count, last_contract_date, latest_sale_price_manwon)
SELECT gu_name,
       regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g') AS complex_norm,
       (array_agg(complex_name ORDER BY contract_date DESC, id DESC))[1] AS display_name,
       (array_agg(dong_name ORDER BY contract_date DESC, id DESC)
          FILTER (WHERE dong_name IS NOT NULL))[1] AS dong_name,
       (array_agg(build_year ORDER BY contract_date DESC, id DESC)
          FILTER (WHERE build_year IS NOT NULL))[1] AS build_year,
       count(*) AS transaction_count,
       count(DISTINCT source_code) AS source_count,
       max(contract_date) AS last_contract_date,
       (array_agg(price_manwon ORDER BY contract_date DESC, id DESC)
          FILTER (WHERE trade_type='SALE' AND price_manwon IS NOT NULL))[1]
          AS latest_sale_price_manwon
FROM real_estate_transactions
WHERE cancelled=false AND complex_name IS NOT NULL
  AND regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g') <> ''
GROUP BY gu_name, regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g');

CREATE INDEX idx_housing_complex_gu_recent
  ON housing_complex(gu_name, last_contract_date DESC);
CREATE INDEX idx_housing_complex_display_trgm
  ON housing_complex USING gin(display_name gin_trgm_ops);
CREATE INDEX idx_housing_complex_norm_trgm
  ON housing_complex USING gin(complex_norm gin_trgm_ops);

-- 단일 단지 registry 갱신과 상세 조회가 같은 canonical key를 사용한다.
CREATE INDEX idx_tx_gu_complex_norm_active
  ON real_estate_transactions
  (gu_name, regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g'))
  WHERE cancelled=false AND complex_name IS NOT NULL;

CREATE TABLE retention_policy_state (
  singleton_id smallint PRIMARY KEY DEFAULT 1 CHECK (singleton_id=1),
  effective_at timestamptz NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO retention_policy_state(singleton_id, effective_at) VALUES (1, now());

CREATE INDEX idx_notification_delivery_terminal_retention
  ON notification_delivery(terminal_at, id) WHERE terminal_at IS NOT NULL;
CREATE INDEX idx_notification_inbox_created_retention
  ON notification_inbox(created_at, id);
CREATE INDEX idx_domain_event_terminal_retention
  ON domain_event(status, terminal_at, id) WHERE terminal_at IS NOT NULL;
CREATE INDEX idx_raw_payload_fetched_retention
  ON raw_payload(fetched_at, id);

COMMENT ON TABLE housing_complex IS
  'collector가 관리하는 단지 검색 레지스트리. 동일 자치구 동명이단지는 주소 데이터 전까지 하나의 canonical key로 취급';
COMMENT ON TABLE retention_policy_state IS
  '자동 정리는 effective_at 이후 생성된 행에만 적용. 이전 행은 dry-run count만 제공';
