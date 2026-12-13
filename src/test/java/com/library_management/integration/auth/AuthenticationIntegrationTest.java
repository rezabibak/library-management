
package com.library_management.integration.auth;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.RefreshTokenRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.repository.RefreshTokenRepository;
import com.library_management.integration.AbstractIntegrationTest;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.time.Instant;
import java.util.Objects;
import java.util.List;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationIntegrationTest
        extends AbstractIntegrationTest {

    private static final String PASSWORD =
            "TestPassword123!";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtEncoder jwtEncoder;

    @ParameterizedTest
    @ValueSource(strings = {"missing-expiration", "expired", "wrong-issuer", "missing-subject", "missing-id"})
    void shouldRejectSignedTokensWithInvalidClaims(String invalidClaim) {
        var existing = jwtDecoder.decode(login("admin").accessToken());
        var claims = JwtClaimsSet.builder()
                .claims(values -> values.putAll(existing.getClaims()));
        switch (invalidClaim) {
            case "missing-expiration" -> claims.claims(values -> values.remove("exp"));
            case "expired" -> claims.issuedAt(Instant.now().minusSeconds(180))
                    .expiresAt(Instant.now().minusSeconds(120));
            case "wrong-issuer" -> claims.issuer("another-issuer");
            case "missing-subject" -> claims.claims(values -> values.remove("sub"));
            case "missing-id" -> claims.claims(values -> values.remove("jti"));
            default -> throw new AssertionError(invalidClaim);
        }
        Jwt invalid = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build()));
        var response = getUsers(invalid.getTokenValue());
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertProblemJson(response);
    }

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAllInBatch();
        loanRepository.deleteAllInBatch();
        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        redisTemplate.execute(
                (org.springframework.data.redis.core.RedisCallback<Void>)
                        connection -> {
                            connection.serverCommands().flushDb();
                            return null;
                        }
        );

        String hash = passwordEncoder.encode(PASSWORD);

        userRepository.save(
                new User(
                        "admin",
                        "admin@example.com",
                        hash,
                        Role.ADMIN
                )
        );

        userRepository.save(
                new User(
                        "ali",
                        "ali@example.com",
                        hash,
                        Role.USER
                )
        );
    }

    @Test
    void shouldLoginSuccessfully() {

        TokenResponse tokens = login("admin");

        assertNotNull(tokens.accessToken());

        assertNotNull(tokens.refreshToken());

        assertEquals("Bearer", tokens.tokenType());

        assertEquals(900, tokens.expiresIn());

        assertEquals(1, refreshTokenRepository.count());
    }

    @Test
    void shouldRejectIncorrectPassword() {

        var response = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new LoginRequest(
                        "admin",
                        "incorrect-password"
                ),
                String.class
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                response.getStatusCode()
        );

        assertEquals(0, refreshTokenRepository.count());
    }

    @Test
    void shouldAllowAdminAccess() {

        TokenResponse tokens = login("admin");

        var response = getUsers(tokens.accessToken());

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );
    }

    @Test
    void shouldRejectNormalUserFromAdminEndpoint() {

        TokenResponse tokens = login("ali");

        var response = getUsers(tokens.accessToken());

        assertEquals(
                HttpStatus.FORBIDDEN,
                response.getStatusCode()
        );

        assertProblemJson(response);
    }

    @Test
    void shouldRejectUnauthenticatedRequest() {

        var response = restTemplate.getForEntity(
                "/api/v1/admin/users",
                String.class
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                response.getStatusCode()
        );

        assertProblemJson(response);
    }

    @Test
    void shouldRotateTokensAndRevokeOldOnes() {

        TokenResponse oldTokens = login("admin");

        var refreshResponse =
                refresh(oldTokens.refreshToken());

        assertEquals(
                HttpStatus.OK,
                refreshResponse.getStatusCode()
        );

        TokenResponse newTokens =
                Objects.requireNonNull(
                        refreshResponse.getBody()
                );

        assertNotEquals(
                oldTokens.accessToken(),
                newTokens.accessToken()
        );

        assertNotEquals(
                oldTokens.refreshToken(),
                newTokens.refreshToken()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                getUsers(oldTokens.accessToken())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                refresh(oldTokens.refreshToken())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.OK,
                getUsers(newTokens.accessToken())
                        .getStatusCode()
        );

        assertEquals(2, refreshTokenRepository.count());

        assertRevokedInRedis(oldTokens.accessToken());
    }

    @Test
    void shouldRevokeBothTokensOnLogout() {

        TokenResponse tokens = login("admin");

        var logoutResponse = restTemplate.exchange(
                "/api/v1/auth/logout",
                HttpMethod.POST,
                authenticatedRequest(tokens.accessToken()),
                Void.class
        );

        assertEquals(
                HttpStatus.NO_CONTENT,
                logoutResponse.getStatusCode()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                getUsers(tokens.accessToken())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                refresh(tokens.refreshToken())
                        .getStatusCode()
        );

        assertRevokedInRedis(tokens.accessToken());
    }

    @Test
    void shouldRejectAccessWhenAccountIsDisabled() {

        TokenResponse tokens = login("ali");

        User user = userRepository
                .findByUsername("ali")
                .orElseThrow();

        user.setEnabled(false);

        userRepository.saveAndFlush(user);

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                getUsers(tokens.accessToken())
                        .getStatusCode()
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                refresh(tokens.refreshToken())
                        .getStatusCode()
        );
    }

    @Test
    void shouldApplyRoleChangesImmediately() {

        TokenResponse tokens = login("admin");

        User admin = userRepository
                .findByUsername("admin")
                .orElseThrow();

        admin.setRole(Role.USER);

        userRepository.saveAndFlush(admin);

        assertEquals(
                HttpStatus.FORBIDDEN,
                getUsers(tokens.accessToken())
                        .getStatusCode()
        );
    }

    @Test
    void shouldAllowOnlyOneConcurrentRefresh()
            throws Exception {

        TokenResponse tokens = login("admin");

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);

        CountDownLatch start = new CountDownLatch(1);

        try {

            Future<Integer> first = executor.submit(() -> {

                ready.countDown();

                start.await();

                return refresh(tokens.refreshToken())
                        .getStatusCode()
                        .value();
            });

            Future<Integer> second = executor.submit(() -> {

                ready.countDown();

                start.await();

                return refresh(tokens.refreshToken())
                        .getStatusCode()
                        .value();
            });

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            start.countDown();

            List<Integer> statuses = List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            );

            long successCount = statuses.stream()
                    .filter(status -> status == 200)
                    .count();

            long unauthorizedCount = statuses.stream()
                    .filter(status -> status == 401)
                    .count();

            assertEquals(1, successCount);

            assertEquals(1, unauthorizedCount);

            assertEquals(2, refreshTokenRepository.count());

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    private TokenResponse login(String username) {

        var response = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new LoginRequest(username, PASSWORD),
                TokenResponse.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        return Objects.requireNonNull(
                response.getBody()
        );
    }

    private ResponseEntity<TokenResponse> refresh(
            String refreshToken) {

        return restTemplate.postForEntity(
                "/api/v1/auth/refresh",
                new RefreshTokenRequest(refreshToken),
                TokenResponse.class
        );
    }

    private ResponseEntity<String> getUsers(
            String accessToken) {

        return restTemplate.exchange(
                "/api/v1/admin/users",
                HttpMethod.GET,
                authenticatedRequest(accessToken),
                String.class
        );
    }

    private HttpEntity<Void> authenticatedRequest(
            String accessToken) {

        HttpHeaders headers = new HttpHeaders();

        headers.setBearerAuth(accessToken);

        return new HttpEntity<>(headers);
    }

    private void assertProblemJson(
            ResponseEntity<?> response) {

        MediaType contentType =
                response.getHeaders().getContentType();

        assertNotNull(contentType);

        assertTrue(
                MediaType.APPLICATION_PROBLEM_JSON
                        .isCompatibleWith(contentType)
        );
    }

    private void assertRevokedInRedis(
            String accessToken) {

        String jti = jwtDecoder
                .decode(accessToken)
                .getId();

        String key = "auth:revoked:" + jti;

        assertEquals(
                "1",
                redisTemplate.opsForValue().get(key)
        );

        Long ttl = redisTemplate.getExpire(
                key,
                TimeUnit.SECONDS
        );

        assertNotNull(ttl);

        assertTrue(ttl > 0);

        assertTrue(ttl <= 960);
    }
}
