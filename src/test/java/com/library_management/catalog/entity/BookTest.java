
package com.library_management.catalog.entity;

import com.library_management.common.exception.ConflictException;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class BookTest {

    private Book createBook(int copies) {

        return new Book(
                "Effective Java",
                "Joshua Bloch",
                "Programming",
                "9780134685991",
                copies
        );
    }

    @Test
    void shouldInitializeAvailableCopies() {

        Book book = createBook(5);

        assertEquals(5, book.getTotalCopies());

        assertEquals(5, book.getAvailableCopies());

        assertTrue(book.isAvailable());
    }

    @Test
    void shouldRejectNegativeTotalCopies() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createBook(-1)
        );
    }

    @Test
    void shouldDecreaseAvailableCopiesWhenBorrowed() {

        Book book = createBook(5);

        book.borrowCopy();

        assertEquals(4, book.getAvailableCopies());

        assertEquals(5, book.getTotalCopies());
    }

    @Test
    void shouldRejectBorrowWhenNoCopiesAvailable() {

        Book book = createBook(1);

        book.borrowCopy();

        assertThrows(
                ConflictException.class,
                book::borrowCopy
        );

        assertEquals(0, book.getAvailableCopies());
    }

    @Test
    void shouldIncreaseAvailableCopiesWhenReturned() {

        Book book = createBook(5);

        book.borrowCopy();

        book.returnCopy();

        assertEquals(5, book.getAvailableCopies());
    }

    @Test
    void shouldRejectReturnWhenAllCopiesAvailable() {

        Book book = createBook(5);

        assertThrows(
                ConflictException.class,
                book::returnCopy
        );
    }

    @Test
    void shouldPreserveUnavailableCopiesWhenTotalIncreases() {

        Book book = createBook(5);

        book.borrowCopy();
        book.borrowCopy();

        book.updateTotalCopies(8);

        assertEquals(8, book.getTotalCopies());

        assertEquals(6, book.getAvailableCopies());
    }

    @Test
    void shouldPreserveUnavailableCopiesWhenTotalDecreases() {

        Book book = createBook(5);

        book.borrowCopy();
        book.borrowCopy();

        book.updateTotalCopies(3);

        assertEquals(3, book.getTotalCopies());

        assertEquals(1, book.getAvailableCopies());
    }

    @Test
    void shouldRejectTotalBelowUnavailableCopies() {

        Book book = createBook(5);

        book.borrowCopy();
        book.borrowCopy();

        assertThrows(
                ConflictException.class,
                () -> book.updateTotalCopies(1)
        );

        assertEquals(5, book.getTotalCopies());

        assertEquals(3, book.getAvailableCopies());
    }

    @Test
    void shouldSoftDeleteBookWhenAllCopiesAvailable() {

        Book book = createBook(5);

        Instant now =
                Instant.parse("2026-01-01T10:00:00Z");

        book.softDelete(now);

        assertTrue(book.isDeleted());

        assertEquals(now, book.getDeletedAt());

        assertFalse(book.isAvailable());
    }

    @Test
    void shouldRejectDeletionWhenCopyIsBorrowed() {

        Book book = createBook(5);

        book.borrowCopy();

        assertThrows(
                ConflictException.class,
                () -> book.softDelete(Instant.now())
        );

        assertFalse(book.isDeleted());
    }

    @Test
    void shouldRejectBorrowingDeletedBook() {

        Book book = createBook(5);

        book.softDelete(Instant.now());

        assertThrows(
                ConflictException.class,
                book::borrowCopy
        );
    }
}
