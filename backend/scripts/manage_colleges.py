"""CLI for managing multi-college profiles and semester lifecycles.

Examples:
    python -m scripts.manage_colleges list
    python -m scripts.manage_colleges init-from-json college_profiles/sample_college.json
    python -m scripts.manage_colleges export ITG --out college_profiles/itg_export.json
    python -m scripts.manage_colleges end-semester ITG --notes "Odd 2026 completed"
    python -m scripts.manage_colleges start-semester ITG --name "Even 2027" --promote-students --carry-courses
    python -m scripts.manage_colleges dump-semester ITG TERM-1 --out archives/ITG/term1_manual.json
"""

from __future__ import annotations

import argparse
import asyncio
import json
from pathlib import Path
from typing import Optional

from sqlalchemy import select

from app.core.college import ensure_default_college_and_backfill, normalize_college_code
from app.database import AsyncSessionLocal, engine, is_postgres
from app.models.attendance import Base
from app.models.college import AcademicTerm, College
import app.models.college  # noqa: F401
from app.main import POSTGRES_SCHEMA_SYNC_BLOCK
from app.schemas.college import CollegeImportPack, StartSemesterRequest
from app.services.college_service import (
    build_term_archive_payload,
    build_term_csv_export,
    end_college_semester,
    export_college_pack,
    import_college_pack,
    start_college_semester,
    to_admin_college_response,
)
from sqlalchemy import text


async def _ensure_schema() -> None:
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
        if is_postgres:
            await conn.execute(text(POSTGRES_SCHEMA_SYNC_BLOCK))
    async with AsyncSessionLocal() as db:
        await ensure_default_college_and_backfill(db)


async def _cmd_list() -> None:
    async with AsyncSessionLocal() as db:
        colleges = (await db.execute(select(College).order_by(College.code.asc()))).scalars().all()
        for c in colleges:
            summary = await to_admin_college_response(db, c)
            term_str = (
                f"{summary.active_term.code} ({summary.active_term.name})"
                if summary.active_term
                else "PAUSED"
            )
            print(
                f"{summary.code:10s} | {summary.name} | status={summary.semester_status} "
                f"| term={term_str} | users={summary.user_count} courses={summary.course_count} "
                f"books={summary.book_count} terms={summary.term_count}"
            )


async def _cmd_import(json_path: str) -> None:
    raw = json.loads(Path(json_path).read_text(encoding="utf-8"))
    pack = CollegeImportPack.model_validate(raw)
    async with AsyncSessionLocal() as db:
        res = await import_college_pack(db, pack)
        print(
            f"Imported college {res.college.code} ({res.college.name}): "
            f"users=+{res.users_created}/~{res.users_updated}, "
            f"courses=+{res.courses_created}/~{res.courses_updated}, "
            f"books=+{res.books_created}/~{res.books_updated}"
        )


async def _cmd_export(code: str, out_path: Optional[str]) -> None:
    async with AsyncSessionLocal() as db:
        data = await export_college_pack(db, code)
        text_out = json.dumps(data, indent=2)
        if out_path:
            Path(out_path).parent.mkdir(parents=True, exist_ok=True)
            Path(out_path).write_text(text_out, encoding="utf-8")
            print(f"Exported {code} profile pack -> {out_path}")
        else:
            print(text_out)


async def _cmd_end_semester(code: str, notes: Optional[str], no_file: bool) -> None:
    async with AsyncSessionLocal() as db:
        res = await end_college_semester(
            db, code, notes=notes, write_archive_file=not no_file
        )
        print(
            f"Ended term {res.ended_term.code} ({res.ended_term.name}) for {res.college_code}. "
            f"Status={res.semester_status}. Summary={res.ended_term.archive_summary}"
        )
        if res.archive_file:
            print(f"Standalone archive written: {res.archive_file}")


async def _cmd_start_semester(
    code: str, name: str, term_code: Optional[str], promote_students: bool, carry_courses: bool
) -> None:
    async with AsyncSessionLocal() as db:
        res = await start_college_semester(
            db,
            code,
            StartSemesterRequest(
                name=name,
                code=term_code,
                promote_students=promote_students,
                carry_courses=carry_courses,
            ),
        )
        print(
            f"Started {res.active_term.code} ({res.active_term.name}) for {res.college_code}. "
            f"students_promoted={res.students_promoted}, courses_carried={res.courses_carried}"
        )


async def _cmd_dump_semester(college_code: str, term_code: str, out_path: str, fmt: str) -> None:
    norm_code = normalize_college_code(college_code)
    async with AsyncSessionLocal() as db:
        college = (await db.execute(select(College).where(College.code == norm_code))).scalars().first()
        if not college:
            raise SystemExit(f"College '{norm_code}' not found")
        term = (
            await db.execute(
                select(AcademicTerm).where(
                    AcademicTerm.college_id == college.id,
                    AcademicTerm.code == term_code.strip().upper(),
                )
            )
        ).scalars().first()
        if not term:
            raise SystemExit(f"Term '{term_code}' not found for '{college.code}'")

        target = Path(out_path)
        target.parent.mkdir(parents=True, exist_ok=True)
        if fmt == "csv":
            target.write_text(await build_term_csv_export(db, college, term), encoding="utf-8")
        else:
            bundle = await build_term_archive_payload(db, college, term)
            target.write_text(bundle.model_dump_json(indent=2), encoding="utf-8")
        print(f"Wrote semester archive {college.code}/{term.code} ({fmt}) -> {out_path}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Rotom multi-college & semester lifecycle CLI")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("list", help="List all college profiles and active semesters")

    p_imp = sub.add_parser("init-from-json", help="Create or update a college profile from JSON")
    p_imp.add_argument("json_file", help="Path to CollegeImportPack JSON file")

    p_exp = sub.add_parser("export", help="Export a college profile pack to JSON")
    p_exp.add_argument("code", help="College code (e.g. ITG)")
    p_exp.add_argument("--out", help="Output JSON path (prints to stdout if omitted)")

    p_end = sub.add_parser("end-semester", help="End & archive current active semester and pause attendance/leaves")
    p_end.add_argument("code", help="College code")
    p_end.add_argument("--notes", default=None, help="Optional archive notes")
    p_end.add_argument("--no-file", action="store_true", help="Skip writing archive JSON to backend/archives/")

    p_start = sub.add_parser("start-semester", help="Open a fresh semester for a paused college")
    p_start.add_argument("code", help="College code")
    p_start.add_argument("--name", required=True, help='Semester name (e.g. "Even Semester 2027")')
    p_start.add_argument("--term-code", default=None, help="Optional term code (e.g. 2027-EVEN)")
    p_start.add_argument("--promote-students", action="store_true", help="Increment active student semesters (+1 up to program max)")
    p_start.add_argument("--carry-courses", action="store_true", help="Clone previous term courses + syllabus into the new semester")

    p_dump = sub.add_parser("dump-semester", help="Export a single semester archive as JSON or CSV")
    p_dump.add_argument("code", help="College code")
    p_dump.add_argument("term_code", help="Term code (e.g. TERM-1)")
    p_dump.add_argument("--out", required=True, help="Output file path")
    p_dump.add_argument("--format", choices=("json", "csv"), default="json")

    args = parser.parse_args()

    async def _run() -> None:
        await _ensure_schema()
        if args.cmd == "list":
            await _cmd_list()
        elif args.cmd == "init-from-json":
            await _cmd_import(args.json_file)
        elif args.cmd == "export":
            await _cmd_export(args.code, args.out)
        elif args.cmd == "end-semester":
            await _cmd_end_semester(args.code, args.notes, args.no_file)
        elif args.cmd == "start-semester":
            await _cmd_start_semester(
                args.code, args.name, args.term_code, args.promote_students, args.carry_courses
            )
        elif args.cmd == "dump-semester":
            await _cmd_dump_semester(args.code, args.term_code, args.out, args.format)

    asyncio.run(_run())


if __name__ == "__main__":
    main()
