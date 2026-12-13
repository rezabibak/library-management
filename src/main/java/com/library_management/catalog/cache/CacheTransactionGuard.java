package com.library_management.catalog.cache;

import org.springframework.transaction.support
        .TransactionSynchronizationManager;

public final class CacheTransactionGuard {

    private CacheTransactionGuard() {
    }

    public static boolean canUseCache() {

        // Only use shared cache entries from an actual
        // read-only transaction with a stable snapshot.
        return TransactionSynchronizationManager
                .isActualTransactionActive()

                && TransactionSynchronizationManager
                .isCurrentTransactionReadOnly()

                && Integer.valueOf(
                java.sql.Connection
                        .TRANSACTION_REPEATABLE_READ
        ).equals(
                TransactionSynchronizationManager
                        .getCurrentTransactionIsolationLevel()
        );
    }
}