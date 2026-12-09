
package com.library_management.catalog.service;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.dto.UpdateBookRequest;
import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.repository.BookRepository;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;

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

        when(bookRepository
                .findByIdAndDeletedFalse(1L))
                .thenReturn(
                        Optional.of(createBook())
                );

        BookResponse response =
                bookService.getBookById(1L);

        assertEquals(
                "Effective Java",
                response.title()
        );
    }

    @Test
    void shouldRejectMissingOrDeletedBook() {

        when(bookRepository
                .findByIdAndDeletedFalse(99L))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> bookService.getBookById(99L)
        );
    }

    @Test
    void shouldUpdateBookAndPreserveBorrowedCopies() {

        Book book = createBook();

        book.borrowCopy();

        book.borrowCopy();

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
    }
}
