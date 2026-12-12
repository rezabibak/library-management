
package com.library_management.fine.mapper;

import com.library_management.fine.dto.FineResponse;
import com.library_management.loan.entity.Loan;

public final class FineMapper {

    private FineMapper() {
    }

    public static FineResponse toResponse(Loan loan) {

        // Expose fine-related information without
        // returning the persistence entity directly.
        return new FineResponse(
                loan.getId(),
                loan.getUser().getId(),
                loan.getBook().getId(),
                loan.getBook().getTitle(),
                loan.getStatus(),
                loan.getFineAmount(),
                loan.getFinePaidAt() != null,
                loan.getDueAt(),
                loan.getReturnedAt(),
                loan.getFinePaidAt()
        );
    }
}
