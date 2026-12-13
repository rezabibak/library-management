
package com.library_management.catalog.service;

import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
import com.library_management.catalog.cache.CacheTransactionGuard;
import com.library_management.catalog.cache.CatalogCacheKeyFactory;
import com.library_management.catalog.cache.CatalogCachedReader;
import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.dto.*;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.mapper.BookMapper;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.specification.BookSpecification;
import com.library_management.catalog.validation.IsbnUtils;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import com.library_management.common.time.DatabaseClock;
import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationAllocationService;
import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BookService {

    private final BookRepository bookRepository;
    private final CatalogVersionService catalogVersionService;
    private final CatalogCacheKeyFactory cacheKeyFactory;
    private final CatalogCachedReader cachedReader;
    private final LoanRepository loanRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationAllocationService reservationAllocationService;
    private final DatabaseClock databaseClock;
    private final AuditService auditService;

    @Transactional
    public BookResponse createBook(
            CreateBookRequest request) {

        String isbn = IsbnUtils.normalize(
                request.isbn()
        );

        if (bookRepository.existsByIsbn(isbn)) {

            throw new ConflictException(
                    "ISBN already exists"
            );
        }

        Book book = new Book(
                request.title().strip(),
                request.author().strip(),
                request.category().strip(),
                isbn,
                request.totalCopies()
        );

        try {

            Book savedBook = bookRepository.saveAndFlush(book);
            // Record administrative changes to the book catalog.
            auditService.record(
                    AuditAction.BOOK_CREATED,
                    AuditResourceType.BOOK,
                    savedBook.getId(),
                    Map.of(
                            "isbn", savedBook.getIsbn(),
                            "title", savedBook.getTitle(),
                            "totalCopies", savedBook.getTotalCopies()
                    )
            );
            catalogVersionService.increment();

            return BookMapper.toResponse(savedBook);

        } catch (DataIntegrityViolationException exception) {
            throw new ConflictException(
                    "Book data conflicts with database constraints"
            );
        }
    }


    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public BookResponse getBookById(Long id) {

        // Avoid publishing uncommitted data to Redis
        // when this method joins a write transaction.
        if (!CacheTransactionGuard.canUseCache()) {

            return bookRepository
                    .findByIdAndDeletedFalse(id)
                    .map(BookMapper::toResponse)
                    .orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Book not found with id: " + id
                            )
                    );
        }

        var version = catalogVersionService.currentCacheVersion();

        // The epoch prevents cache collisions when a database
        // is recreated while Redis retains its previous data.
        String cacheKey =
                version.epoch()
                        + ":"
                        + cacheKeyFactory.details(
                        version.version(),
                        id
                );

        return cachedReader.getBook(
                cacheKey,
                id
        );
    }


    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public PageResponse<BookResponse> searchBooks(
            BookSearchRequest request,
            Pageable pageable) {

        // Bypass Redis when the current transaction
        // cannot provide a safe catalog snapshot.
        if (!CacheTransactionGuard.canUseCache()) {

            var result = bookRepository
                    .findAll(
                            BookSpecification.search(request),
                            pageable
                    )
                    .map(BookMapper::toResponse);

            return PageResponse.from(result);
        }

        var version = catalogVersionService.currentCacheVersion();

        String cacheKey = version.epoch()
                + ":"
                + cacheKeyFactory.search(
                version.version(),
                request,
                pageable
        );

        return cachedReader.search(
                cacheKey,
                request,
                pageable
        );
    }


    @Transactional
    public BookResponse updateBook(Long id, UpdateBookRequest request) {
        Book book = findBookForUpdate(id);
        String isbn = IsbnUtils.normalize(request.isbn());

        if (bookRepository.existsByIsbnAndIdNot(isbn, id)) {
            throw new ConflictException("ISBN already exists");
        }

        int previousTotalCopies = book.getTotalCopies();

        String previousTitle = book.getTitle();

        // Preserve copies currently held by active loans
        // and allocated reservations.
        book.updateTotalCopies(request.totalCopies());

        book.updateDetails(
                request.title().strip(),
                request.author().strip(),
                request.category().strip(),
                isbn
        );

        try {

            // Newly added copies must be offered to waiting
            // reservations before becoming generally available.
            reservationAllocationService.rebalance(
                    book,
                    databaseClock.now()
            );

            bookRepository.flush();


            // Preserve selected before-and-after values to make
            // administrative inventory changes traceable.
            auditService.record(
                    AuditAction.BOOK_UPDATED,
                    AuditResourceType.BOOK,
                    id,
                    Map.of(
                            "previousTitle", previousTitle,
                            "newTitle", book.getTitle(),
                            "previousTotalCopies", previousTotalCopies,
                            "newTotalCopies", book.getTotalCopies(),
                            "availableCopies", book.getAvailableCopies()
                    )
            );


            catalogVersionService.increment();

            return BookMapper.toResponse(book);

        } catch (DataIntegrityViolationException exception) {

            throw new ConflictException("Book data conflicts with database constraints");
        }
    }


    @Transactional
    public void deleteBook(Long id) {

        Book book = findBookForUpdate(id);

        if (loanRepository.existsByBookIdAndStatus(
                id,
                LoanStatus.ACTIVE)) {

            throw new ConflictException(
                    "Book has active loans"
            );
        }

        if (reservationRepository.existsByBookIdAndStatusIn(
                id,
                List.of(
                        ReservationStatus.WAITING,
                        ReservationStatus.ALLOCATED
                ))) {

            throw new ConflictException(
                    "Book has active reservations"
            );
        }

        book.softDelete(Instant.now());

        bookRepository.flush();

        // Soft deletion preserves both the book and its audit history.
        auditService.record(
                AuditAction.BOOK_DELETED,
                AuditResourceType.BOOK,
                id,
                Map.of(
                        "isbn", book.getIsbn(),
                        "title", book.getTitle()
                )
        );

        catalogVersionService.increment();
    }


    private Book findBookForUpdate(Long id) {

        return bookRepository
                .findActiveByIdForUpdate(id)
                .orElseThrow(() -> bookNotFound(id));
    }

    private ResourceNotFoundException bookNotFound(
            Long id) {

        return new ResourceNotFoundException(
                "Book not found with id: " + id
        );
    }
}
