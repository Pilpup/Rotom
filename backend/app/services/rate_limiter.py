# Rate Limiter

from __future__ import annotations

import time


# Sliding Window
class SlidingWindowRateLimiter:
    # Limiter Init
    def __init__(self, max_events: int, window_seconds: float):
        self._max_events = max_events
        self._window = window_seconds
        self._events: dict[str, list[float]] = {}

    # Budget Check
    async def check(self, bucket: str) -> bool:
        now = time.monotonic()
        stamps = [t for t in self._events.get(bucket, []) if (now - t) < self._window]
        if len(stamps) >= self._max_events:
            self._events[bucket] = stamps
            return False
        stamps.append(now)
        self._events[bucket] = stamps

        # Bucket Pruning — caps in-memory map growth in single-worker state
        if len(self._events) > 1000:
            stale = [
                k for k, v in self._events.items()
                if not v or (now - v[-1]) >= self._window
            ]
            for k in stale:
                self._events.pop(k, None)
        return True


# Submit Limiter
class SubmitRateLimiter(SlidingWindowRateLimiter):
    # Limiter Init
    def __init__(self, max_events: int = 20, window_seconds: float = 300.0):
        super().__init__(max_events=max_events, window_seconds=window_seconds)

    # Session Check
    async def check(self, session_id: str, identity: str) -> bool:
        return await super().check(f"{session_id}:{identity}")


# Attendance Limiters
join_rate_limiter = SlidingWindowRateLimiter(max_events=10, window_seconds=300.0)
submit_rate_limiter = SubmitRateLimiter()

# Login Limiters
login_email_limiter = SlidingWindowRateLimiter(max_events=10, window_seconds=300.0)
login_ip_limiter = SlidingWindowRateLimiter(max_events=150, window_seconds=300.0)

# OTP Limiters
otp_resend_email_limiter = SlidingWindowRateLimiter(max_events=3, window_seconds=1800.0)
otp_resend_ip_limiter = SlidingWindowRateLimiter(max_events=60, window_seconds=1800.0)

# Registration Limiters
register_email_limiter = SlidingWindowRateLimiter(max_events=10, window_seconds=1800.0)
register_ip_limiter = SlidingWindowRateLimiter(max_events=500, window_seconds=86400.0)

# Media Limiters
face_lab_limiter = SlidingWindowRateLimiter(max_events=10, window_seconds=60.0)
profile_photo_limiter = SlidingWindowRateLimiter(max_events=40, window_seconds=3600.0)
