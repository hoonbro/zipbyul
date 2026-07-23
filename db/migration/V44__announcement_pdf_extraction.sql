-- 안전마진 Phase 1 DATA-02: 모집공고 PDF 원문과 추출 결과의 연결.

INSERT INTO source_registry
    (source_code, name, grade, collect_type, license, base_url)
VALUES
  ('ANNOUNCEMENT_PDF_PIPELINE', '모집공고 PDF 격리 수집', 'B', 'CRAWL',
   '첨부별 이용조건 검토 필요', NULL)
ON CONFLICT (source_code) DO NOTHING;

CREATE TABLE announcement_source_artifact (
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  source_artifact_id bigint NOT NULL REFERENCES margin_source_artifact(id),
  attachment_id bigint REFERENCES announcement_attachment(id),
  source_url varchar(1000) NOT NULL
    CHECK (source_url !~* '(servicekey|api[_-]?key|token)='),
  linked_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (announcement_id, source_artifact_id),
  UNIQUE (source_artifact_id)
);

CREATE INDEX idx_announcement_source_artifact_announcement
  ON announcement_source_artifact(announcement_id, linked_at DESC);

CREATE TABLE announcement_pdf_extraction_revision (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  source_artifact_id bigint NOT NULL REFERENCES margin_source_artifact(id),
  extractor_version varchar(80) NOT NULL,
  extraction_status varchar(20) NOT NULL
    CHECK (extraction_status IN ('EXTRACTED', 'PARTIAL', 'FAILED')),
  extracted_payload jsonb NOT NULL DEFAULT '{}'::jsonb,
  error_code varchar(80),
  known_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (source_artifact_id, extractor_version),
  FOREIGN KEY (announcement_id, source_artifact_id)
    REFERENCES announcement_source_artifact(announcement_id, source_artifact_id),
  CHECK (
    (extraction_status = 'FAILED' AND error_code IS NOT NULL)
    OR (extraction_status <> 'FAILED' AND error_code IS NULL)
  )
);

CREATE INDEX idx_announcement_pdf_extraction_known
  ON announcement_pdf_extraction_revision(
    announcement_id, known_at DESC, id DESC
  );

CREATE TRIGGER trg_announcement_source_artifact_immutable
BEFORE UPDATE OR DELETE ON announcement_source_artifact
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

CREATE TRIGGER trg_announcement_pdf_extraction_immutable
BEFORE UPDATE OR DELETE ON announcement_pdf_extraction_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

COMMENT ON TABLE announcement_source_artifact IS
  '공고와 immutable PDF artifact의 append-only 연결. URL에는 credential을 저장하지 않는다.';
COMMENT ON TABLE announcement_pdf_extraction_revision IS
  'PDF 추출기 버전별 결과. 자동 결과는 후보이며 review 전 VERIFIED 근거가 아니다.';
