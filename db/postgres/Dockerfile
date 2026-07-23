FROM postgres:16.14-trixie

ARG POSTGIS_PACKAGE_VERSION=3.6.4+dfsg-2.pgdg13+1

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        "postgresql-16-postgis-3=${POSTGIS_PACKAGE_VERSION}" \
        "postgresql-16-postgis-3-scripts=${POSTGIS_PACKAGE_VERSION}" \
    && rm -rf /var/lib/apt/lists/*
