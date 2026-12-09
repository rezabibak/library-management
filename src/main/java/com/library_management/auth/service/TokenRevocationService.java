package com.library_management.auth.service;

import com.library_management.auth.event.AccessTokenRevokedEvent;
import com.library_management.auth.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
@Slf4j
public class TokenRevocationService {
    private static final String KEY_PREFIX = "auth:revoked:";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    private final StringRedisTemplate redisTemplate;
    private final RefreshTokenRepository refreshTokenRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleTokenRevoked(AccessTokenRevokedEvent event){
        Duration ttl = Duration.between(
                Instant.now(),
                event.expireAt().plus(CLOCK_SKEW)
        );
        if (ttl.isNegative() || ttl.isZero()){
            return;
        }

        try {
            redisTemplate.opsForValue().set(
                    KEY_PREFIX + event.jti(),
                    "1",
                    ttl
            );
        }catch (DataAccessException exception){
            log.warn("Failed to cache token revocation in redis");
        }
    }

    public boolean isRevoked(String jti){
        if (jti ==null || jti.isBlank()){
            return true;
        }

        try {
            Boolean revoked = redisTemplate.hasKey(KEY_PREFIX + jti);
            if (Boolean.TRUE.equals(revoked)){
                return true;
            }
        }catch (DataAccessException exception){
            log.warn("Redis unavailable, checking token in PostgresSQL");
        }
        return !refreshTokenRepository.existsByAccessTokenJtiAndRevokedAtIsNull(jti);
    }
}
