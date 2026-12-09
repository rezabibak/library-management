
package com.library_management.auth.entity;

import com.library_management.user.entity.User;

import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "token_hash", nullable = false,
            unique = true, length = 64)
    private String tokenHash;

    @Column(name = "access_token_jti",
            nullable = false, unique = true, length = 36)
    private String accessTokenJti;

    @Column(name = "access_token_expires_at",
            nullable = false)
    private Instant accessTokenExpiresAt;

    @Column(name = "created_at", nullable = false,
            updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    public RefreshToken(
            User user,
            String tokenHash,
            String accessTokenJti,
            Instant accessTokenExpiresAt,
            Instant createdAt,
            Instant expiresAt) {

        this.user = user;
        this.tokenHash = tokenHash;
        this.accessTokenJti = accessTokenJti;
        this.accessTokenExpiresAt = accessTokenExpiresAt;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public boolean isValid(Instant now) {
        return !isRevoked() && !isExpired(now);
    }

    public void revoke(Instant now) {

        if (!isRevoked()) {
            this.revokedAt = now;
        }
    }
}
