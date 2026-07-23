-- DATA-02 local-capacity policy: PDF bytes are never persisted.
-- Keep only reproducibility metadata and conservative extraction candidates.

ALTER TABLE announcement_pdf_extraction_revision
  ADD COLUMN content_hash char(64),
  ADD COLUMN byte_size bigint,
  ADD COLUMN media_type varchar(120),
  ADD COLUMN source_url varchar(1000);

UPDATE announcement_pdf_extraction_revision extraction
   SET content_hash = artifact.content_hash,
       byte_size = artifact.byte_size,
       media_type = artifact.media_type,
       source_url = linked.source_url
  FROM margin_source_artifact artifact,
       announcement_source_artifact linked
 WHERE extraction.source_artifact_id = artifact.id
   AND linked.source_artifact_id = artifact.id;

ALTER TABLE announcement_pdf_extraction_revision
  ALTER COLUMN source_artifact_id DROP NOT NULL,
  ALTER COLUMN content_hash SET NOT NULL,
  ALTER COLUMN byte_size SET NOT NULL,
  ALTER COLUMN media_type SET NOT NULL,
  ALTER COLUMN source_url SET NOT NULL,
  ADD CONSTRAINT chk_announcement_pdf_content_hash
    CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  ADD CONSTRAINT chk_announcement_pdf_byte_size
    CHECK (byte_size >= 0),
  ADD CONSTRAINT chk_announcement_pdf_source_url_secret
    CHECK (source_url !~* '(servicekey|api[_-]?key|token)=');

CREATE UNIQUE INDEX uq_announcement_pdf_transient_extraction
  ON announcement_pdf_extraction_revision(
    announcement_id, content_hash, extractor_version
  );

CREATE INDEX idx_announcement_pdf_transient_source
  ON announcement_pdf_extraction_revision(
    announcement_id, source_url, extractor_version
  );

COMMENT ON COLUMN announcement_pdf_extraction_revision.source_artifact_id IS
  '장기 원문 보관이 승인된 경우에만 사용. transient extraction은 NULL.';
COMMENT ON COLUMN announcement_pdf_extraction_revision.content_hash IS
  '메모리에서 계산한 원문 SHA-256. PDF bytes는 저장하지 않는다.';
