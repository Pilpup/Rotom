# Email Service

import asyncio
import logging
import secrets
import smtplib
import weakref
from email.mime.text import MIMEText

import httpx

from app.config import settings
from app.core.security import is_test_environment

logger = logging.getLogger("uvicorn.error")

_email_clients_by_loop: weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, httpx.AsyncClient] = weakref.WeakKeyDictionary()


# Email Client — cached per event loop to avoid cross-loop socket reuse
def _get_email_client() -> httpx.AsyncClient:
    loop = asyncio.get_running_loop()
    client = _email_clients_by_loop.get(loop)
    if client is None or client.is_closed:
        client = httpx.AsyncClient(timeout=10.0)
        _email_clients_by_loop[loop] = client
    return client


# OTP Generator
def generate_otp() -> str:
    return f"{secrets.randbelow(900000) + 100000}"


# Brevo Transport
async def _send_brevo_email_async(to_email: str, subject: str, text_content: str) -> bool:
    if not settings.BREVO_API_KEY:
        return False

    url = "https://api.brevo.com/v3/smtp/email"
    headers = {
        "api-key": settings.BREVO_API_KEY.strip(),
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": "CollegeHub/1.0",
    }
    payload = {
        "sender": {"name": settings.SMTP_FROM_NAME, "email": settings.SMTP_FROM_EMAIL},
        "to": [{"email": to_email.strip()}],
        "subject": subject,
        "textContent": text_content,
    }
    try:
        client = _get_email_client()
        resp = await client.post(url, headers=headers, json=payload)
        if resp.status_code in (200, 201, 202):
            logger.info(f"Dispatched OTP email via Brevo to {to_email}")
            return True
        logger.error(f"Failed to send email via Brevo ({resp.status_code}): {resp.text}")
        return False
    except Exception as e:
        logger.error(f"Brevo API request failed: {e}")
        return False


# SMTP Transport
def _send_smtp_email_sync(to_email: str, subject: str, text_content: str) -> bool:
    if not settings.SMTP_HOST:
        return False

    msg = MIMEText(text_content, "plain")
    msg["Subject"] = subject
    msg["From"] = f"{settings.SMTP_FROM_NAME} <{settings.SMTP_FROM_EMAIL}>"
    msg["To"] = to_email

    try:
        server_cls = smtplib.SMTP_SSL if settings.SMTP_PORT == 465 else smtplib.SMTP
        with server_cls(settings.SMTP_HOST, settings.SMTP_PORT, timeout=10) as server:
            if settings.SMTP_PORT != 465:
                server.starttls()
            if settings.SMTP_USER and settings.SMTP_PASSWORD:
                server.login(settings.SMTP_USER, settings.SMTP_PASSWORD)
            server.sendmail(settings.SMTP_FROM_EMAIL, [to_email], msg.as_string())
        return True
    except Exception as e:
        logger.error(f"Failed to send email via SMTP to {to_email}: {e}")
        return False


# OTP Sender
async def send_otp_email(to_email: str, otp_code: str, purpose: str = "LOGIN") -> bool:
    subject = f"{otp_code} is your verification code"
    text_content = f"Your verification code is: {otp_code}\n\nThis code will expire in {settings.OTP_EXPIRE_MINUTES} minutes."

    # Dispatch Log — never log the OTP value itself
    logger.info(f"[OTP DISPATCH] To: {to_email} | Purpose: {purpose}")

    # Brevo Primary
    if settings.BREVO_API_KEY:
        if await _send_brevo_email_async(to_email, subject, text_content):
            return True

    # SMTP Fallback
    if settings.SMTP_HOST:
        if settings.BREVO_API_KEY:
            logger.info(f"[OTP DISPATCH] Brevo failed — trying SMTP fallback for {to_email}")
        else:
            logger.info(f"[OTP DISPATCH] Sending via SMTP to {to_email}")
        return await asyncio.to_thread(_send_smtp_email_sync, to_email, subject, text_content)

    # Test Bypass — skips real network delivery in test environments
    if is_test_environment():
        return True

    logger.warning("No email provider configured (BREVO_API_KEY or SMTP_HOST required)")
    return False


# Background Dispatch
async def dispatch_otp_email(to_email: str, otp_code: str, purpose: str = "LOGIN") -> None:
    sent = await send_otp_email(to_email, otp_code, purpose=purpose)
    if not sent:
        logger.error(
            f"[OTP DISPATCH FAILED] No provider configured or delivery failed — "
            f"{to_email} did not receive the verification code (purpose={purpose})"
        )
