-- announcement_site.site_kind는 이제 프로그램 유형이 아니라 사이트별 데이터로 판정한 결과다.
-- contracts/openapi.yaml AnnouncementSite.siteKind, contracts/enums.yaml site_kind와 값 집합을 일치시킨다.

ALTER TABLE announcement_site
  ADD CONSTRAINT chk_announcement_site_site_kind
  CHECK (site_kind IN ('COMPLEX', 'PROPERTY'));
