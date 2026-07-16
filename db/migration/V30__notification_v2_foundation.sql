-- 집별 V30 — 알림 V2 additive 기반과 domain_event lease/fencing.
-- 기존 notification_logs 경로는 유지하고 V2 쓰기/읽기는 기능 플래그가 켜질 때까지 사용하지 않는다.

ALTER TABLE domain_event
  ADD COLUMN claim_token uuid,
  ADD COLUMN claimed_by varchar(100),
  ADD COLUMN lease_expires_at timestamptz,
  ADD COLUMN next_attempt_at timestamptz,
  ADD COLUMN last_error_code varchar(80),
  ADD COLUMN milestone varchar(20),
  ADD COLUMN cancelled_at timestamptz,
  ADD COLUMN cancel_reason varchar(300),
  ADD COLUMN fanout_seq bigint,
  ADD COLUMN terminal_at timestamptz;

CREATE INDEX idx_domain_event_due_v2
  ON domain_event(status, scheduled_at, next_attempt_at)
  WHERE status = 'NEW';

CREATE INDEX idx_domain_event_stale_claim_v2
  ON domain_event(status, lease_expires_at)
  WHERE status = 'CLAIMED';

CREATE UNIQUE INDEX uq_domain_event_fanout_seq
  ON domain_event(fanout_seq)
  WHERE fanout_seq IS NOT NULL;

-- PostgreSQL sequence와 달리 counter 갱신이 fan-out 트랜잭션과 함께 rollback된다.
CREATE TABLE notification_fanout_sequence (
  singleton_id smallint PRIMARY KEY DEFAULT 1 CHECK (singleton_id = 1),
  last_value bigint NOT NULL DEFAULT 0 CHECK (last_value >= 0),
  updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO notification_fanout_sequence (singleton_id, last_value) VALUES (1, 0);

CREATE TABLE notification_inbox (
  id bigserial PRIMARY KEY,
  anonymous_id uuid NOT NULL REFERENCES anonymous_users(anonymous_id) ON DELETE CASCADE,
  domain_event_id bigint REFERENCES domain_event(id) ON DELETE SET NULL,
  digest_key varchar(100),
  dedup_key varchar(200) NOT NULL,
  title varchar(120) NOT NULL,
  body varchar(300) NOT NULL,
  link varchar(500),
  ref_type varchar(20),
  ref_id bigint,
  state varchar(10) NOT NULL DEFAULT 'UNREAD',
  created_at timestamptz NOT NULL DEFAULT now(),
  read_at timestamptz,
  UNIQUE (anonymous_id, dedup_key)
);

CREATE INDEX idx_notification_inbox_user_created
  ON notification_inbox(anonymous_id, created_at DESC, id DESC);

CREATE INDEX idx_notification_logs_user_sent
  ON notification_logs(anonymous_id, sent_at DESC, id DESC);

CREATE TABLE notification_delivery (
  id bigserial PRIMARY KEY,
  inbox_id bigint NOT NULL REFERENCES notification_inbox(id) ON DELETE CASCADE,
  device_id bigint REFERENCES user_devices(id) ON DELETE SET NULL,
  provider varchar(20) NOT NULL,
  channel varchar(10) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'PENDING',
  claim_token uuid,
  claimed_by varchar(100),
  claimed_at timestamptz,
  lease_expires_at timestamptz,
  attempt_count int NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  last_failure_kind varchar(24),
  last_failure_code varchar(80),
  created_at timestamptz NOT NULL DEFAULT now(),
  sent_at timestamptz,
  terminal_at timestamptz,
  UNIQUE (inbox_id, device_id, channel)
);

CREATE INDEX idx_notification_delivery_v2_due
  ON notification_delivery(status, next_attempt_at)
  WHERE status IN ('PENDING', 'RETRY_WAIT');

CREATE INDEX idx_notification_delivery_stale_claim
  ON notification_delivery(status, lease_expires_at)
  WHERE status = 'CLAIMED';

CREATE TABLE notification_digest_run (
  id bigserial PRIMARY KEY,
  anonymous_id uuid NOT NULL REFERENCES anonymous_users(anonymous_id) ON DELETE CASCADE,
  digest_date date NOT NULL,
  from_fanout_seq bigint NOT NULL CHECK (from_fanout_seq >= 0),
  to_fanout_seq bigint NOT NULL CHECK (to_fanout_seq >= from_fanout_seq),
  category_counts jsonb NOT NULL DEFAULT '{}'::jsonb,
  status varchar(16) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  completed_at timestamptz,
  terminal_at timestamptz,
  UNIQUE (anonymous_id, digest_date)
);

CREATE INDEX idx_notification_digest_run_created
  ON notification_digest_run(created_at);

CREATE TABLE notification_digest_cursor (
  anonymous_id uuid PRIMARY KEY REFERENCES anonymous_users(anonymous_id) ON DELETE CASCADE,
  last_fanout_seq bigint NOT NULL DEFAULT 0 CHECK (last_fanout_seq >= 0),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE notification_replay_audit (
  id bigserial PRIMARY KEY,
  target_type varchar(30) NOT NULL,
  target_id_snapshot varchar(100) NOT NULL,
  reason varchar(500) NOT NULL,
  requested_by varchar(100),
  requested_at timestamptz NOT NULL DEFAULT now(),
  result varchar(30) NOT NULL,
  result_detail varchar(500)
);

CREATE INDEX idx_notification_replay_audit_requested
  ON notification_replay_audit(requested_at);

-- 기기 FK를 NULL로 만들기 전에 미전송 작업을 terminal CANCELLED로 남긴다.
CREATE FUNCTION cancel_notification_delivery_before_device_delete()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  UPDATE notification_delivery
  SET status = 'CANCELLED',
      last_failure_kind = 'PERMANENT_DEVICE',
      last_failure_code = 'DEVICE_DELETED',
      claim_token = NULL,
      claimed_by = NULL,
      claimed_at = NULL,
      lease_expires_at = NULL,
      terminal_at = now()
  WHERE device_id = OLD.id
    AND status IN ('PENDING', 'CLAIMED', 'RETRY_WAIT');
  RETURN OLD;
END;
$$;

CREATE TRIGGER cancel_delivery_before_device_delete
BEFORE DELETE ON user_devices
FOR EACH ROW EXECUTE FUNCTION cancel_notification_delivery_before_device_delete();
