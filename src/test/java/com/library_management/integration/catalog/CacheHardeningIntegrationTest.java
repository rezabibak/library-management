
package com.library_management.integration.catalog;

import com.library_management.catalog.cache.CatalogVersionService;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.dto.UpdateBookRequest;

import com.library_management.catalog.service.BookService;

import com.library_management.integration.AbstractIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.data.redis.core.StringRedisTemplate;

import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class CacheHardeningIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private BookService bookService;

    @Autowired
    private CatalogVersionService catalogVersionService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private Long bookId;

    @BeforeEach
    void setUp() {

        resetBusinessData();

        bookId = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        5
                )
        ).id();
    }

    @Test
    void shouldNotCacheUncommittedBookData() {

        // Populate the cache with committed catalog data.
        assertEquals(
                5,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        long originalVersion =
                catalogVersionService.currentVersion();

        assertThrows(
                IllegalStateException.class,
                () -> transactionTemplate
                        .executeWithoutResult(status -> {

                            bookService.updateBook(
                                    bookId,
                                    updateRequest(10)
                            );

                            var uncommittedVersion =
                                    catalogVersionService
                                            .currentCacheVersion();

                            // The current transaction can see
                            // its own uncommitted changes.
                            assertEquals(
                                    10,
                                    bookService.getBookById(bookId)
                                            .availableCopies()
                            );

                            String key =
                                    "catalog:details::"
                                            + uncommittedVersion
                                            .keyPrefix()
                                            + ":"
                                            + bookId;

                            // Uncommitted data must never
                            // be published to the shared cache.
                            assertFalse(
                                    Boolean.TRUE.equals(
                                            redisTemplate.hasKey(key)
                                    )
                            );

                            throw new IllegalStateException(
                                    "Simulated rollback"
                            );
                        })
        );

        assertEquals(
                originalVersion,
                catalogVersionService.currentVersion()
        );

        assertEquals(
                5,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        // Reuse the next numeric version through a successful
        // update and verify that no rolled-back value survives.
        bookService.updateBook(
                bookId,
                updateRequest(7)
        );

        assertEquals(
                7,
                bookService.getBookById(bookId)
                        .availableCopies()
        );
    }

    @Test
    void shouldIgnoreCacheFromPreviousDatabaseGeneration() {

        assertEquals(
                5,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        var previous =
                catalogVersionService.currentCacheVersion();

        String previousKey =
                "catalog:details::"
                        + previous.keyPrefix()
                        + ":"
                        + bookId;

        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(previousKey)
                )
        );

        // Simulate a new database generation while Redis
        // still contains entries from the previous generation.
        transactionTemplate.executeWithoutResult(status -> {

            jdbcTemplate.update(
                    """
                    UPDATE books
                    SET total_copies = 8,
                        available_copies = 8
                    WHERE id = ?
                    """,
                    bookId
            );

            jdbcTemplate.update(
                    """
                    UPDATE catalog_version
                    SET cache_epoch = gen_random_uuid()
                    WHERE id = 1
                    """
            );
        });

        var current =
                catalogVersionService.currentCacheVersion();

        assertEquals(
                previous.version(),
                current.version()
        );

        assertNotEquals(
                previous.epoch(),
                current.epoch()
        );

        // The old Redis entry exists but must not be used.
        assertEquals(
                8,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        assertTrue(
                Boolean.TRUE.equals(
                        redisTemplate.hasKey(previousKey)
                )
        );
    }

    private UpdateBookRequest updateRequest(int copies) {

        return new UpdateBookRequest(
                "Clean Code",
                "Robert Martin",
                "Programming",
                "9780132350884",
                copies
        );
    }
}
