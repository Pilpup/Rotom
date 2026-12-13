# Pytest Fixtures

import os

import pytest

# DB Override — must precede app.config import so settings reads the test SQLite URL
os.environ.setdefault("DATABASE_URL", "sqlite+aiosqlite:///ble_attendance.db")

from app.config import settings


# SMTP Guard — prevents real email delivery during test runs
@pytest.fixture(autouse=True)
def disable_smtp_in_tests():
    orig_host = settings.SMTP_HOST
    settings.SMTP_HOST = ""
    yield
    settings.SMTP_HOST = orig_host


# Limiter Reset — clears shared in-memory limiters between tests to avoid cross-test 429s
@pytest.fixture(autouse=True)
def reset_in_memory_limiters():
    from app.services import rate_limiter

    def _clear_all():
        for name in dir(rate_limiter):
            obj = getattr(rate_limiter, name)
            if isinstance(obj, rate_limiter.SlidingWindowRateLimiter):
                obj._events.clear()

    _clear_all()
    yield
    _clear_all()
