package com.college.feature.library

import com.college.core.model.Role
import com.college.core.model.User
import com.college.core.network.SessionManager
import com.college.feature.library.model.Book
import com.college.feature.library.network.BookCreateRequest
import com.college.feature.library.network.BookDto
import com.college.feature.library.network.BookLookupResponse
import com.college.feature.library.network.BookUpdateRequest
import com.college.feature.library.network.LibraryApiService
import com.college.feature.library.viewmodel.LibraryCatalogStore
import com.college.feature.library.viewmodel.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    private class FakeLibraryApiService(
        var failWithHttpCode: Int? = null,
        var failWithNetworkError: Boolean = false
    ) : LibraryApiService {
        private fun <T> err(code: Int): Response<T> = Response.error(
            code,
            """{"detail":"Server rejected"}""".toResponseBody("application/json".toMediaType())
        )

        override suspend fun listBooks(search: String?, category: String?): Response<List<BookDto>> {
            if (failWithNetworkError) throw IOException("Offline")
            failWithHttpCode?.let { return err(it) }
            return Response.success(emptyList())
        }

        override suspend fun addBook(body: BookCreateRequest): Response<BookDto> {
            if (failWithNetworkError) throw IOException("Offline")
            failWithHttpCode?.let { return err(it) }
            return Response.success(
                BookDto("srv-1", body.title, body.author, body.isbn, body.category, body.totalCopies, body.totalCopies)
            )
        }

        override suspend fun updateBook(bookId: String, body: BookUpdateRequest): Response<BookDto> {
            if (failWithNetworkError) throw IOException("Offline")
            failWithHttpCode?.let { return err(it) }
            return Response.success(
                BookDto(bookId, body.title ?: "", body.author ?: "", body.isbn ?: "", body.category ?: "", body.totalCopies ?: 0, body.availableCopies ?: 0)
            )
        }

        override suspend fun deleteBook(bookId: String): Response<Unit> {
            if (failWithNetworkError) throw IOException("Offline")
            failWithHttpCode?.let { return err(it) }
            return Response.success(Unit)
        }

        override suspend fun reserveBook(bookId: String): Response<BookDto> = err(501)

        override suspend fun lookupBook(isbn: String): Response<BookLookupResponse> =
            Response.success(BookLookupResponse(title = "Lookup", author = "Author", isbn = isbn, category = "CS"))
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        LibraryCatalogStore.clearCache()
        SessionManager.default.startSession(
            User(
                id = "dev-1",
                name = "Staff Dev",
                email = "dev@univ.edu",
                roles = setOf(Role.DEVELOPER, Role.STAFF)
            ),
            token = "test-token"
        )
    }

    @After
    fun tearDown() {
        SessionManager.default.endSession()
        LibraryCatalogStore.clearCache()
        Dispatchers.resetMain()
    }

    @Test
    fun copyCounters_sumTotalAndAvailableCopiesAcrossCatalogue() {
        val vm = LibraryViewModel(apiProvider = { FakeLibraryApiService() }, autoLoad = false)
        LibraryCatalogStore.replaceAll(
            listOf(
                Book("b1", "Book 1", "Author 1", "111", "CS", totalCopies = 5, availableCopies = 2),
                Book("b2", "Book 2", "Author 2", "222", "CS", totalCopies = 4, availableCopies = 4)
            )
        )
        assertEquals(2, vm.catalogueSize)
        assertEquals(2, vm.availableCount)
        assertEquals(9, vm.totalCopiesCount)
        assertEquals(6, vm.availableCopiesCount)
    }

    @Test
    fun staffMutations_rollBackOnHttpRejectionButKeepOfflineFallback() = runTest(mainDispatcher) {
        val fakeApi = FakeLibraryApiService(failWithHttpCode = 403)
        val vm = LibraryViewModel(apiProvider = { fakeApi }, autoLoad = false, ioDispatcher = mainDispatcher)
        val initial = Book("b1", "Original Title", "Author", "9780000000001", "CS", totalCopies = 3, availableCopies = 3)
        LibraryCatalogStore.replaceAll(listOf(initial))

        // HTTP 403 rejection rolls back edit, add, and remove
        vm.editBook(initial.copy(title = "Mutated Title", totalCopies = 7))
        advanceUntilIdle()
        assertEquals("Original Title", LibraryCatalogStore.books.single().title)
        assertEquals(3, LibraryCatalogStore.books.single().totalCopies)

        vm.addBook("Bad Add", "Author", "9780000000002", "CS", copies = 2)
        advanceUntilIdle()
        assertEquals(1, LibraryCatalogStore.books.size)

        vm.removeBook("b1")
        advanceUntilIdle()
        assertEquals(1, LibraryCatalogStore.books.size)
        assertEquals("b1", LibraryCatalogStore.books.single().id)

        // Offline IOException preserves local optimistic change as fallback
        fakeApi.failWithHttpCode = null
        fakeApi.failWithNetworkError = true
        vm.addBook("Offline Book", "Author", "9780000000003", "CS", copies = 2)
        advanceUntilIdle()
        assertEquals(2, LibraryCatalogStore.books.size)
    }

    @Test
    fun seedSampleData_populatesSampleCatalogueAndClearEmptiesIt() {
        val vm = LibraryViewModel(apiProvider = { FakeLibraryApiService() }, autoLoad = false)
        assertTrue(LibraryCatalogStore.books.isEmpty())
        vm.seedSampleData()
        assertTrue(LibraryCatalogStore.books.isNotEmpty())
        vm.clearCatalogueCache()
        assertTrue(LibraryCatalogStore.books.isEmpty())
    }
}
