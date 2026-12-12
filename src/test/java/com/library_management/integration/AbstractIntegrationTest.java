
package com.library_management.integration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;

import java.security.KeyPair;
import java.security.KeyPairGenerator;

import java.util.Base64;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractIntegrationTest {

    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("library_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    protected static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379);

    private static final Path PUBLIC_KEY;

    private static final Path PRIVATE_KEY;

    @Autowired
    private JdbcTemplate cleanupJdbcTemplate;

    @Autowired
    private TransactionTemplate cleanupTransactionTemplate;

    static {

        POSTGRES.start();

        REDIS.start();

        try {

            KeyPairGenerator generator =
                    KeyPairGenerator.getInstance("RSA");

            generator.initialize(2048);

            KeyPair keyPair = generator.generateKeyPair();

            PUBLIC_KEY = writePem(
                    "PUBLIC KEY",
                    keyPair.getPublic().getEncoded()
            );

            PRIVATE_KEY = writePem(
                    "PRIVATE KEY",
                    keyPair.getPrivate().getEncoded()
            );

        } catch (Exception exception) {

            throw new IllegalStateException(
                    "Failed to generate test RSA keys",
                    exception
            );
        }
    }

    private static Path writePem(
            String type,
            byte[] encoded) throws Exception {

        String base64 = Base64
                .getMimeEncoder(64, new byte[]{'\n'})
                .encodeToString(encoded);

        String pem =
                "-----BEGIN " + type + "-----\n"
                        + base64
                        + "\n-----END " + type + "-----\n";

        Path file = Files.createTempFile(
                "library-test-key-",
                ".pem"
        );

        file.toFile().deleteOnExit();

        Files.writeString(file, pem);

        return file;
    }

    @DynamicPropertySource
    static void configureProperties(
            DynamicPropertyRegistry registry) {

        registry.add(
                "spring.datasource.url",
                POSTGRES::getJdbcUrl
        );

        registry.add(
                "spring.datasource.username",
                POSTGRES::getUsername
        );

        registry.add(
                "spring.datasource.password",
                POSTGRES::getPassword
        );

        registry.add(
                "spring.data.redis.host",
                REDIS::getHost
        );

        registry.add(
                "spring.data.redis.port",
                () -> REDIS.getMappedPort(6379)
        );

        registry.add(
                "app.bootstrap.admin.enabled",
                () -> false
        );

        registry.add(
                "app.jwt.public-key",
                () -> PUBLIC_KEY.toUri().toString()
        );

        registry.add(
                "app.jwt.private-key",
                () -> PRIVATE_KEY.toUri().toString()
        );

        registry.add(
                "app.jwt.access-token-ttl",
                () -> "15m"
        );

        registry.add(
                "app.jwt.refresh-token-ttl",
                () -> "7d"
        );


        registry.add(
                "app.jobs.enabled",
                () -> false
        );
    }


    /**
     * Resets business data between integration tests.
     *
     * This method must only be used against the isolated
     * Testcontainers database.
     */
    protected void resetBusinessData() {

        cleanupTransactionTemplate.executeWithoutResult(status -> {

            // Delete dependent records before their parent records.
            cleanupJdbcTemplate.update("DELETE FROM audit_logs");

            cleanupJdbcTemplate.update("DELETE FROM idempotency_records");

            cleanupJdbcTemplate.update("DELETE FROM reservations");

            cleanupJdbcTemplate.update("DELETE FROM loans");

            cleanupJdbcTemplate.update("DELETE FROM refresh_tokens");

            cleanupJdbcTemplate.update("DELETE FROM books");

            cleanupJdbcTemplate.update("DELETE FROM users");

            // Advance the catalog version so cached responses
            // from previous tests cannot be reused.
            cleanupJdbcTemplate.update(
                    """
                    UPDATE catalog_version
                    SET version = version + 1
                    WHERE id = 1
                    """
            );
        });
    }

}
