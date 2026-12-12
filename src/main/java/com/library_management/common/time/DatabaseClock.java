
package com.library_management.common.time;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;

@Component
@RequiredArgsConstructor
public class DatabaseClock {

    private final JdbcTemplate jdbcTemplate;

    public Instant now() {

        // Use a shared database clock to avoid time differences
        // between application instances.
        OffsetDateTime timestamp =
                jdbcTemplate.queryForObject(
                        "SELECT clock_timestamp()",
                        (rs, rowNum) -> rs.getObject(
                                1,
                                OffsetDateTime.class
                        )
                );

        if (timestamp == null) {

            throw new IllegalStateException(
                    "Failed to read database time"
            );
        }

        return timestamp.toInstant();
    }
}
