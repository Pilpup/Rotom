# App Config

import secrets
from typing import Optional

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


# Settings
class Settings(BaseSettings):
    DATABASE_URL: str = "postgresql+asyncpg://postgres:postgres@localhost:5432/ble_attendance"
    APP_ENV: str = "development"
    API_V1_STR: str = "/api/v1"

    # Security
    JWT_SECRET_KEY: str = Field(default_factory=lambda: secrets.token_urlsafe(48))
    JWT_ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60 * 24
    FACULTY_SIGNUP_SECRET: str = Field(default_factory=lambda: secrets.token_urlsafe(24))
    ADMIN_API_KEY: str = ""

    # Email OTP
    BREVO_API_KEY: str = ""
    SMTP_HOST: str = ""
    SMTP_PORT: int = 587
    SMTP_USER: str = ""
    SMTP_PASSWORD: str = ""
    SMTP_FROM_EMAIL: str = "noreply@college.edu"
    SMTP_FROM_NAME: str = "Rotom"
    OTP_EXPIRE_MINUTES: int = 5
    OTP_CLEANUP_INTERVAL_SECONDS: int = 300

    # Book Metadata
    GOOGLE_BOOKS_API_KEY: str = ""
    ISBNDB_API_KEY: str = ""

    # Graph Engine
    GRAPH_ENGINE_VERSION: str = "4.2"

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")


# Settings Instance
settings = Settings()

# Production Rules — default and placeholder secrets rejected when APP_ENV is production
INSECURE_DEFAULT_SECRETS = {
    "JWT_SECRET_KEY": "7f9d8a4b2c1e6f0a3e5b7c9d1a3f5b7c9e1d3a5b7c9f1a3e5b7c9d1a3f5b7c9e",
    "FACULTY_SIGNUP_SECRET": "fff791e68ec68434901e256c293f0724",
}

SECRET_PLACEHOLDER_TOKENS = (
    "change_this",
    "changeme",
    "replace_me",
    "super-secure",
    "college_faculty_passcode",
    "ble-mesh-attendance-secret-key",
)

MIN_SECRET_LENGTH = 32


# Placeholder Check
def _placeholder_token_in(value: str) -> Optional[str]:
    lowered = (value or "").lower()
    for token in SECRET_PLACEHOLDER_TOKENS:
        if token in lowered:
            return token
    return None


# Secret Check
def insecure_secret_reason(name: str, value: str) -> Optional[str]:
    value = (value or "").strip()
    if not value:
        return f"{name} is empty"
    if value == INSECURE_DEFAULT_SECRETS.get(name):
        return f"{name} still uses the default committed in the repository"
    if len(value) < MIN_SECRET_LENGTH:
        return f"{name} is too short ({len(value)} chars < {MIN_SECRET_LENGTH})"
    if (token := _placeholder_token_in(value)) is not None:
        return f"{name} contains placeholder marker '{token}'"
    return None


# Database Check
def database_url_reason() -> Optional[str]:
    url = (getattr(settings, "DATABASE_URL", "") or "").strip()
    if not url:
        return "DATABASE_URL is empty"
    if (token := _placeholder_token_in(url)) is not None:
        return (
            "DATABASE_URL contains placeholder marker "
            f"'{token}' — the compose default database password must be replaced"
        )
    return None


# Production Guard — aborts startup if production uses default or placeholder secrets
def validate_production_secrets() -> None:
    if settings.APP_ENV != "production":
        return
    offenders = [
        reason
        for name in INSECURE_DEFAULT_SECRETS
        if (reason := insecure_secret_reason(name, getattr(settings, name, "")))
    ]
    if (db_reason := database_url_reason()) is not None:
        offenders.append(db_reason)
    if offenders:
        raise RuntimeError(
            "Refusing to start: APP_ENV is production but insecure secrets are "
            "configured — " + "; ".join(offenders) + ". Generate fresh values "
            "(python3 -c \"import secrets; print(secrets.token_urlsafe(48))\") "
            "and set them via environment variables before deploying."
        )
