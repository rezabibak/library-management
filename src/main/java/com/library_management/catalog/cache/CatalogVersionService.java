
package com.library_management.catalog.cache;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CatalogVersionService {

    private final JdbcTemplate jdbcTemplate;

    public long currentVersion() {

        Long version = jdbcTemplate.queryForObject(
                """
                SELECT version
                FROM catalog_version
                WHERE id = 1
                """,
                Long.class
        );

        if (version == null) {
            throw new IllegalStateException(
                    "Catalog version is missing"
            );
        }

        return version;
    }

    @Transactional(
            propagation = Propagation.MANDATORY
    )
    public void increment() {

        int updated = jdbcTemplate.update(
                """
                UPDATE catalog_version
                SET version = version + 1
                WHERE id = 1
                """
        );

        if (updated != 1) {
            throw new IllegalStateException(
                    "Failed to increment catalog version"
            );
        }
    }
}
