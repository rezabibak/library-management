package com.library_management.auth.service;

import com.library_management.auth.event.AccessTokenRevokedEvent;
import com.library_management.auth.repository.RefreshTokenRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class TokenRevocationServiceTest {

    private static final String JTI = "test-token-id";

    private static final String KEY =
            "auth:revoked:" + JTI;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private TokenRevocationService service;

    @Test
    void shouldRejectTokenFoundInRedis() {

        when(redisTemplate.hasKey(KEY))
                .thenReturn(true);

        assertTrue(service.isRevoked(JTI));

        verifyNoInteractions(refreshTokenRepository);
    }

    @Test
    void shouldAcceptActiveTokenFromDatabase() {

        when(redisTemplate.hasKey(KEY))
                .thenReturn(false);

        when(refreshTokenRepository
                .existsByAccessTokenJtiAndRevokedAtIsNull(JTI))
                .thenReturn(true);

        assertFalse(service.isRevoked(JTI));
    }

    @Test
    void shouldRejectRevokedOrUnknownTokenFromDatabase() {

        when(redisTemplate.hasKey(KEY))
                .thenReturn(false);

        when(refreshTokenRepository
                .existsByAccessTokenJtiAndRevokedAtIsNull(JTI))
                .thenReturn(false);

        assertTrue(service.isRevoked(JTI));
    }

    @Test
    void shouldCheckDatabaseWhenRedisIsUnavailable() {

        when(redisTemplate.hasKey(KEY))
                .thenThrow(
                        new RedisConnectionFailureException(
                                "Redis unavailable"
                        )
                );

        when(refreshTokenRepository
                .existsByAccessTokenJtiAndRevokedAtIsNull(JTI))
                .thenReturn(false);

        assertTrue(service.isRevoked(JTI));
    }

    @Test
    void shouldStoreRevocationWithPositiveTtl() {

        when(redisTemplate.opsForValue())
                .thenReturn(valueOperations);

        service.handleTokenRevoked(
                new AccessTokenRevokedEvent(
                        JTI,
                        Instant.now().plusSeconds(900)
                )
        );

        verify(valueOperations).set(
                eq(KEY),
                eq("1"),
                argThat((Duration ttl) ->
                        !ttl.isNegative() && !ttl.isZero()
                )
        );
    }

    @Test
    void shouldNotStoreAlreadyExpiredToken() {

        service.handleTokenRevoked(
                new AccessTokenRevokedEvent(
                        JTI,
                        Instant.now().minusSeconds(120)
                )
        );

        verifyNoInteractions(redisTemplate);
    }

    @Test
    void shouldRejectMissingJti() {

        assertTrue(service.isRevoked(null));

        verifyNoInteractions(
                redisTemplate,
                refreshTokenRepository
        );
    }
}
