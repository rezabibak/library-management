
package com.library_management.catalog.service;

import com.library_management.audit.service.AuditService;
import com.library_management.catalog.cache.CatalogCacheKeyFactory;
import com.library_management.catalog.cache.CatalogCachedReader;
import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.dto.UpdateBookRequest;
import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.mapper.BookMapper;
import com.library_management.catalog.repository.BookRepository;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import com.library_management.common.time.DatabaseClock;
import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationAllocationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class BookServiceTest {

    private static final String ISBN =
            "9780134685991";

    @Mock
    private BookRepository bookRepository;

    @Mock
    private CatalogVersionService catalogVersionService;

    @Mock
    private CatalogCacheKeyFactory cacheKeyFactory;

    @Mock
    private CatalogCachedReader cachedReader;

    @Mock
    private LoanRepository loanRepository;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private ReservationAllocationService reservationAllocationService;

    @Mock
    private DatabaseClock databaseClock;

    @Mock
    private AuditService auditService;

    @InjectMocks
    private BookService bookService;

    private CreateBookRequest createRequest() {

        return new CreateBookRequest(
                "Effective Java",
                "Joshua Bloch",
                "Programming",
                ISBN,
                5
        );
    }

    private Book createBook() {

        return new Book(
                "Effective Java",
                "Joshua Bloch",
                "Programming",
                ISBN,
                5
        );
    }

    @Test
    void shouldCreateBook() {

        when(bookRepository.saveAndFlush(
                any(Book.class)))
                .thenAnswer(
                        invocation ->
                                invocation.getArgument(0)
                );

        BookResponse response =
                bookService.createBook(createRequest());

        assertEquals(
                "Effective Java",
                response.title()
        );

        assertEquals(5, response.totalCopies());

        assertEquals(5, response.availableCopies());

        assertEquals(ISBN, response.isbn());
        verify(catalogVersionService).increment();
    }

    @Test
    void shouldRejectDuplicateIsbn() {

        when(bookRepository.existsByIsbn(ISBN))
                .thenReturn(true);

        assertThrows(
                ConflictException.class,
                () -> bookService.createBook(
                        createRequest()
                )
        );

        verify(bookRepository, never())
                .saveAndFlush(any(Book.class));
        verify(catalogVersionService, never()).increment();
    }

    @Test
    void shouldHandleDatabaseConstraintViolation() {

        when(bookRepository.saveAndFlush(
                any(Book.class)))
                .thenThrow(
                        new DataIntegrityViolationException(
                                "Duplicate ISBN"
                        )
                );

        assertThrows(
                ConflictException.class,
                () -> bookService.createBook(
                        createRequest()
                )
        );
    }

    @Test
    void shouldReturnBookById() {

        Book book = createBook();

        ReflectionTestUtils.setField(
                book,
                "id",
                1L
        );

        // Unit tests run without a real transaction,
        // so the service bypasses the shared Redis cache.
        when(bookRepository.findByIdAndDeletedFalse(1L))
                .thenReturn(Optional.of(book));

        BookResponse response =
                bookService.getBookById(1L);

        assertNotNull(response);

        assertEquals(1L, response.id());

        assertEquals(
                book.getTitle(),
                response.title()
        );

        assertEquals(
                book.getAvailableCopies(),
                response.availableCopies()
        );

        verify(bookRepository)
                .findByIdAndDeletedFalse(1L);

        // Verify that Redis is not used outside
        // a supported read-only transaction.
        verifyNoInteractions(
                catalogVersionService,
                cacheKeyFactory,
                cachedReader
        );
    }

    @Test
    void shouldRejectMissingOrDeletedBook() {

        // Missing and soft-deleted books must not
        // be returned by the direct repository query.
        when(bookRepository.findByIdAndDeletedFalse(1L))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> bookService.getBookById(1L)
        );

        verify(bookRepository)
                .findByIdAndDeletedFalse(1L);

        verifyNoInteractions(
                catalogVersionService,
                cacheKeyFactory,
                cachedReader
        );
    }

    @Test
    void shouldUpdateBookAndPreserveBorrowedCopies() {

        Book book = createBook();

        book.borrowCopy();

        book.borrowCopy();
        Instant now = Instant.parse(
                "2026-01-01T10:00:00Z"
        );

        when(databaseClock.now()).thenReturn(now);

        when(bookRepository
                .findActiveByIdForUpdate(1L))
                .thenReturn(Optional.of(book));

        UpdateBookRequest request =
                new UpdateBookRequest(
                        "Effective Java",
                        "Joshua Bloch",
                        "Software Engineering",
                        ISBN,
                        10
                );

        BookResponse response =
                bookService.updateBook(1L, request);

        assertEquals(10, response.totalCopies());

        assertEquals(8, response.availableCopies());

        assertEquals(
                "Software Engineering",
                response.category()
        );

        verify(bookRepository).flush();
        verify(catalogVersionService).increment();
        // Verify that inventory changes trigger queue allocation.
        verify(reservationAllocationService).rebalance(book, now);
    }

    @Test
    void shouldSoftDeleteBook() {

        Book book = createBook();

        when(bookRepository
                .findActiveByIdForUpdate(1L))
                .thenReturn(Optional.of(book));

        bookService.deleteBook(1L);

        assertTrue(book.isDeleted());

        assertNotNull(book.getDeletedAt());

        verify(bookRepository).flush();

        verify(bookRepository, never())
                .delete(any(Book.class));
        verify(catalogVersionService).increment();
    }

    @Test
    void shouldRejectDeletionWithBorrowedCopies() {

        Book book = createBook();

        book.borrowCopy();

        when(bookRepository
                .findActiveByIdForUpdate(1L))
                .thenReturn(Optional.of(book));

        assertThrows(
                ConflictException.class,
                () -> bookService.deleteBook(1L)
        );

        assertFalse(book.isDeleted());

        verify(bookRepository, never()).flush();
        verify(catalogVersionService, never()).increment();
    }

    @Test
    void shouldRejectDeletionWhenActiveLoanExists() {

        Book book = createBook();
        when(bookRepository
                .findActiveByIdForUpdate(1L))
                .thenReturn(Optional.of(book));

        when(loanRepository.existsByBookIdAndStatus(1L, LoanStatus.ACTIVE)).thenReturn(true);

        assertThrows(
                ConflictException.class,
                () -> bookService.deleteBook(1L)
        );

        assertFalse(book.isDeleted());

        verify(bookRepository, never()).flush();
        verify(catalogVersionService, never()).increment();
    }


    @Test
    void shouldRejectDeletionWhenActiveReservationExists() {

        Book book = createBook();

        when(bookRepository
                .findActiveByIdForUpdate(1L))
                .thenReturn(Optional.of(book));

        when(reservationRepository
                .existsByBookIdAndStatusIn(
                        1L,
                        List.of(
                                ReservationStatus.WAITING,
                                ReservationStatus.ALLOCATED
                        )
                ))
                .thenReturn(true);

        ConflictException exception = assertThrows(
                ConflictException.class,
                () -> bookService.deleteBook(1L)
        );

        assertEquals(
                "Book has active reservations",
                exception.getMessage()
        );

        assertFalse(book.isDeleted());

        verify(bookRepository, never()).flush();

        verify(catalogVersionService, never())
                .increment();
    }

}
