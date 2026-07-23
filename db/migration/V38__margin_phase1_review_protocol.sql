-- 집별 안전마진 v2 Phase 1 공통 기반 3/3
-- API가 요청하고 Collector가 적용하는 review command + 독립 승인자 protocol.

CREATE UNIQUE INDEX uq_announcement_unit_id_announcement
  ON announcement_unit(id, announcement_id);

CREATE TABLE margin_review_command (
  id bigserial PRIMARY KEY,
  command_type varchar(60) NOT NULL
    CHECK (command_type IN (
      'COMPLEX_IDENTITY_REVIEW', 'PROJECT_IDENTITY_REVIEW',
      'COMPLEX_SOURCE_ALIAS_REVIEW', 'PROJECT_SOURCE_ALIAS_REVIEW',
      'PROJECT_COMPLEX_CROSSWALK_REVIEW',
      'ANNOUNCEMENT_CLASSIFICATION_REVIEW', 'PRICE_TIER_REVIEW',
      'ARTIFACT_RETENTION_REVIEW',
      'MODEL_APPROVE', 'MODEL_SUSPEND', 'MODEL_START_REVALIDATION',
      'GLOBAL_PUBLICATION_DISABLE', 'GLOBAL_PUBLICATION_ENABLE'
    )),
  target_type varchar(50) NOT NULL
    CHECK (target_type IN (
      'COMPLEX', 'PROJECT', 'COMPLEX_SOURCE_ALIAS', 'PROJECT_SOURCE_ALIAS',
      'PROJECT_COMPLEX_CROSSWALK', 'ANNOUNCEMENT_CLASSIFICATION',
      'ANNOUNCEMENT_UNIT_PRICE', 'SOURCE_ARTIFACT',
      'MODEL_SEGMENT', 'GLOBAL_PUBLICATION'
    )),
  target_complex_id uuid REFERENCES housing_complex_canonical(id),
  target_project_id uuid REFERENCES housing_project(id),
  target_source_code varchar(40) REFERENCES source_registry(source_code),
  target_source_ref_id varchar(200),
  target_announcement_id bigint REFERENCES housing_announcements(id),
  target_announcement_unit_id bigint,
  target_source_artifact_id bigint REFERENCES margin_source_artifact(id),
  target_model_version varchar(120),
  target_segment_key varchar(300),
  target_global_singleton_id smallint,
  expected_revision_id bigint,
  payload jsonb NOT NULL DEFAULT '{}'::jsonb,
  idempotency_key varchar(200) NOT NULL UNIQUE,
  requested_by varchar(200) NOT NULL,
  requested_by_issuer varchar(300) NOT NULL,
  requested_by_client_id varchar(200),
  request_reason text NOT NULL,
  requested_at timestamptz NOT NULL DEFAULT now(),
  status varchar(20) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')),
  claim_token uuid,
  claimed_by varchar(200),
  claimed_at timestamptz,
  lease_expires_at timestamptz,
  attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  result_json jsonb,
  failure_code varchar(100),
  completed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (target_announcement_unit_id, target_announcement_id)
    REFERENCES announcement_unit(id, announcement_id),
  CHECK (
    (command_type = 'COMPLEX_IDENTITY_REVIEW' AND target_type = 'COMPLEX')
    OR (command_type = 'PROJECT_IDENTITY_REVIEW' AND target_type = 'PROJECT')
    OR (command_type = 'COMPLEX_SOURCE_ALIAS_REVIEW'
      AND target_type = 'COMPLEX_SOURCE_ALIAS')
    OR (command_type = 'PROJECT_SOURCE_ALIAS_REVIEW'
      AND target_type = 'PROJECT_SOURCE_ALIAS')
    OR (command_type = 'PROJECT_COMPLEX_CROSSWALK_REVIEW'
      AND target_type = 'PROJECT_COMPLEX_CROSSWALK')
    OR (command_type = 'ANNOUNCEMENT_CLASSIFICATION_REVIEW'
      AND target_type = 'ANNOUNCEMENT_CLASSIFICATION')
    OR (command_type = 'PRICE_TIER_REVIEW'
      AND target_type = 'ANNOUNCEMENT_UNIT_PRICE')
    OR (command_type = 'ARTIFACT_RETENTION_REVIEW'
      AND target_type = 'SOURCE_ARTIFACT')
    OR (command_type IN (
        'MODEL_APPROVE', 'MODEL_SUSPEND', 'MODEL_START_REVALIDATION'
      ) AND target_type = 'MODEL_SEGMENT')
    OR (command_type IN (
        'GLOBAL_PUBLICATION_DISABLE', 'GLOBAL_PUBLICATION_ENABLE'
      ) AND target_type = 'GLOBAL_PUBLICATION')
  ),
  CHECK (
    (target_type = 'COMPLEX'
      AND target_complex_id IS NOT NULL
      AND num_nonnulls(
        target_project_id, target_source_code, target_source_ref_id,
        target_announcement_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'PROJECT'
      AND target_project_id IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_source_code, target_source_ref_id,
        target_announcement_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'COMPLEX_SOURCE_ALIAS'
      AND target_complex_id IS NOT NULL
      AND target_source_code IS NOT NULL
      AND target_source_ref_id IS NOT NULL
      AND num_nonnulls(
        target_project_id, target_announcement_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'PROJECT_SOURCE_ALIAS'
      AND target_project_id IS NOT NULL
      AND target_source_code IS NOT NULL
      AND target_source_ref_id IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_announcement_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'PROJECT_COMPLEX_CROSSWALK'
      AND target_project_id IS NOT NULL
      AND target_complex_id IS NOT NULL
      AND num_nonnulls(
        target_source_code, target_source_ref_id,
        target_announcement_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'ANNOUNCEMENT_CLASSIFICATION'
      AND target_announcement_id IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_project_id, target_source_code,
        target_source_ref_id, target_announcement_unit_id,
        target_source_artifact_id, target_model_version, target_segment_key,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'ANNOUNCEMENT_UNIT_PRICE'
      AND target_announcement_id IS NOT NULL
      AND target_announcement_unit_id IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_project_id, target_source_code,
        target_source_ref_id, target_source_artifact_id,
        target_model_version, target_segment_key, target_global_singleton_id
      ) = 0)
    OR (target_type = 'SOURCE_ARTIFACT'
      AND target_source_artifact_id IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_project_id, target_source_code,
        target_source_ref_id, target_announcement_id,
        target_announcement_unit_id, target_model_version,
        target_segment_key, target_global_singleton_id
      ) = 0)
    OR (target_type = 'MODEL_SEGMENT'
      AND target_model_version IS NOT NULL
      AND target_segment_key IS NOT NULL
      AND num_nonnulls(
        target_complex_id, target_project_id, target_source_code,
        target_source_ref_id, target_announcement_id,
        target_announcement_unit_id, target_source_artifact_id,
        target_global_singleton_id
      ) = 0)
    OR (target_type = 'GLOBAL_PUBLICATION'
      AND target_global_singleton_id = 1
      AND num_nonnulls(
        target_complex_id, target_project_id, target_source_code,
        target_source_ref_id, target_announcement_id,
        target_announcement_unit_id, target_source_artifact_id,
        target_model_version, target_segment_key
      ) = 0)
  ),
  CHECK (
    (status = 'PENDING'
      AND claim_token IS NULL AND claimed_by IS NULL
      AND claimed_at IS NULL AND lease_expires_at IS NULL
      AND completed_at IS NULL AND failure_code IS NULL)
    OR (status = 'RUNNING'
      AND claim_token IS NOT NULL AND claimed_by IS NOT NULL
      AND claimed_at IS NOT NULL AND lease_expires_at IS NOT NULL
      AND completed_at IS NULL AND failure_code IS NULL)
    OR (status = 'DONE'
      AND claim_token IS NOT NULL AND claimed_by IS NOT NULL
      AND claimed_at IS NOT NULL AND completed_at IS NOT NULL
      AND failure_code IS NULL)
    OR (status = 'FAILED'
      AND completed_at IS NOT NULL AND failure_code IS NOT NULL)
  )
);

CREATE INDEX idx_margin_review_command_claim
  ON margin_review_command(status, next_attempt_at, id)
  WHERE status IN ('PENDING', 'RUNNING');

CREATE TABLE margin_review_command_approval (
  id bigserial PRIMARY KEY,
  command_id bigint NOT NULL REFERENCES margin_review_command(id),
  approver varchar(200) NOT NULL,
  approver_issuer varchar(300) NOT NULL,
  approver_client_id varchar(200),
  decision varchar(20) NOT NULL
    CHECK (decision IN ('APPROVED', 'REJECTED')),
  reason text NOT NULL,
  decided_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (command_id, approver_issuer, approver)
);

ALTER TABLE margin_source_artifact_retention_event
  ADD COLUMN review_command_id bigint REFERENCES margin_review_command(id),
  ADD CONSTRAINT ck_retention_release_has_review_command
    CHECK (action <> 'RELEASE_HOLD' OR review_command_id IS NOT NULL);

CREATE TABLE margin_review_command_result (
  id bigserial PRIMARY KEY,
  command_id bigint NOT NULL REFERENCES margin_review_command(id),
  complex_revision_id bigint REFERENCES housing_complex_revision(id),
  project_revision_id bigint REFERENCES housing_project_revision(id),
  complex_source_alias_revision_id bigint
    REFERENCES housing_complex_source_alias_revision(id),
  project_source_alias_revision_id bigint
    REFERENCES housing_project_source_alias_revision(id),
  project_complex_crosswalk_revision_id bigint
    REFERENCES housing_project_complex_crosswalk_revision(id),
  announcement_classification_revision_id bigint
    REFERENCES housing_announcement_classification_revision(id),
  unit_price_tier_revision_id bigint
    REFERENCES announcement_unit_price_tier_revision(id),
  unit_cost_coverage_revision_id bigint
    REFERENCES announcement_unit_cost_coverage_revision(id),
  artifact_retention_event_id bigint
    REFERENCES margin_source_artifact_retention_event(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (num_nonnulls(
    complex_revision_id, project_revision_id,
    complex_source_alias_revision_id, project_source_alias_revision_id,
    project_complex_crosswalk_revision_id,
    announcement_classification_revision_id,
    unit_price_tier_revision_id, unit_cost_coverage_revision_id,
    artifact_retention_event_id
  ) = 1)
);

CREATE UNIQUE INDEX uq_margin_result_complex_revision
  ON margin_review_command_result(complex_revision_id)
  WHERE complex_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_project_revision
  ON margin_review_command_result(project_revision_id)
  WHERE project_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_complex_alias_revision
  ON margin_review_command_result(complex_source_alias_revision_id)
  WHERE complex_source_alias_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_project_alias_revision
  ON margin_review_command_result(project_source_alias_revision_id)
  WHERE project_source_alias_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_crosswalk_revision
  ON margin_review_command_result(project_complex_crosswalk_revision_id)
  WHERE project_complex_crosswalk_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_classification_revision
  ON margin_review_command_result(announcement_classification_revision_id)
  WHERE announcement_classification_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_price_tier_revision
  ON margin_review_command_result(unit_price_tier_revision_id)
  WHERE unit_price_tier_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_cost_coverage_revision
  ON margin_review_command_result(unit_cost_coverage_revision_id)
  WHERE unit_cost_coverage_revision_id IS NOT NULL;
CREATE UNIQUE INDEX uq_margin_result_artifact_retention_event
  ON margin_review_command_result(artifact_retention_event_id)
  WHERE artifact_retention_event_id IS NOT NULL;

CREATE FUNCTION validate_margin_review_approval()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  requested_actor varchar(200);
  requested_issuer varchar(300);
  command_status varchar(20);
BEGIN
  SELECT requested_by, requested_by_issuer, status
    INTO requested_actor, requested_issuer, command_status
    FROM margin_review_command
   WHERE id = NEW.command_id
   FOR SHARE;

  IF command_status <> 'PENDING' THEN
    RAISE EXCEPTION 'approval is allowed only while command is PENDING';
  END IF;
  IF (NEW.approver_issuer, NEW.approver)
      = (requested_issuer, requested_actor) THEN
    RAISE EXCEPTION 'requester cannot approve own command';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_review_approval_validate
BEFORE INSERT ON margin_review_command_approval
FOR EACH ROW EXECUTE FUNCTION validate_margin_review_approval();
CREATE TRIGGER trg_margin_review_approval_immutable
BEFORE UPDATE OR DELETE ON margin_review_command_approval
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

CREATE FUNCTION validate_margin_review_result()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  command_row margin_review_command%ROWTYPE;
  actual_uuid uuid;
  actual_uuid_2 uuid;
  actual_bigint bigint;
  actual_source varchar(40);
  actual_ref varchar(200);
BEGIN
  SELECT *
    INTO command_row
    FROM margin_review_command
   WHERE id = NEW.command_id
   FOR SHARE;

  IF command_row.status <> 'RUNNING' THEN
    RAISE EXCEPTION 'result can be inserted only for RUNNING command';
  END IF;

  IF NEW.complex_revision_id IS NOT NULL THEN
    SELECT complex_id INTO actual_uuid
      FROM housing_complex_revision WHERE id = NEW.complex_revision_id;
    IF command_row.command_type <> 'COMPLEX_IDENTITY_REVIEW'
       OR actual_uuid <> command_row.target_complex_id THEN
      RAISE EXCEPTION 'complex revision result target mismatch';
    END IF;
  ELSIF NEW.project_revision_id IS NOT NULL THEN
    SELECT project_id INTO actual_uuid
      FROM housing_project_revision WHERE id = NEW.project_revision_id;
    IF command_row.command_type <> 'PROJECT_IDENTITY_REVIEW'
       OR actual_uuid <> command_row.target_project_id THEN
      RAISE EXCEPTION 'project revision result target mismatch';
    END IF;
  ELSIF NEW.complex_source_alias_revision_id IS NOT NULL THEN
    SELECT complex_id, source_code, source_complex_key
      INTO actual_uuid, actual_source, actual_ref
      FROM housing_complex_source_alias_revision
     WHERE id = NEW.complex_source_alias_revision_id;
    IF command_row.command_type <> 'COMPLEX_SOURCE_ALIAS_REVIEW'
       OR actual_uuid <> command_row.target_complex_id
       OR actual_source <> command_row.target_source_code
       OR actual_ref <> command_row.target_source_ref_id THEN
      RAISE EXCEPTION 'complex alias result target mismatch';
    END IF;
  ELSIF NEW.project_source_alias_revision_id IS NOT NULL THEN
    SELECT project_id, source_code, source_ref_id
      INTO actual_uuid, actual_source, actual_ref
      FROM housing_project_source_alias_revision
     WHERE id = NEW.project_source_alias_revision_id;
    IF command_row.command_type <> 'PROJECT_SOURCE_ALIAS_REVIEW'
       OR actual_uuid <> command_row.target_project_id
       OR actual_source <> command_row.target_source_code
       OR actual_ref <> command_row.target_source_ref_id THEN
      RAISE EXCEPTION 'project alias result target mismatch';
    END IF;
  ELSIF NEW.project_complex_crosswalk_revision_id IS NOT NULL THEN
    SELECT project_id, complex_id INTO actual_uuid, actual_uuid_2
      FROM housing_project_complex_crosswalk_revision
     WHERE id = NEW.project_complex_crosswalk_revision_id;
    IF command_row.command_type <> 'PROJECT_COMPLEX_CROSSWALK_REVIEW'
       OR actual_uuid <> command_row.target_project_id
       OR actual_uuid_2 <> command_row.target_complex_id THEN
      RAISE EXCEPTION 'crosswalk result target mismatch';
    END IF;
  ELSIF NEW.announcement_classification_revision_id IS NOT NULL THEN
    SELECT announcement_id INTO actual_bigint
      FROM housing_announcement_classification_revision
     WHERE id = NEW.announcement_classification_revision_id;
    IF command_row.command_type <> 'ANNOUNCEMENT_CLASSIFICATION_REVIEW'
       OR actual_bigint <> command_row.target_announcement_id THEN
      RAISE EXCEPTION 'classification result target mismatch';
    END IF;
  ELSIF NEW.unit_price_tier_revision_id IS NOT NULL THEN
    IF command_row.command_type <> 'PRICE_TIER_REVIEW' THEN
      RAISE EXCEPTION 'price tier result type mismatch';
    END IF;
  ELSIF NEW.unit_cost_coverage_revision_id IS NOT NULL THEN
    IF command_row.command_type <> 'PRICE_TIER_REVIEW'
       OR NOT EXISTS (
         SELECT 1
           FROM announcement_unit_cost_coverage_revision r
          WHERE r.id = NEW.unit_cost_coverage_revision_id
            AND r.announcement_id = command_row.target_announcement_id
            AND r.announcement_unit_id = command_row.target_announcement_unit_id
       ) THEN
      RAISE EXCEPTION 'cost coverage result target mismatch';
    END IF;
  ELSIF NEW.artifact_retention_event_id IS NOT NULL THEN
    IF command_row.command_type <> 'ARTIFACT_RETENTION_REVIEW'
       OR NOT EXISTS (
         SELECT 1
           FROM margin_source_artifact_retention_event e
          WHERE e.id = NEW.artifact_retention_event_id
            AND e.source_artifact_id = command_row.target_source_artifact_id
            AND e.review_command_id = command_row.id
       ) THEN
      RAISE EXCEPTION 'artifact retention result target mismatch';
    END IF;
  END IF;

  IF NEW.unit_price_tier_revision_id IS NOT NULL
     AND NOT EXISTS (
       SELECT 1
         FROM announcement_unit_price_tier_revision r
        WHERE r.id = NEW.unit_price_tier_revision_id
          AND r.announcement_id = command_row.target_announcement_id
          AND r.announcement_unit_id = command_row.target_announcement_unit_id
     ) THEN
    RAISE EXCEPTION 'price tier result target mismatch';
  END IF;

  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_review_result_validate
BEFORE INSERT ON margin_review_command_result
FOR EACH ROW EXECUTE FUNCTION validate_margin_review_result();
CREATE TRIGGER trg_margin_review_result_immutable
BEFORE UPDATE OR DELETE ON margin_review_command_result
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

CREATE FUNCTION validate_margin_review_command_transition()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  approval_count integer;
  rejection_count integer;
  result_count integer;
  secondary_count integer;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDING' THEN
      RAISE EXCEPTION 'new review command must be PENDING';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status = NEW.status THEN
    IF OLD.status <> 'RUNNING'
       OR OLD.lease_expires_at > now()
       OR NEW.claim_token IS NOT DISTINCT FROM OLD.claim_token THEN
      RAISE EXCEPTION 'only an expired RUNNING lease may be reclaimed';
    END IF;
  ELSIF NOT (
    (OLD.status = 'PENDING' AND NEW.status IN ('RUNNING', 'FAILED'))
    OR (OLD.status = 'RUNNING' AND NEW.status IN ('DONE', 'FAILED'))
  ) THEN
    RAISE EXCEPTION 'invalid review command transition: % -> %',
      OLD.status, NEW.status;
  END IF;

  IF NEW.status = 'RUNNING'
     AND NEW.command_type IN (
       'ARTIFACT_RETENTION_REVIEW', 'MODEL_APPROVE',
       'GLOBAL_PUBLICATION_ENABLE'
     ) THEN
    SELECT count(*) FILTER (WHERE decision = 'APPROVED'),
           count(*) FILTER (WHERE decision = 'REJECTED')
      INTO approval_count, rejection_count
      FROM margin_review_command_approval
     WHERE command_id = NEW.id;
    IF approval_count < 1 OR rejection_count > 0 THEN
      RAISE EXCEPTION 'high-risk review command requires one independent approval';
    END IF;
  END IF;

  IF NEW.status = 'DONE' THEN
    SELECT count(*) INTO result_count
      FROM margin_review_command_result
     WHERE command_id = NEW.id;

    IF NEW.command_type = 'PRICE_TIER_REVIEW' THEN
      SELECT count(*) INTO secondary_count
        FROM margin_review_command_result
       WHERE command_id = NEW.id
         AND unit_cost_coverage_revision_id IS NOT NULL;
      IF secondary_count <> 1 OR result_count < 1 THEN
        RAISE EXCEPTION 'PRICE_TIER_REVIEW requires one cost coverage result';
      END IF;
    ELSIF NEW.command_type IN (
      'COMPLEX_IDENTITY_REVIEW', 'PROJECT_IDENTITY_REVIEW',
      'COMPLEX_SOURCE_ALIAS_REVIEW', 'PROJECT_SOURCE_ALIAS_REVIEW',
      'PROJECT_COMPLEX_CROSSWALK_REVIEW',
      'ANNOUNCEMENT_CLASSIFICATION_REVIEW', 'ARTIFACT_RETENTION_REVIEW'
    ) THEN
      IF result_count <> 1 THEN
        RAISE EXCEPTION '% requires exactly one result', NEW.command_type;
      END IF;
    ELSE
      RAISE EXCEPTION '% completion is unavailable before Phase 2',
        NEW.command_type;
    END IF;
  END IF;

  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_review_command_transition
BEFORE INSERT OR UPDATE ON margin_review_command
FOR EACH ROW EXECUTE FUNCTION validate_margin_review_command_transition();

CREATE FUNCTION validate_retention_review_command()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  IF NEW.review_command_id IS NOT NULL
     AND NOT EXISTS (
       SELECT 1
         FROM margin_review_command c
        WHERE c.id = NEW.review_command_id
          AND c.status = 'RUNNING'
          AND c.command_type = 'ARTIFACT_RETENTION_REVIEW'
          AND c.target_source_artifact_id = NEW.source_artifact_id
     ) THEN
    RAISE EXCEPTION 'artifact retention review command mismatch';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_retention_review_command
BEFORE INSERT ON margin_source_artifact_retention_event
FOR EACH ROW EXECUTE FUNCTION validate_retention_review_command();

COMMENT ON TABLE margin_review_command IS
  'API는 인증된 PENDING command만 INSERT하고 Collector가 claim/result/terminal 상태를 기록';
COMMENT ON TABLE margin_review_command_approval IS
  '고위험 command의 요청자와 다른 JWT principal 승인 기록';
