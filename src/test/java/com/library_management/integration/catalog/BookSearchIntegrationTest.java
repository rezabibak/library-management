
package com.library_management.integration.catalog;

import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;
import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.reservation.repository.ReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class BookSearchIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private CatalogVersionService catalogVersionService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAllInBatch();
        loanRepository.deleteAllInBatch();
        bookRepository.deleteAllInBatch();

        Book cleanCode = new Book(
                "Clean Code",
                "Robert Martin",
                "Programming",
                "9780132350884",
                5
        );

        Book javaConcurrency = new Book(
                "Java Concurrency in Practice",
                "Brian Goetz",
                "Programming",
                "9780321349606",
                0
        );

        Book effectiveJava = new Book(
                "Effective Java",
                "Joshua Bloch",
                "Programming",
                "9780134685991",
                3
        );

        Book deletedBook = new Book(
                "Deleted Java Book",
                "Test Author",
                "Programming",
                "9780201633610",
                2
        );

        deletedBook.softDelete(Instant.now());

        bookRepository.saveAndFlush(cleanCode);
        bookRepository.saveAndFlush(javaConcurrency);
        bookRepository.saveAndFlush(effectiveJava);
        bookRepository.saveAndFlush(deletedBook);

        transactionTemplate.executeWithoutResult(
                status -> catalogVersionService.increment()
        );
    }

    @Test
    void shouldExcludeDeletedBooks() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, null, null, null
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(3, response.totalElements());

        assertFalse(
                response.content().stream()
                        .anyMatch(book ->
                                book.title().equals(
                                        "Deleted Java Book"
                                )
                        )
        );
    }

    @Test
    void shouldSearchTitleIgnoringCase() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        "JAVA", null, null, null
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(2, response.totalElements());

        assertTrue(
                response.content().stream()
                        .allMatch(book ->
                                book.title()
                                        .toLowerCase()
                                        .contains("java")
                        )
        );
    }

    @Test
    void shouldSearchByAuthor() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, "goetz", null, null
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(1, response.totalElements());

        assertEquals(
                "Brian Goetz",
                response.content().getFirst().author()
        );
    }

    @Test
    void shouldFilterCategoryIgnoringCase() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, null, "programming", null
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(3, response.totalElements());
    }

    @Test
    void shouldReturnAvailableBooks() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, null, null, true
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(2, response.totalElements());

        assertTrue(
                response.content().stream()
                        .allMatch(book ->
                                book.availableCopies() > 0
                        )
        );
    }

    @Test
    void shouldReturnUnavailableBooks() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, null, null, false
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(1, response.totalElements());

        assertEquals(
                0,
                response.content()
                        .getFirst()
                        .availableCopies()
        );
    }

    @Test
    void shouldCombineAllFilters() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        "java",
                        "bloch",
                        "programming",
                        true
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(1, response.totalElements());

        assertEquals(
                "Effective Java",
                response.content().getFirst().title()
        );
    }

    @Test
    void shouldPaginateAndSortBooks() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        null, null, null, null
                ),
                PageRequest.of(
                        0,
                        2,
                        Sort.by("title").ascending()
                )
        );

        assertEquals(2, response.content().size());

        assertEquals(3, response.totalElements());

        assertEquals(2, response.totalPages());

        assertEquals(
                "Clean Code",
                response.content().getFirst().title()
        );

        assertEquals(
                "Effective Java",
                response.content().get(1).title()
        );

        assertTrue(response.first());

        assertFalse(response.last());
    }

    @Test
    void shouldReturnEmptyPageWhenNothingMatches() {

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        "nonexistent-book",
                        null,
                        null,
                        null
                ),
                PageRequest.of(0, 20)
        );

        assertTrue(response.content().isEmpty());

        assertEquals(0, response.totalElements());
    }

    @Test
    void shouldTreatPercentAsLiteralCharacter() {

        bookRepository.saveAndFlush(
                new Book(
                        "100% Java",
                        "Test Author",
                        "Programming",
                        "9780804429573",
                        1
                )
        );

        var response = bookService.searchBooks(
                new BookSearchRequest(
                        "%", null, null, null
                ),
                PageRequest.of(0, 20)
        );

        assertEquals(1, response.totalElements());

        assertEquals(
                "100% Java",
                response.content().getFirst().title()
        );
    }
}
