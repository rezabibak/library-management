package com.library_management.loan.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record BorrowRequest(

        @NotNull
        @Positive
        Long bookId

) {}