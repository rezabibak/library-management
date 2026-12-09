package com.library_management.auth.event;

import java.time.Instant;

public record AccessTokenRevokedEvent(
        String jti,
        Instant expireAt
) {
}
