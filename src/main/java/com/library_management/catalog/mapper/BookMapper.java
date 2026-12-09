package com.library_management.catalog.mapper;

import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.entity.Book;

public class BookMapper {
    public BookMapper() {
    }

    public static BookResponse toResponse(Book book) {
        return new BookResponse(
                book.getId(),
                book.getTitle(),
                book.getAuthor(),
                book.getCategory(),
                book.getIsbn(),
                book.getTotalCopies(),
                book.getAvailableCopies(),
                book.isAvailable(),
                book.getCreatedAt(),
                book.getUpdatedAt()
        );
    }
}
