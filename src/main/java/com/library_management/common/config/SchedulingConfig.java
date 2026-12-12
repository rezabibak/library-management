
package com.library_management.common.config;

import net.javacrumbs.shedlock.core.LockProvider;

import net.javacrumbs.shedlock.provider.jdbctemplate
        .JdbcTemplateLockProvider;

import net.javacrumbs.shedlock.spring.annotation
        .EnableSchedulerLock;

import org.springframework.boot.autoconfigure.condition
        .ConditionalOnProperty;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
@ConditionalOnProperty(
        name = "app.jobs.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SchedulingConfig {

    @Bean
    public LockProvider lockProvider(JdbcTemplate jdbcTemplate) {

        // Use PostgreSQL as the shared lock storage
        // for all application instances.
        return new JdbcTemplateLockProvider(

                JdbcTemplateLockProvider
                        .Configuration
                        .builder()

                        .withJdbcTemplate(jdbcTemplate)

                        // Use the database clock instead of
                        // relying on individual server clocks.
                        .usingDbTime()

                        .build()
        );
    }
}
