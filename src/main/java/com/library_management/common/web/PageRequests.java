package com.library_management.common.web;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

public final class PageRequests {

    private PageRequests() {
    }

    public static PageRequest checked(int page, int size, Sort sort) {
        // Pageable uses a long offset, but JPA's setFirstResult accepts an int.
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid pagination parameters");
        }
        return PageRequest.of(page, size, sort);
    }
}
