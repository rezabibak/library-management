
package com.library_management.fine.controller;

import com.library_management.catalog.dto.PageResponse;

import com.library_management.fine.dto.FineResponse;
import com.library_management.fine.service.FineService;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@Tag(
        name = "Fines",
        description = "Personal outstanding fines. Requires USER role."
)
@RestController
@RequestMapping("/api/v1/fines")
@RequiredArgsConstructor
@PreAuthorize("hasRole('USER')")
public class FineController {

    private final FineService fineService;

    @GetMapping("/me")
    public PageResponse<FineResponse> getMyUnpaidFines(
            Principal principal,

            @RequestParam(defaultValue = "0")
            int page,

            @RequestParam(defaultValue = "20")
            int size) {

        if (page < 0 || size < 1 || size > 100) {

            throw new IllegalArgumentException(
                    "Invalid pagination parameters"
            );
        }

        // Use a stable secondary sort field
        // to keep pagination deterministic.
        var pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("dueAt"),
                        Sort.Order.desc("id")
                )
        );

        // Users can only inspect their own fines.
        return fineService.getMyUnpaidFines(
                principal.getName(),
                pageable
        );
    }
}
