# Library Router

from __future__ import annotations

import uuid
from typing import List, Optional

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from sqlalchemy import func, or_, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.college import get_college_for_user
from app.core.http_cache import conditional_json_response
from app.core.security import get_current_user, require_staff_or_dev
from app.database import get_db
from app.models.attendance import User
from app.models.library import Book, BookReservation
from app.schemas.library import (
    BookCreateRequest,
    BookLookupResponse,
    BookResponse,
    BookUpdateRequest,
)
from app.services.book_lookup import _normalize_isbn as _strict_normalize_isbn
from app.services.book_lookup import lookup_book_by_isbn

router = APIRouter(prefix="/library", tags=["Library"])


# ISBN Normalizer
def _normalize_isbn(raw: str) -> str:
    return _strict_normalize_isbn(raw)


# Category Normalizer
def _normalize_category(raw: str) -> str:
    return raw.strip().upper()


# List Books
@router.get("/books", response_model=List[BookResponse])
async def list_books(
    request: Request,
    search: Optional[str] = Query(None, description="Matches title, author or ISBN"),
    category: Optional[str] = Query(None, description="Exact category, case-insensitive (CS, MATH…)"),
    limit: Optional[int] = Query(None, ge=1, le=200, description="Max books to return"),
    offset: Optional[int] = Query(None, ge=0, description="Number of books to skip"),
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    query = select(Book).where(Book.college_id == college.id)

    # Search Filter
    if search and search.strip():
        pattern = f"%{search.strip()}%"
        query = query.where(
            or_(
                Book.title.ilike(pattern),
                Book.author.ilike(pattern),
                Book.isbn.ilike(pattern),
            )
        )

    if category and category.strip():
        query = query.where(func.lower(Book.category) == category.strip().lower())

    query = query.order_by(Book.created_at.desc(), Book.title.asc())

    if offset is not None:
        query = query.offset(offset)
    if limit is not None:
        query = query.limit(limit)

    result = await db.execute(query)
    return conditional_json_response(
        request,
        list(result.scalars().all()),
        List[BookResponse],
    )


# Lookup ISBN
@router.get("/books/lookup/{isbn}", response_model=BookLookupResponse)
async def lookup_book(
    isbn: str,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    clean_isbn = _normalize_isbn(isbn)

    # Local Cache — checks college catalogue before calling external ISBN APIs
    existing = await db.execute(
        select(Book).where(Book.college_id == college.id, Book.isbn == clean_isbn)
    )
    local_book = existing.scalars().first()
    if local_book:
        return BookLookupResponse(
            title=local_book.title,
            author=local_book.author,
            edition=local_book.edition,
            index=local_book.shelf_location,
            isbn=local_book.isbn,
            category=local_book.category,
            overview=local_book.overview,
            table_of_contents=local_book.table_of_contents,
            source="Local Catalogue",
        )

    lookup_result = await lookup_book_by_isbn(clean_isbn)
    if not lookup_result:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"No book metadata found for ISBN {isbn} across Google Books, OpenLibrary, and ISBNdb",
        )

    return lookup_result


# Add Book
@router.post("/books", response_model=BookResponse, status_code=status.HTTP_201_CREATED)
async def add_book(
    payload: BookCreateRequest,
    db: AsyncSession = Depends(get_db),
    staff_user: User = Depends(require_staff_or_dev),
):
    college = await get_college_for_user(db, staff_user)
    normalized_isbn = _normalize_isbn(payload.isbn)
    normalized_category = _normalize_category(payload.category)

    new_book = Book(
        college_id=college.id,
        title=payload.title.strip(),
        author=payload.author.strip(),
        isbn=normalized_isbn,
        category=normalized_category,
        total_copies=payload.total_copies,
        available_copies=payload.total_copies,
        shelf_location=payload.shelf_location.strip(),
        edition=payload.edition.strip() if payload.edition and payload.edition.strip() else None,
        overview=payload.overview.strip() if payload.overview and payload.overview.strip() else None,
        table_of_contents=payload.table_of_contents.strip() if payload.table_of_contents and payload.table_of_contents.strip() else None,
    )

    # Duplicate Check — pre-checks ISBN per college before handling IntegrityError race
    existing = await db.execute(
        select(Book).where(Book.college_id == college.id, Book.isbn == normalized_isbn)
    )
    if existing.scalars().first():
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"A book with ISBN {normalized_isbn} is already catalogued",
        )

    db.add(new_book)
    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"A book with ISBN {normalized_isbn} is already catalogued",
        )
    await db.refresh(new_book)
    return new_book


# Update Book
@router.put("/books/{book_id}", response_model=BookResponse)
async def update_book(
    book_id: uuid.UUID,
    payload: BookUpdateRequest,
    db: AsyncSession = Depends(get_db),
    staff_user: User = Depends(require_staff_or_dev),
):
    college = await get_college_for_user(db, staff_user)
    result = await db.execute(
        select(Book).where(Book.id == book_id, Book.college_id == college.id)
    )
    book = result.scalars().first()
    if not book:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Book not found")

    # ISBN Check
    updates = payload.model_dump(exclude_unset=True)
    if "isbn" in updates and updates["isbn"] is not None:
        normalized = _normalize_isbn(updates["isbn"])
        duplicate = await db.execute(
            select(Book).where(
                Book.college_id == college.id,
                Book.isbn == normalized,
                Book.id != book.id,
            )
        )
        if duplicate.scalars().first():
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"A book with ISBN {normalized} is already catalogued",
            )
        updates["isbn"] = normalized

    if "category" in updates and updates["category"] is not None:
        updates["category"] = _normalize_category(updates["category"])

    for field, value in updates.items():
        setattr(book, field, value)

    # Inventory Guard
    if book.available_copies > book.total_copies:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
            detail=f"available_copies ({book.available_copies}) cannot exceed total_copies ({book.total_copies})",
        )

    try:
        await db.commit()
    except IntegrityError:
        await db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Update conflicts with an existing catalogue entry",
        )
    await db.refresh(book)
    return book


# Delete Book
@router.delete("/books/{book_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_book(
    book_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    staff_user: User = Depends(require_staff_or_dev),
):
    college = await get_college_for_user(db, staff_user)
    result = await db.execute(
        select(Book).where(Book.id == book_id, Book.college_id == college.id)
    )
    book = result.scalars().first()
    if not book:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Book not found")

    await db.delete(book)
    await db.commit()


# Reservation Limit — max simultaneous active holds per user
MAX_ACTIVE_RESERVATIONS_PER_USER = 3


# Reserve Book
@router.post("/books/{book_id}/reserve", response_model=BookResponse)
async def reserve_book(
    book_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    # Row Lock — FOR UPDATE serializes concurrent holds against available_copies
    result = await db.execute(
        select(Book).where(Book.id == book_id, Book.college_id == college.id).with_for_update()
    )
    book = result.scalars().first()
    if not book:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Book not found")

    existing_active = await db.execute(
        select(BookReservation.id).where(
            BookReservation.book_id == book_id,
            BookReservation.user_id == current_user.id,
            BookReservation.status == "ACTIVE",
        )
    )
    if existing_active.scalars().first() is not None:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="You already have an active reservation for this book",
        )

    # Quota & Stock
    active_hold_count = (
        await db.execute(
            select(func.count())
            .select_from(BookReservation)
            .where(
                BookReservation.user_id == current_user.id,
                BookReservation.status == "ACTIVE",
            )
        )
    ).scalar_one()
    if active_hold_count >= MAX_ACTIVE_RESERVATIONS_PER_USER:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=(
                f"Reservation limit reached: you already hold "
                f"{MAX_ACTIVE_RESERVATIONS_PER_USER} active reservations"
            ),
        )

    if book.available_copies <= 0:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="No copies available: this title is fully checked out",
        )

    book.available_copies -= 1
    db.add(
        BookReservation(
            college_id=college.id,
            book_id=book.id,
            user_id=current_user.id,
            status="ACTIVE",
        )
    )
    await db.commit()
    await db.refresh(book)
    return book


# Cancel Reservation
@router.post("/reservations/{reservation_id}/cancel", response_model=BookResponse)
async def cancel_reservation(
    reservation_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    college = await get_college_for_user(db, current_user)
    res = await db.execute(
        select(BookReservation)
        .where(
            BookReservation.id == reservation_id,
            BookReservation.college_id == college.id,
        )
        .with_for_update()
    )
    reservation = res.scalars().first()
    if not reservation:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Reservation not found")

    # Auth Check
    if reservation.status != "ACTIVE":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Reservation is not active")

    user_role = (current_user.role or "").upper()
    if reservation.user_id != current_user.id and user_role not in ("STAFF", "DEVELOPER", "ADMIN"):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Cannot cancel another user's reservation")

    # Restore Stock — FOR UPDATE on book row clamps available_copies to total_copies
    book_res = await db.execute(select(Book).where(Book.id == reservation.book_id).with_for_update())
    book = book_res.scalars().first()
    if book:
        book.available_copies = min(book.total_copies, book.available_copies + 1)

    reservation.status = "CANCELLED"
    await db.commit()
    if not book:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Book not found")
    await db.refresh(book)
    return book

