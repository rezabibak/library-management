
package com.library_management.catalog.cache;

import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.dto.PageResponse;

import com.library_management.catalog.mapper.BookMapper;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.specification.BookSpecification;

import com.library_management.common.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import static com.library_management.common.config.CacheConfig.BOOK_DETAILS;
import static com.library_management.common.config.CacheConfig.BOOK_SEARCH;

@Service
@RequiredArgsConstructor
public class CatalogCachedReader {

    private final BookRepository bookRepository;

    @Cacheable(
            cacheNames = BOOK_DETAILS,
            key = "#p0"
    )
    public BookResponse getBook(
            String cacheKey,
            Long bookId) {

        return bookRepository
                .findByIdAndDeletedFalse(bookId)
                .map(BookMapper::toResponse)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Book not found with id: "
                                        + bookId
                        )
                );
    }

    @Cacheable(
            cacheNames = BOOK_SEARCH,
            key = "#p0"
    )
    public PageResponse<BookResponse> search(
            String cacheKey,
            BookSearchRequest request,
            Pageable pageable) {

        var result = bookRepository
                .findAll(
                        BookSpecification.search(request),
                        pageable
                )
                .map(BookMapper::toResponse);

        return PageResponse.from(result);
    }
}
