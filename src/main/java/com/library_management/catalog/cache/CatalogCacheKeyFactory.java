
package com.library_management.catalog.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.catalog.dto.BookSearchRequest;

import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class CatalogCacheKeyFactory {

    private final ObjectMapper objectMapper;

    public String details(long version, Long bookId) {

        return "v" + version + ":" + bookId;
    }

    public String search(
            long version,
            BookSearchRequest request,
            Pageable pageable) {

        List<List<String>> sortOrders =
                pageable.getSort()
                        .stream()
                        .map(order -> List.of(
                                order.getProperty(),
                                order.getDirection().name(),
                                Boolean.toString(
                                        order.isIgnoreCase()
                                ),
                                order.getNullHandling().name()
                        ))
                        .toList();

        List<Object> parameters = Arrays.asList(
                normalize(request.title()),
                normalize(request.author()),
                normalize(request.category()),
                request.available(),
                pageable.getPageNumber(),
                pageable.getPageSize(),
                sortOrders
        );

        try {

            byte[] serialized =
                    objectMapper.writeValueAsBytes(
                            parameters
                    );

            byte[] hash = MessageDigest
                    .getInstance("SHA-256")
                    .digest(serialized);

            return "v" + version + ":"
                    + HexFormat.of().formatHex(hash);

        } catch (
                JsonProcessingException
                | NoSuchAlgorithmException exception
        ) {

            throw new IllegalStateException(
                    "Failed to generate catalog cache key",
                    exception
            );
        }
    }

    private String normalize(String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return value.strip()
                .toLowerCase(Locale.ROOT);
    }
}
