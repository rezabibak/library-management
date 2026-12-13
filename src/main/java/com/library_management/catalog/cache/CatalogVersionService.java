
package com.library_management.catalog.cache;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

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


    /**
     * Identifies a specific version of a catalog generation.
     */
    public record CatalogCacheVersion(
            UUID epoch,
            long version
    ) {

        public String keyPrefix() {

            return epoch + ":v" + version;
        }
    }

    public CatalogCacheVersion currentCacheVersion() {

        // Read the epoch and numeric version together
        // from the same PostgreSQL snapshot.
        CatalogCacheVersion result =
                jdbcTemplate.queryForObject(
                        """
                        SELECT cache_epoch, version
                        FROM catalog_version
                        WHERE id = 1
                        """,
                        (rs, rowNum) ->
                                new CatalogCacheVersion(
                                        rs.getObject(
                                                "cache_epoch",
                                                UUID.class
                                        ),
                                        rs.getLong("version")
                                )
                );

        if (result == null) {

            throw new IllegalStateException(
                    "Catalog version is missing"
            );
        }

        return result;
    }

}
