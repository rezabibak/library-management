
package com.library_management.catalog.controller;

import com.library_management.common.web.PageRequests;
import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.dto.PageResponse;
import com.library_management.catalog.service.BookService;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;

import org.springframework.web.bind.annotation.*;

import java.util.Set;

@Tag(
        name = "Catalog",
        description = "Search and retrieve available library books"
)
@RestController
@RequestMapping("/api/v1/books")
@RequiredArgsConstructor
public class BookController {

    private final BookService bookService;

    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of(
                    "id",
                    "title",
                    "author",
                    "category",
                    "isbn",
                    "availableCopies",
                    "totalCopies",
                    "createdAt"
            );

    @GetMapping("/{id}")
    public BookResponse getBookById(
            @PathVariable Long id) {

        return bookService.getBookById(id);
    }

    @GetMapping
    public PageResponse<BookResponse> searchBooks(

            @Valid
            @ModelAttribute
            BookSearchRequest request,

            @PageableDefault(size = 20, sort = "id")
            Pageable pageable) {

        Pageable safePageable =
                sanitizePageable(pageable);

        return bookService.searchBooks(
                request,
                safePageable
        );
    }

    private Pageable sanitizePageable(Pageable pageable) {
        for (Sort.Order order : pageable.getSort()) {

            if (!ALLOWED_SORT_FIELDS.contains(
                    order.getProperty())) {

                throw new IllegalArgumentException(
                        "Invalid sort field"
                );
            }
        }

        Sort sort = pageable.getSort();

        if (sort.getOrderFor("id") == null) {
            sort = sort.and(
                    Sort.by("id").ascending()
            );
        }

        return PageRequests.checked(
                pageable.getPageNumber(),
                Math.min(pageable.getPageSize(), 100),
                sort
        );
    }
}
