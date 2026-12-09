package com.library_management.auth.service;

import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.entity.RefreshToken;
import com.library_management.auth.event.AccessTokenRevokedEvent;
import com.library_management.auth.repository.RefreshTokenRepository;
import com.library_management.user.entity.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

@Service
public class RefreshTokenService {
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtService jwtService;
    private final Duration refreshTokenTtl;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ApplicationEventPublisher eventPublisher;

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            JwtService jwtService,
            @Value("${app.jwt.refresh_token_ttl}") Duration refreshTokenTtl,
            ApplicationEventPublisher eventPublisher) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtService = jwtService;
        this.refreshTokenTtl = refreshTokenTtl;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public TokenResponse issueTokenPair(User user) {
        if (!user.isEnabled()) {
            throw invalidToken();
        }
        return createTokenPair(user);
    }

    @Transactional
    public TokenResponse rotate(String rawRefreshToken) {
        String tokenHash = hashToken(rawRefreshToken);

        RefreshToken currentToken =
                refreshTokenRepository
                        .findByTokenHashForUpdate(tokenHash)
                        .orElseThrow(this::invalidToken);

        Instant now = Instant.now();

        if (!currentToken.isValid(now)) {
            throw invalidToken();
        }

        User user = currentToken.getUser();

        if (!user.isEnabled()) {
            throw invalidToken();
        }

        revokeToken(currentToken, now);
        return createTokenPair(user);
    }

    private TokenResponse createTokenPair(User user) {
        Jwt accessToken = jwtService.generateAccessToken(user);
        String rawRefreshToken = generateRandomToken();

        Instant now = Instant.now();

        RefreshToken refreshToken = new RefreshToken(
                user,
                hashToken(rawRefreshToken),
                accessToken.getId(),
                accessToken.getExpiresAt(),
                now,
                now.plus(refreshTokenTtl)
        );

        refreshTokenRepository.save(refreshToken);
        return new TokenResponse(
                accessToken.getTokenValue(),
                rawRefreshToken,
                "Bearer",
                jwtService.getAccessTokenTtlSeconds()
        );
    }

    private String generateRandomToken() {
        byte[] randomBytes = new byte[32];

        secureRandom.nextBytes(randomBytes);
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(randomBytes);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable",
                    exception);
        }
    }

    private BadCredentialsException invalidToken() {

        return new BadCredentialsException(
                "Invalid or expired refresh token"
        );
    }

    private void revokeToken(
            RefreshToken token,
            Instant now) {

        token.revoke(now);

        eventPublisher.publishEvent(
                new AccessTokenRevokedEvent(
                        token.getAccessTokenJti(),
                        token.getAccessTokenExpiresAt()
                )
        );
    }

    @Transactional
    public void logout(String jti, String username) {

        RefreshToken token =
                refreshTokenRepository
                        .findByAccessTokenJtiForUpdate(jti)
                        .orElseThrow(this::invalidToken);

        if (!token.getUser().getUsername().equals(username)) {
            throw invalidToken();
        }

        if (token.isRevoked()) {
            return;
        }

        revokeToken(token, Instant.now());
    }

}
