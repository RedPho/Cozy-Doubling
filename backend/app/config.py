import os
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent


def _load_env_file(path: Path) -> None:
    """Loads KEY=VALUE lines from backend/.env for local runs.

    Real environment variables win, and empty values are skipped so the built-in defaults apply.
    """
    if os.getenv("TESTING") or not path.is_file():
        return
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        if value:
            os.environ.setdefault(key.strip(), value)


_load_env_file(BASE_DIR / ".env")


def _path_env(name: str) -> str:
    """A file path from the environment; relative paths are relative to backend/."""
    value = os.getenv(name, "").strip()
    if value and not Path(value).is_absolute():
        value = str((BASE_DIR / value).resolve())
    return value


_DEV_SECRET_KEY = "cozy-doubling-super-secret-key-change-in-production-2026"
_DEV_WEBHOOK_AUTH = "cozy_rc_secret_key"


def _csv_env(name: str) -> list[str]:
    return [part.strip() for part in os.getenv(name, "").split(",") if part.strip()]


class Settings:
    # "development" (default, local + E2E) or "production".
    # Production disables every developer shortcut (mock Google tokens, client-asserted
    # supporter status) and refuses to boot with the built-in development secrets.
    ENVIRONMENT: str = os.getenv("ENVIRONMENT", "development").strip().lower()

    DATABASE_URL: str = os.getenv(
        "DATABASE_URL",
        f"sqlite:///{(BASE_DIR / 'cozy_doubling.db').resolve().as_posix()}"
    )
    SECRET_KEY: str = os.getenv("SECRET_KEY", _DEV_SECRET_KEY)
    ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60 * 24 * 30  # 30 days
    REVENUECAT_WEBHOOK_AUTH: str = os.getenv("REVENUECAT_WEBHOOK_AUTH", _DEV_WEBHOOK_AUTH)
    # Secret RevenueCat REST API key (sk_...) used to verify entitlements server-side on "Restore".
    REVENUECAT_SECRET_KEY: str = os.getenv("REVENUECAT_SECRET_KEY", "")
    ROOM_CAPACITY_LIMIT: int = int(os.getenv("ROOM_CAPACITY_LIMIT", "50"))
    SUPPORTER_ENTITLEMENT_ID: str = "Cozy Doubling Supporter Pass"
    MAX_SESSION_DURATION_MINUTES: int = int(os.getenv("MAX_SESSION_DURATION_MINUTES", "720"))
    DISCONNECT_GRACE_MINUTES: int = int(os.getenv("DISCONNECT_GRACE_MINUTES", "10"))
    ABANDON_TIMEOUT_MINUTES: int = int(os.getenv("ABANDON_TIMEOUT_MINUTES", "30"))
    # Upper bound of completed tasks that earn leaves in a single session (anti leaf-farming).
    MAX_REWARDED_TASKS_PER_SESSION: int = int(os.getenv("MAX_REWARDED_TASKS_PER_SESSION", "20"))

    # OAuth client IDs whose Google ID tokens are accepted (the Android app's *web* client ID).
    GOOGLE_CLIENT_IDS: list[str] = _csv_env("GOOGLE_CLIENT_IDS")
    # Path to a Firebase service-account JSON. When unset, push notifications are only logged.
    FIREBASE_CREDENTIALS_FILE: str = _path_env("FIREBASE_CREDENTIALS_FILE")
    # Alternative for hosts without file uploads: the service-account JSON itself. Wins over the file.
    FIREBASE_CREDENTIALS_JSON: str = os.getenv("FIREBASE_CREDENTIALS_JSON", "")

    MIN_PASSWORD_LENGTH: int = 8

    # Café hours: fixed daily times (UTC, "HH:MM", comma separated) when everyone is invited into
    # the room together. The room itself never closes; these only drive the countdown and pushes.
    CAFE_HOURS_UTC: str = os.getenv("CAFE_HOURS_UTC", "18:00")
    CAFE_HOUR_MINUTES: int = int(os.getenv("CAFE_HOUR_MINUTES", "60"))
    # The heads-up push goes out this many minutes before a café hour opens.
    CAFE_HEADS_UP_MINUTES: int = int(os.getenv("CAFE_HEADS_UP_MINUTES", "15"))
    # The Long Table rewards ([CAFE-06], [CAFE-07]). Focus minutes inside a café hour earn this many
    # Leaves instead of 1; task Leaves are unchanged.
    CAFE_LEAF_MULTIPLIER: int = int(os.getenv("CAFE_LEAF_MULTIPLIER", "3"))
    # Verified focus minutes inside one café hour that earn that hour's stamp (one per hour at most).
    CAFE_STAMP_MINUTES: int = int(os.getenv("CAFE_STAMP_MINUTES", "15"))
    # Stamps per loyalty card. The first full card unlocks The Long Table theme, later ones give Leaves.
    CAFE_STAMPS_PER_CARD: int = int(os.getenv("CAFE_STAMPS_PER_CARD", "10"))
    CAFE_CARD_LEAVES: int = int(os.getenv("CAFE_CARD_LEAVES", "500"))

    @property
    def is_production(self) -> bool:
        return self.ENVIRONMENT == "production"

    @property
    def allow_mock_google_tokens(self) -> bool:
        return not self.is_production

    @property
    def allow_client_supporter_sync(self) -> bool:
        """Dev/E2E only: lets the fake billing client assert supporter status directly."""
        return not self.is_production

    def validate(self) -> list[str]:
        """Returns configuration problems that must block a production boot."""
        problems: list[str] = []
        if not self.is_production:
            return problems
        if self.SECRET_KEY == _DEV_SECRET_KEY or len(self.SECRET_KEY) < 32:
            problems.append("SECRET_KEY must be set to a random value of at least 32 characters.")
        if self.REVENUECAT_WEBHOOK_AUTH == _DEV_WEBHOOK_AUTH:
            problems.append("REVENUECAT_WEBHOOK_AUTH must be set to the secret configured in RevenueCat.")
        if not self.GOOGLE_CLIENT_IDS:
            problems.append("GOOGLE_CLIENT_IDS must list the Google OAuth web client ID(s).")
        if self.DATABASE_URL.startswith("sqlite"):
            problems.append("DATABASE_URL must point to a managed database (not SQLite) in production.")
        return problems


settings = Settings()
