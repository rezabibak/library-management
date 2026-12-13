
package com.library_management.integration.catalog;

import com.library_management.catalog.cache.CatalogVersionService;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.dto.UpdateBookRequest;
import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.dto.PageResponse;

import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.common.exception.ResourceNotFoundException;
import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.reservation.repository.ReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BookCacheIntegrationTest
        extends AbstractIntegrationTest {

    private static final String ISBN =
            "9780132350884";

    @Autowired
    private BookService bookService;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private CatalogVersionService catalogVersionService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    private Long bookId;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAllInBatch();
        loanRepository.deleteAllInBatch();
        bookRepository.deleteAllInBatch();

        getCache("catalog:details").clear();

        getCache("catalog:search").clear();

        BookResponse book = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        ISBN,
                        5
                )
        );

        bookId = book.id();
    }

    @Test
    void shouldCacheBookDetails() {

        long version =
                catalogVersionService.currentVersion();

        BookResponse response =
                bookService.getBookById(bookId);

        var cacheVersion =
                catalogVersionService.currentCacheVersion();

        String key =
                "catalog:details::"
                        + cacheVersion.keyPrefix()
                        + ":"
                        + bookId;

        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(key)
                )
        );

        assertEquals(5, response.availableCopies());

        Long ttl = redisTemplate.getExpire(key);

        assertNotNull(ttl);

        assertTrue(ttl > 0);

        assertTrue(ttl <= 600);
    }

    @Test
    void shouldDeserializeCachedBookResponse() {

        BookResponse first =
                bookService.getBookById(bookId);

        var version =
                catalogVersionService.currentCacheVersion();

        String key = logicalCacheKey(version, bookId);

        var cache = cacheManager.getCache("catalog:details");

        assertNotNull(cache);

        // Verify that the expected physical Redis key exists.
        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(
                                redisCacheKey(version, bookId)
                        )
                ),
                "Redis keys: "
                        + redisTemplate.keys(
                        "catalog:details::*"
                )
        );

        // Spring Cache adds the cache name prefix automatically.
        BookResponse cached =
                cache.get(key, BookResponse.class);

        assertNotNull(
                cached,
                "Missing cached response for key: " + key
        );

        assertEquals(first, cached);

        BookResponse second =
                bookService.getBookById(bookId);

        assertEquals(first, second);
    }

    @Test
    void shouldCacheSearchResults() {

        var response = search("clean", null);

        assertEquals(1, response.totalElements());

        Set<String> keys = redisTemplate.keys(
                "catalog:search::*"
        );

        assertNotNull(keys);

        assertEquals(1, keys.size());

        String key = keys.iterator().next();

        Long ttl = redisTemplate.getExpire(key);

        assertNotNull(ttl);

        assertTrue(ttl > 0);

        assertTrue(ttl <= 300);
    }

    @Test
    void shouldReuseCacheForNormalizedSearch() {

        var first = search("clean", null);

        var second = search(" CLEAN ", null);

        assertEquals(first, second);

        assertInstanceOf(
                BookResponse.class,
                second.content().getFirst()
        );

        Set<String> keys = redisTemplate.keys(
                "catalog:search::*"
        );

        assertNotNull(keys);

        assertEquals(1, keys.size());
    }

    @Test
    void shouldUseDifferentKeysForDifferentFilters() {

        search("clean", true);

        search("clean", false);

        Set<String> keys = redisTemplate.keys(
                "catalog:search::*"
        );

        assertNotNull(keys);

        assertEquals(2, keys.size());
    }

    @Test
    void shouldUseNewVersionAfterBookUpdate() {

        // Populate the cache using the current catalog version.
        BookResponse original =
                bookService.getBookById(bookId);

        var oldVersion =
                catalogVersionService.currentCacheVersion();

        String oldKey =
                redisCacheKey(oldVersion, bookId);

        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(oldKey)
                ),
                "Missing old cache key: " + oldKey
        );

        // Update inventory and advance the catalog version.
        bookService.updateBook(
                bookId,
                new UpdateBookRequest(
                        original.title(),
                        original.author(),
                        original.category(),
                        original.isbn(),
                        10
                )
        );

        var newVersion =
                catalogVersionService.currentCacheVersion();

        assertEquals(
                oldVersion.epoch(),
                newVersion.epoch()
        );

        assertEquals(
                oldVersion.version() + 1,
                newVersion.version()
        );

        String newKey =
                redisCacheKey(newVersion, bookId);

        assertNotEquals(oldKey, newKey);

        // Load the updated data into the new cache namespace.
        BookResponse updated =
                bookService.getBookById(bookId);

        assertEquals(10, updated.totalCopies());

        assertEquals(10, updated.availableCopies());

        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(newKey)
                ),
                "Missing new cache key: " + newKey
                        + ", existing keys: "
                        + redisTemplate.keys(
                        "catalog:details::*"
                )
        );

        assertEquals(
                updated,
                bookService.getBookById(bookId)
        );
    }

    @Test
    void shouldRefreshSearchResultsAfterStockChange() {

        var before = search("clean", true);

        assertEquals(1, before.totalElements());

        updateCopies(0);

        var after = search("clean", true);

        assertEquals(0, after.totalElements());

        var unavailable = search("clean", false);

        assertEquals(1, unavailable.totalElements());

        assertEquals(
                0,
                unavailable.content()
                        .getFirst()
                        .availableCopies()
        );
    }

    @Test
    void shouldExcludeDeletedBookFromCachedResults() {

        bookService.getBookById(bookId);

        assertEquals(
                1,
                search("clean", null).totalElements()
        );

        bookService.deleteBook(bookId);

        assertThrows(
                ResourceNotFoundException.class,
                () -> bookService.getBookById(bookId)
        );

        assertEquals(
                0,
                search("clean", null).totalElements()
        );
    }

    @Test
    void shouldRollbackVersionWithFailedTransaction() {

        long oldVersion =
                catalogVersionService.currentVersion();

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate
                        .executeWithoutResult(status -> {

                            updateCopies(10);

                            throw new IllegalStateException(
                                    "Simulated rollback"
                            );
                        })
        );

        assertEquals(
                oldVersion,
                catalogVersionService.currentVersion()
        );

        assertEquals(
                5,
                bookService.getBookById(bookId)
                        .availableCopies()
        );
    }

    @Test
    void shouldIgnoreStaleCacheEntryFromOldVersion() {

        long oldVersion =
                catalogVersionService.currentVersion();

        BookResponse oldResponse =
                bookService.getBookById(bookId);

        updateCopies(10);

        // Simulate a delayed old cache write.
        getCache("catalog:details").put(
                "v" + oldVersion + ":" + bookId,
                oldResponse
        );

        BookResponse current =
                bookService.getBookById(bookId);

        assertEquals(10, current.availableCopies());
    }

    private PageResponse<BookResponse> search(
            String title,
            Boolean available) {

        return bookService.searchBooks(
                new BookSearchRequest(
                        title,
                        null,
                        null,
                        available
                ),
                PageRequest.of(
                        0,
                        20,
                        Sort.by("id")
                )
        );
    }

    private void updateCopies(int copies) {

        bookService.updateBook(
                bookId,
                new UpdateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        ISBN,
                        copies
                )
        );
    }

    private Cache getCache(String name) {

        return Objects.requireNonNull(
                cacheManager.getCache(name)
        );
    }

    /**
     * Builds the logical Spring Cache key for a specific
     * catalog generation and version.
     */
    private String logicalCacheKey(
            CatalogVersionService.CatalogCacheVersion version,
            Long bookId) {

        return version.keyPrefix() + ":" + bookId;
    }

    /**
     * Builds the physical Redis key, including the cache prefix.
     */
    private String redisCacheKey(
            CatalogVersionService.CatalogCacheVersion version,
            Long bookId) {

        return "catalog:details::"
                + logicalCacheKey(version, bookId);
    }
}
