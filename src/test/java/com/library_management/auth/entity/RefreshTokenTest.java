package com.library_management.auth.entity;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class RefreshTokenTest {

    private static final Instant NOW =
            Instant.parse("2026-01-01T10:00:00Z");

    private RefreshToken createToken() {

        User user = new User(
                "ali",
                "ali@example.com",
                "hashed-password",
                Role.USER
        );

        return new RefreshToken(
                user,
                "a".repeat(64),
                "550e8400-e29b-41d4-a716-446655440000",
                NOW.plusSeconds(900),
                NOW,
                NOW.plusSeconds(3600)
        );
    }

    @Test
    void shouldBeValidBeforeExpiration() {

        RefreshToken token = createToken();

        assertTrue(token.isValid(NOW));
    }

    @Test
    void shouldBeInvalidAfterExpiration() {

        RefreshToken token = createToken();

        assertFalse(
                token.isValid(NOW.plusSeconds(3601))
        );
    }

    @Test
    void shouldBeInvalidAtExpirationTime() {

        RefreshToken token = createToken();

        assertFalse(
                token.isValid(NOW.plusSeconds(3600))
        );
    }

    @Test
    void shouldBeInvalidAfterRevocation() {

        RefreshToken token = createToken();

        token.revoke(NOW.plusSeconds(10));

        assertTrue(token.isRevoked());

        assertFalse(
                token.isValid(NOW.plusSeconds(20))
        );
    }

    @Test
    void shouldPreserveFirstRevocationTime() {

        RefreshToken token = createToken();

        Instant firstRevocation = NOW.plusSeconds(10);

        token.revoke(firstRevocation);

        token.revoke(NOW.plusSeconds(20));

        assertEquals(
                firstRevocation,
                token.getRevokedAt()
        );
    }
}
