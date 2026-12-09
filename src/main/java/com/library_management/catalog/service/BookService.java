
package com.library_management.catalog.service;

import com.library_management.catalog.dto.*;
import com.library_management.catalog.entity.Book;
import com.library_management.catalog.mapper.BookMapper;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.specification.BookSpecification;
import com.library_management.catalog.validation.IsbnUtils;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BookService {

    private final BookRepository bookRepository;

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

            Book savedBook =
                    bookRepository.saveAndFlush(book);

            return BookMapper.toResponse(savedBook);

        } catch (DataIntegrityViolationException exception) {

            throw new ConflictException(
                    "Book data conflicts with database constraints"
            );
        }
    }

    public BookResponse getBookById(Long id) {

        Book book = bookRepository
                .findByIdAndDeletedFalse(id)
                .orElseThrow(() -> bookNotFound(id));

        return BookMapper.toResponse(book);
    }

    public PageResponse<BookResponse> searchBooks(BookSearchRequest request, Pageable pageable) {

        Page<BookResponse> result = bookRepository
                .findAll(
                        BookSpecification.search(request),
                        pageable
                )
                .map(BookMapper::toResponse);

        return PageResponse.from(result);
    }

    @Transactional
    public BookResponse updateBook(
            Long id,
            UpdateBookRequest request) {

        Book book = findBookForUpdate(id);

        String isbn = IsbnUtils.normalize(
                request.isbn()
        );

        if (bookRepository.existsByIsbnAndIdNot(
                isbn, id)) {

            throw new ConflictException(
                    "ISBN already exists"
            );
        }

        book.updateTotalCopies(
                request.totalCopies()
        );

        book.updateDetails(
                request.title().strip(),
                request.author().strip(),
                request.category().strip(),
                isbn
        );

        try {

            bookRepository.flush();

            return BookMapper.toResponse(book);

        } catch (DataIntegrityViolationException exception) {

            throw new ConflictException(
                    "Book data conflicts with database constraints"
            );
        }
    }

    @Transactional
    public void deleteBook(Long id) {

        Book book = findBookForUpdate(id);

        book.softDelete(Instant.now());

        bookRepository.flush();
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
