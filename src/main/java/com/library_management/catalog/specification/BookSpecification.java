
package com.library_management.catalog.specification;

import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.entity.Book;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class BookSpecification {

    private BookSpecification() {
    }

    public static Specification<Book> search(
            BookSearchRequest request) {

        return (root, query, cb) -> {

            List<Predicate> predicates = new ArrayList<>();

            predicates.add(cb.isFalse(root.get("deleted")));

            if (hasText(request.title())) {
                predicates.add(
                        cb.like(cb.lower(root.<String>get("title")),
                                containsPattern(request.title()),
                                '\\'
                        )
                );
            }

            if (hasText(request.author())) {
                predicates.add(
                        cb.like(cb.lower(root.<String>get("author")),
                                containsPattern(request.author()),
                                '\\'
                        )
                );
            }

            if (hasText(request.category())) {
                predicates.add(
                        cb.equal(cb.lower(root.<String>get("category")),
                                normalize(request.category())
                        )
                );
            }

            if (request.available() != null) {
                if (request.available()) {
                    predicates.add(
                            cb.greaterThan(root.<Integer>get("availableCopies"), 0)
                    );

                } else {

                    predicates.add(cb.equal(root.get("availableCopies"), 0)
                    );
                }
            }

            return cb.and(
                    predicates.toArray(Predicate[]::new)
            );
        };
    }

    private static boolean hasText(String value) {

        return value != null && !value.isBlank();
    }

    private static String normalize(String value) {

        return value.strip()
                .toLowerCase(Locale.ROOT);
    }

    private static String containsPattern(String value) {

        String escaped = normalize(value)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");

        return "%" + escaped + "%";
    }
}
