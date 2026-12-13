package com.library_management.auth.service;

import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.entity.RefreshToken;
import com.library_management.auth.event.AccessTokenRevokedEvent;
import com.library_management.auth.repository.RefreshTokenRepository;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;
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
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final Duration refreshTokenTtl;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ApplicationEventPublisher eventPublisher;

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            JwtService jwtService,
            @Value("${app.jwt.refresh_token_ttl}") Duration refreshTokenTtl,
            ApplicationEventPublisher eventPublisher) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.refreshTokenTtl = refreshTokenTtl;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public TokenResponse issueTokenPair(String username) {
        // The account row serializes token issuance with administrative account changes.
        User user = userRepository.findByUsernameForUpdate(username).orElseThrow(this::invalidToken);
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

        User user = userRepository.findByIdForUpdate(currentToken.getUser().getId())
                .orElseThrow(this::invalidToken);
        Instant now = Instant.now();

        if (!user.isEnabled() || !currentToken.isValid(now)) {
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
