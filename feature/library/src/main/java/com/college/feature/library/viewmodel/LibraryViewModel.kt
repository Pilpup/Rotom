package com.college.feature.library.viewmodel

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.college.core.network.DeviceCacheStore
import com.college.core.network.ServerConfigManager
import com.college.core.network.SessionManager
import com.college.feature.library.model.Book
import com.college.feature.library.network.BookCreateRequest
import com.college.feature.library.network.BookUpdateRequest
import com.college.feature.library.network.BookLookupResponse
import com.college.feature.library.network.LibraryApiClient
import com.college.feature.library.network.LibraryApiService
import com.college.feature.library.network.BookDto
import retrofit2.Response
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Single in-memory catalogue state — an object so the dashboard card can show
 * LIVE counts without owning a ViewModel. [LibraryViewModel] is the only
 * writer; seedSample()/clearCache() are restricted to developers via it.
 */
object LibraryCatalogStore {

    /** Realistic college titles seeded when a developer triggers sample seeding. */
    private val sampleCatalogue = listOf(
        Book(
            id = "sample-1",
            title = "Designing Data-Intensive Applications",
            author = "Martin Kleppmann",
            isbn = "9781449373320",
            category = "COMPUTER SCIENCE",
            totalCopies = 4,
            availableCopies = 3,
            shelfLocation = "CS-A1"
        ),
        Book(
            id = "sample-2",
            title = "Operating System Concepts",
            author = "Abraham Silberschatz",
            isbn = "9781118063330",
            category = "SYSTEMS",
            totalCopies = 5,
            availableCopies = 5,
            shelfLocation = "CS-B2"
        ),
        Book(
            id = "sample-3",
            title = "Clean Architecture",
            author = "Robert C. Martin",
            isbn = "9780134494166",
            category = "SOFTWARE ENGINEERING",
            totalCopies = 3,
            availableCopies = 2,
            shelfLocation = "CS-C1"
        )
    )

    /** Starts empty until cached/remote catalogue hydrates. */
    val books = mutableStateListOf<Book>()

    fun seedSample() {
        books.clear()
        books.addAll(sampleCatalogue)
    }

    fun clearCache() {
        books.clear()
    }

    /** Replaces the store with server truth (called after a successful cloud fetch). */
    fun replaceAll(remote: List<Book>) {
        books.clear()
        books.addAll(remote.distinctBy { it.id })
    }
}

/**
 * Library Explorer engine (Phase 3):
 *
 *  - Reads the active user from SessionManager.default for ALL role gates —
 *    students get browsing/reserving, staff get inventory CRUD, developers
 *    additionally get catalogue seeding/maintenance.
 *  - Search & filter state drives the catalogue tab.
 *  - The backend /api/v1/library routes are not deployed yet: every
 *    mutation is applied to the in-memory catalogue first (offline mock
 *    fallback by design), then a best-effort cloud sync is attempted through
 *    LibraryApiClient; a notice surfaces when cloud is unreachable.
 */
class LibraryViewModel internal constructor(
    private val apiProvider: () -> LibraryApiService = { LibraryApiClient.service },
    private val autoLoad: Boolean = true,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    constructor() : this(
        apiProvider = { LibraryApiClient.service },
        autoLoad = true,
        ioDispatcher = Dispatchers.IO
    )

    // ---- Search & filter state ------------------------------------------
    var searchQuery by mutableStateOf("")
    var selectedCategory by mutableStateOf<String?>(null) // null = "All"
    var onlyAvailable by mutableStateOf(false)

    /** Set when a cloud sync fails; null while the view reflects reality. */
    var cloudStatusMessage by mutableStateOf<String?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    private var lastLoadedScope: String? = null

    // ---- Role gates (from the shared session, not injected props) --------
    private val currentUser
        get() = SessionManager.default.currentUser

    /** STAFF & DEVELOPER: inventory CRUD in catalogue & inventory tabs. */
    val canUseStaffTools: Boolean
        get() = currentUser?.canAccessStaffTools() == true

    /** DEVELOPER only: the distinct maintenance tier. */
    val isDeveloper: Boolean
        get() = currentUser?.isDeveloper() == true

    // ---- Diagnostics (used by the dashboard card & dev tab) --------------
    val catalogueSize: Int by derivedStateOf { LibraryCatalogStore.books.size }
    val availableCount: Int by derivedStateOf { LibraryCatalogStore.books.count { it.isAvailable } }
    val totalCopiesCount: Int by derivedStateOf { LibraryCatalogStore.books.sumOf { it.totalCopies } }
    val availableCopiesCount: Int by derivedStateOf { LibraryCatalogStore.books.sumOf { it.availableCopies } }
    val categories: List<String> by derivedStateOf {
        LibraryCatalogStore.books.map { it.category }.distinct()
    }

    val filteredBooks: List<Book> by derivedStateOf {
        val query = searchQuery.trim().lowercase()
        LibraryCatalogStore.books.filter { book ->
            val matchesQuery = query.isEmpty() ||
                book.title.lowercase().contains(query) ||
                book.author.lowercase().contains(query) ||
                book.isbn.contains(query)
            val matchesCategory = selectedCategory == null || book.category == selectedCategory
            val matchesAvailability = !onlyAvailable || book.isAvailable
            matchesQuery && matchesCategory && matchesAvailability
        }
    }

    // ---- Ordinary member actions ----------------------------------------

    /** Active in-flight book reservations, to prevent duplicate clicks and show loading feedback. */
    val inFlightReservations = mutableStateListOf<String>()

    fun isReserving(bookId: String): Boolean = inFlightReservations.contains(bookId)

    /** Any signed-in member can reserve an available copy. */
    fun reserveBook(bookId: String) {
        if (inFlightReservations.contains(bookId)) return
        val index = LibraryCatalogStore.books.indexOfFirst { it.id == bookId }
        if (index == -1) return
        val book = LibraryCatalogStore.books[index]
        if (!book.isAvailable) return

        inFlightReservations.add(bookId)
        // Optimistic local decrement
        LibraryCatalogStore.books[index] = book.copy(availableCopies = book.availableCopies - 1)

        syncAfterMutation(
            onFailure = { _ ->
                // Roll back optimistic decrement on any failure, including transport/offline errors.
                val idx = LibraryCatalogStore.books.indexOfFirst { it.id == bookId }
                if (idx != -1) {
                    val curr = LibraryCatalogStore.books[idx]
                    LibraryCatalogStore.books[idx] = curr.copy(
                        availableCopies = (curr.availableCopies + 1).coerceAtMost(curr.totalCopies)
                    )
                }
            },
            onComplete = {
                inFlightReservations.remove(bookId)
            }
        ) {
            it.reserveBook(bookId)
        }
    }

    // ---- Staff / developer inventory actions ------------------------------

    /** Staff update information or copies for an existing book. */
    fun editBook(updated: Book) {
        if (!canUseStaffTools) return
        val index = LibraryCatalogStore.books.indexOfFirst { it.id == updated.id }
        if (index == -1) return

        // Preserve the catalogue invariant: 0 <= available <= total
        val total = updated.totalCopies.coerceAtLeast(0)
        val available = updated.availableCopies.coerceIn(0, total)
        val fixed = updated.copy(totalCopies = total, availableCopies = available)

        val previous = LibraryCatalogStore.books[index]
        LibraryCatalogStore.books[index] = fixed
        syncAfterMutation(
            onFailure = { failureCode ->
                if (failureCode > 0) {
                    val idx = LibraryCatalogStore.books.indexOfFirst { it.id == fixed.id }
                    if (idx != -1) LibraryCatalogStore.books[idx] = previous
                }
            }
        ) {
            it.updateBook(
                fixed.id,
                BookUpdateRequest(
                    title = fixed.title,
                    author = fixed.author,
                    isbn = fixed.isbn,
                    category = fixed.category,
                    totalCopies = fixed.totalCopies,
                    availableCopies = fixed.availableCopies,
                    shelfLocation = fixed.shelfLocation,
                    edition = fixed.edition,
                    overview = fixed.overview,
                    tableOfContents = fixed.tableOfContents
                )
            )
        }
    }

    /** Staff add a title to the catalogue (available == total on intake). */
    fun addBook(
        title: String,
        author: String,
        isbn: String,
        category: String,
        copies: Int,
        shelfLocation: String = "Main Hall",
        edition: String? = null,
        overview: String? = null,
        tableOfContents: String? = null
    ) {
        if (!canUseStaffTools) return
        if (title.isBlank() || author.isBlank() || isbn.isBlank() || category.isBlank()) return

        val total = copies.coerceAtLeast(0)
        val book = Book(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            author = author.trim(),
            isbn = isbn.trim().replace("-", "").uppercase(),
            category = category.trim().uppercase(),
            totalCopies = total,
            availableCopies = total,
            shelfLocation = shelfLocation.trim().ifBlank { "Main Hall" },
            edition = edition?.trim()?.ifBlank { null },
            overview = overview?.trim()?.ifBlank { null },
            tableOfContents = tableOfContents?.trim()?.ifBlank { null }
        )

        LibraryCatalogStore.books.add(book)
        syncAfterMutation(
            onFailure = { failureCode ->
                if (failureCode > 0) {
                    LibraryCatalogStore.books.removeAll { it.id == book.id }
                }
            }
        ) {
            it.addBook(
                BookCreateRequest(
                    title = book.title,
                    author = book.author,
                    isbn = book.isbn,
                    category = book.category,
                    totalCopies = book.totalCopies,
                    shelfLocation = book.shelfLocation,
                    edition = book.edition,
                    overview = book.overview,
                    tableOfContents = book.tableOfContents
                )
            )
        }
    }

    /** Active book lookup state (for UI loading indicators). */
    var isLookingUpBook by mutableStateOf(false)
        private set
    // Concurrent lookups share one flag: an early finisher must not clear it
    // while another lookup is still in flight. Counter keeps it in sync.
    private var pendingLookups = 0

    /**
     * Look up book details by ISBN barcode using the cascading Google Books,
     * OpenLibrary, and ISBNdb providers.
     */
    fun lookupBook(isbn: String, onResult: (BookLookupResponse?) -> Unit) {
        pendingLookups++
        isLookingUpBook = true
        viewModelScope.launch(ioDispatcher) {
            val body = try {
                // Single source of truth: the backend scraper (Google Books -> OpenLibrary -> ISBNdb).
                apiProvider().lookupBook(isbn).body()
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                pendingLookups = (pendingLookups - 1).coerceAtLeast(0)
                if (pendingLookups == 0) {
                    isLookingUpBook = false
                }
                onResult(body)
            }
        }
    }

    /** Staff remove a title from the catalogue entirely. */
    fun removeBook(bookId: String) {
        if (!canUseStaffTools) return
        val index = LibraryCatalogStore.books.indexOfFirst { it.id == bookId }
        if (index == -1) return
        val removed = LibraryCatalogStore.books.removeAt(index)
        syncAfterMutation(
            onFailure = { failureCode ->
                if (failureCode > 0 && LibraryCatalogStore.books.none { it.id == removed.id }) {
                    val restoreAt = index.coerceIn(0, LibraryCatalogStore.books.size)
                    LibraryCatalogStore.books.add(restoreAt, removed)
                }
            }
        ) { it.deleteBook(removed.id) }
    }

    // ---- Developer maintenance tier ---------------------------------------

    /** DEVELOPER only: rebuild the in-memory test catalogue from the sample set. */
    fun seedSampleData() {
        if (!isDeveloper) return
        LibraryCatalogStore.seedSample()
        cloudStatusMessage = null
    }

    /** DEVELOPER only: empty the in-memory cache (Seed refills it). */
    fun clearCatalogueCache() {
        if (!isDeveloper) return
        LibraryCatalogStore.clearCache()
        cloudStatusMessage = "In-memory catalogue cache cleared"
    }

    // ---- Cloud sync (best-effort; in-memory list is the fallback truth) ----

    /**
     * Every mutation has already committed locally; this reports the outcome
     * of the matching cloud call and, on success (or on 409 conflict), refetches
     * the catalogue so the store converges to Neon truth (authoritative copy counters).
     */
    private fun syncAfterMutation(
        onFailure: (suspend (failureCode: Int) -> Unit)? = null,
        onComplete: (suspend () -> Unit)? = null,
        block: suspend (LibraryApiService) -> Response<*>
    ) {
        val service = apiProvider()
        viewModelScope.launch(ioDispatcher) {
            val failureCode: Int? = try {
                val res = block(service)
                if (res.isSuccessful) null else res.code()
            } catch (_: Exception) {
                -1 // transport failure (offline / DNS / timeout)
            }

                var snapshotToCache: List<Book>? = null
                withContext(Dispatchers.Main) {
                    if (failureCode != null) {
                        onFailure?.invoke(failureCode)
                    }
                    onComplete?.invoke()

                    cloudStatusMessage = when {
                        failureCode == null -> null
                        failureCode == -1 ->
                            "Could not reach the backend — changes kept in the in-memory catalogue"
                        failureCode == 401 ->
                            "Live persistence needs a real backend sign-in — change kept locally for now"
                        failureCode == 403 ->
                            "The backend rejected this role for cloud persistence — change kept locally for now"
                        failureCode == 409 ->
                            "This book was just taken by another reader — catalogue updated"
                        else ->
                            "Backend refused the change (HTTP $failureCode) — kept in the in-memory catalogue"
                    }

                    if (failureCode == null || failureCode == 409) {
                        snapshotToCache = LibraryCatalogStore.books.toList()
                        refreshFromCloud()
                    }
                }

                snapshotToCache?.let { booksSnapshot ->
                    try {
                        DeviceCacheStore.default.write(CACHE_KEY_BOOKS, booksSnapshot)
                    } catch (_: Exception) {
                        // Best-effort cache write.
                    }
                }
        }
    }

    private var refreshJob: Job? = null

    /**
     * Hydrates the catalogue from the live backend (every authenticated role
     * may GET). A successful fetch replaces the local store with server truth
     * and clears the fallback banner; failures leave local data untouched.
     */
    fun refreshFromCloud() {
        if (!SessionManager.default.isLoggedIn) return
        val scope = "${ServerConfigManager.default.activeHttpUrl}|${SessionManager.default.currentUser?.id.orEmpty()}"
        if (lastLoadedScope != null && lastLoadedScope != scope) {
            LibraryCatalogStore.clearCache()
        }
        lastLoadedScope = scope
        val needsCacheHydration = LibraryCatalogStore.books.isEmpty()
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(ioDispatcher) {
            if (needsCacheHydration) {
                val rawCached = try {
                    DeviceCacheStore.default.readList<Book>(CACHE_KEY_BOOKS)
                } catch (_: Exception) {
                    null
                }
                if (rawCached != null) {
                    val cached = rawCached.mapNotNull { it.sanitizedOrNull() }.distinctBy { it.id }
                    withContext(Dispatchers.Main) {
                        if (LibraryCatalogStore.books.isEmpty() && cached.isNotEmpty()) {
                            LibraryCatalogStore.replaceAll(cached)
                        }
                        isLoading = false
                    }
                } else {
                    withContext(Dispatchers.Main) { isLoading = true }
                }
            }
            try {
                val response = apiProvider().listBooks()
                if (response.isSuccessful) {
                    val remoteBooks = (response.body() ?: emptyList())
                        .mapNotNull { dto -> dto.toDomain() }
                        .distinctBy { it.id }
                    try {
                        DeviceCacheStore.default.write(CACHE_KEY_BOOKS, remoteBooks)
                    } catch (_: Exception) {
                        // Best-effort cache write.
                    }
                    withContext(Dispatchers.Main) {
                        isLoading = false
                        if (LibraryCatalogStore.books.toList() != remoteBooks) {
                            LibraryCatalogStore.replaceAll(remoteBooks)
                        }
                        // Do not clear the 409 notice if we just alerted the user about a concurrency race
                        if (cloudStatusMessage?.contains("just taken") != true) {
                            cloudStatusMessage = null
                        }
                    }
                } else if (response.code() == 401) {
                    withContext(Dispatchers.Main) {
                        isLoading = false
                        cloudStatusMessage =
                            "Live catalogue needs a real backend sign-in — showing the local sample"
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        isLoading = false
                        cloudStatusMessage =
                            "Backend unreachable (HTTP ${response.code()}) — showing the in-memory catalogue"
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    isLoading = false
                    if (LibraryCatalogStore.books.isEmpty()) {
                        cloudStatusMessage = "Could not reach the backend — showing the in-memory catalogue"
                    }
                }
            }
        }
    }

    init {
        if (autoLoad) {
            // Hydrate cached and remote catalogue only after all state delegates are initialized.
            refreshFromCloud()
        }
    }

    companion object {
        private const val CACHE_KEY_BOOKS = "library_books"
    }

    /** Guard against Gson Unsafe setting non-nullable String fields to null on stale cache files. */
    private fun Book.sanitizedOrNull(): Book? {
        val safeId = (id as String?)?.takeIf { it.isNotBlank() } ?: return null
        val safeTitle = (title as String?)?.takeIf { it.isNotBlank() } ?: return null
        val safeAuthor = (author as String?) ?: ""
        val safeIsbn = (isbn as String?) ?: ""
        val safeCategory = (category as String?)?.takeIf { it.isNotBlank() } ?: "GENERAL"
        val safeShelf = (shelfLocation as String?)?.takeIf { it.isNotBlank() } ?: "Main Hall"
        return copy(
            id = safeId,
            title = safeTitle,
            author = safeAuthor,
            isbn = safeIsbn,
            category = safeCategory,
            shelfLocation = safeShelf
        )
    }

    /** Wire format → domain (server rows carry the authoritative copy counts). */
    private fun BookDto.toDomain(): Book? {
        val safeId = (id as String?)?.takeIf { it.isNotBlank() } ?: return null
        val safeTitle = (title as String?)?.takeIf { it.isNotBlank() } ?: return null
        return Book(
            id = safeId,
            title = safeTitle,
            author = (author as String?) ?: "",
            isbn = (isbn as String?) ?: "",
            category = (category as String?)?.takeIf { it.isNotBlank() } ?: "GENERAL",
            totalCopies = totalCopies.coerceAtLeast(0),
            availableCopies = availableCopies.coerceIn(0, totalCopies.coerceAtLeast(0)),
            shelfLocation = shelfLocation?.takeIf { it.isNotBlank() } ?: "Main Hall",
            edition = edition,
            overview = overview,
            tableOfContents = tableOfContents
        )
    }
}
