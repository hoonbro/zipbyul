-- 배포 이미지를 PostgreSQL 16.14/Trixie + PostGIS 3.6.4로 고정한 뒤
-- 기존 DB의 PostGIS SQL 객체를 이미지가 제공하는 최신 설치 버전으로 맞춘다.
-- 같은 버전의 fresh/test DB에서는 안전한 no-op이다.
ALTER EXTENSION postgis UPDATE;
