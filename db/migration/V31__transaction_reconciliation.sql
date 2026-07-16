-- 집별 V31 — 실거래 원천 snapshot, 동일 거래 occurrence, 취소 상태.
-- 기존 dedup_hash UNIQUE는 한 릴리스 동안 호환 경로로 유지한다.

CREATE TABLE transaction_source_snapshot (
  id                    bigserial PRIMARY KEY,
  endpoint_code         varchar(40) NOT NULL REFERENCES source_registry(source_code),
  bjd_code              char(10) NOT NULL REFERENCES region_code(bjd_code),
  contract_month        char(7) NOT NULL,
  collected_at          timestamptz NOT NULL DEFAULT now(),
  all_pages_succeeded   boolean NOT NULL,
  item_count            integer NOT NULL DEFAULT 0 CHECK (item_count >= 0),
  page_count            integer NOT NULL DEFAULT 0 CHECK (page_count >= 0),
  discrepancy_count     integer NOT NULL DEFAULT 0 CHECK (discrepancy_count >= 0)
);

CREATE INDEX idx_tx_snapshot_scope
  ON transaction_source_snapshot(endpoint_code, bjd_code, contract_month, collected_at DESC);

ALTER TABLE real_estate_transactions
  ADD COLUMN source_item_key varchar(160),
  ADD COLUMN source_occurrence integer NOT NULL DEFAULT 1 CHECK (source_occurrence > 0),
  ADD COLUMN source_status varchar(20) NOT NULL DEFAULT 'ACTIVE'
    CHECK (source_status IN ('ACTIVE', 'CANCELLED')),
  ADD COLUMN cancelled boolean NOT NULL DEFAULT false,
  ADD COLUMN cancelled_at date,
  ADD COLUMN reconciliation_batch_id bigint
    REFERENCES transaction_source_snapshot(id) ON DELETE SET NULL;

-- 운영 데이터에 source identity가 선반영된 비정상 상태라면 unique index 생성 전에 중단한다.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM real_estate_transactions
    WHERE source_item_key IS NOT NULL
    GROUP BY source_code, source_item_key, source_occurrence
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION 'duplicate transaction source identity exists before V31 unique index';
  END IF;
END $$;

CREATE UNIQUE INDEX uq_tx_source_item_occurrence
  ON real_estate_transactions(source_code, source_item_key, source_occurrence)
  WHERE source_item_key IS NOT NULL;

CREATE INDEX idx_tx_active_region_month
  ON real_estate_transactions(gu_name, contract_month)
  WHERE cancelled = false;
