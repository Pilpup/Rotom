from __future__ import annotations

import hashlib
import re
from typing import Optional

_NON_ALNUM_RE = re.compile(r"[^a-z0-9]")

# Canonicalizes department aliases shared across attendance filters and leave queues.
_DEPT_ALIASES: dict[str, str] = {
    "cs": "cse",
    "cse": "cse",
    "computerscience": "cse",
    "computerscienceengineering": "cse",
    "computerscienceandengineering": "cse",
    "btechcse": "cse",
    "btechcomputerscience": "cse",
    "me": "me",
    "mechanical": "me",
    "mechanicalengineering": "me",
    "btechme": "me",
    "it": "it",
    "informationtechnology": "it",
    "btechit": "it",
    "btechinformationtechnology": "it",
    "ece": "ece",
    "electronicsandcommunication": "ece",
    "electronicscommunication": "ece",
    "electronicsandcommunicationengineering": "ece",
    "btechece": "ece",
    "ce": "ce",
    "civil": "ce",
    "civilengineering": "ce",
    "btechce": "ce",
    "ee": "ee",
    "electrical": "ee",
    "electricalengineering": "ee",
    "btechee": "ee",
    "eee": "eee",
    "electricalandelectronics": "eee",
    "electricalandelectronicsengineering": "eee",
    "bca": "bca",
    "computerapplications": "bca",
    "mca": "mca",
}

_DEPARTMENT_ALIAS_GROUPS: tuple[frozenset[str], ...] = (
    frozenset({
        "CSE",
        "CS",
        "C.S.E.",
        "C.S.E",
        "C.S.",
        "COMPUTER SCIENCE",
        "COMPUTER SCIENCE & ENGINEERING",
        "COMPUTER SCIENCE AND ENGINEERING",
        "B-TECH CSE",
        "B.TECH CSE",
        "B-TECH COMPUTER SCIENCE",
        "B.TECH COMPUTER SCIENCE",
    }),
    frozenset({
        "IT",
        "I.T.",
        "I.T",
        "INFORMATION TECHNOLOGY",
        "B-TECH IT",
        "B.TECH IT",
        "B-TECH INFORMATION TECHNOLOGY",
    }),
    frozenset({
        "ECE",
        "E.C.E.",
        "E.C.E",
        "ELECTRONICS & COMMUNICATION",
        "ELECTRONICS AND COMMUNICATION",
        "ELECTRONICS & COMMUNICATION ENGINEERING",
        "ELECTRONICS AND COMMUNICATION ENGINEERING",
        "B-TECH ECE",
        "B.TECH ECE",
    }),
    frozenset({
        "ME",
        "M.E.",
        "M.E",
        "MECHANICAL",
        "MECHANICAL ENGINEERING",
        "B-TECH ME",
        "B.TECH ME",
    }),
    frozenset({
        "CE",
        "C.E.",
        "C.E",
        "CIVIL",
        "CIVIL ENGINEERING",
        "B-TECH CE",
        "B.TECH CE",
    }),
    frozenset({
        "EE",
        "E.E.",
        "E.E",
        "ELECTRICAL",
        "ELECTRICAL ENGINEERING",
        "B-TECH EE",
        "B.TECH EE",
    }),
    frozenset({
        "EEE",
        "E.E.E.",
        "E.E.E",
        "ELECTRICAL & ELECTRONICS",
        "ELECTRICAL AND ELECTRONICS",
        "ELECTRICAL & ELECTRONICS ENGINEERING",
    }),
    frozenset({
        "BCA",
        "B.C.A",
        "B.C.A.",
        "COMPUTER APPLICATIONS",
    }),
    frozenset({
        "MCA",
        "M.C.A",
        "M.C.A.",
    }),
)
_DEPARTMENT_ALIAS_LOOKUP: dict[str, frozenset[str]] = {
    alias: group for group in _DEPARTMENT_ALIAS_GROUPS for alias in group
}


def derive_short_device_key(canonical: str) -> str:
    """Derive collision-resistant 6-char uppercase hex BLE/device key."""
    src = (canonical or "").strip().upper()
    if not src:
        return "000000"
    return hashlib.sha256(src.encode("utf-8")).hexdigest()[:6].upper()


def program_key(value: Optional[str]) -> str:
    """Normalize academic program names (e.g. 'B.Tech' == 'B-Tech')."""
    return _NON_ALNUM_RE.sub("", (value or "").lower())


def dept_key(value: Optional[str]) -> str:
    """Normalize department string to canonical key."""
    norm = _NON_ALNUM_RE.sub("", (value or "").lower())
    return _DEPT_ALIASES.get(norm, norm)


def normalize_department_upper(raw: Optional[str]) -> str:
    """Trim and uppercase raw department strings for stored DB comparisons."""
    return (raw or "").strip().upper()


def department_aliases(raw: Optional[str]) -> set[str]:
    """Return SQL-filterable uppercase alias group for a department."""
    norm = normalize_department_upper(raw)
    if not norm:
        return set()
    return set(_DEPARTMENT_ALIAS_LOOKUP.get(norm, {norm}))
