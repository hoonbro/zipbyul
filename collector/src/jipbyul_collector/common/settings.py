import os
from pathlib import Path

from dotenv import load_dotenv

load_dotenv(Path(__file__).parents[4] / ".env")

SERVICE_KEY = os.environ["DATA_GO_KR_SERVICE_KEY"]
ECOS_KEY    = os.environ["ECOS_API_KEY"]
RONE_KEY    = os.getenv("RONE_API_KEY", "")
JUSO_SEARCH_KEY = os.getenv("JUSO_SEARCH_API_KEY", "")
JUSO_COORD_KEY = os.getenv("JUSO_COORD_API_KEY", "")
JUSO_COORD_BATCH_SIZE = max(int(os.getenv("JUSO_COORD_BATCH_SIZE", "1000")), 1)

ANNOUNCEMENT_PDF_ENABLED = os.getenv("ANNOUNCEMENT_PDF_ENABLED", "false").lower() == "true"
ANNOUNCEMENT_PDF_BATCH_SIZE = max(int(os.getenv("ANNOUNCEMENT_PDF_BATCH_SIZE", "20")), 1)
ANNOUNCEMENT_PDF_MAX_BYTES = max(int(os.getenv("ANNOUNCEMENT_PDF_MAX_BYTES", "20971520")), 1)

SAFETY_MARGIN_SHADOW_ENABLED = (
    os.getenv("SAFETY_MARGIN_SHADOW_ENABLED", "false").lower() == "true"
)
SAFETY_MARGIN_SHADOW_BATCH_SIZE = max(
    int(os.getenv("SAFETY_MARGIN_SHADOW_BATCH_SIZE", "20")), 1
)
# review command 적용은 한 건에 수십 ms라 tick마다 큐를 비운다. 상한은 한 tick이
# 스케줄러를 오래 붙잡지 않게 두는 안전장치다.
MARGIN_REVIEW_DRAIN_BATCH = max(int(os.getenv("MARGIN_REVIEW_DRAIN_BATCH", "500")), 1)

DB_HOST     = os.getenv("POSTGRES_HOST", "localhost")
DB_PORT     = int(os.getenv("POSTGRES_PORT", "5432"))
DB_NAME     = os.environ["POSTGRES_DB"]
DB_USER     = os.environ["POSTGRES_USER"]
DB_PASSWORD = os.environ["POSTGRES_PASSWORD"]

DSN = (
    f"host={DB_HOST} port={DB_PORT} dbname={DB_NAME} "
    f"user={DB_USER} password={DB_PASSWORD}"
)
