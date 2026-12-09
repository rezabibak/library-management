package com.library_management.common.security;

import com.library_management.auth.service.TokenRevocationService;
import com.library_management.user.repository.UserRepository;
import org.springframework.core.convert.converter.Converter;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.Nullable;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class JwtUserAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final UserRepository userRepository;
    private final TokenRevocationService tokenRevocationService;


    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        if (tokenRevocationService.isRevoked(jwt.getId())) {
            throw new InvalidBearerTokenException(
                    "Access token is revoked"
            );
        }

        var user = userRepository
                .findByUsername(jwt.getSubject())
                .orElseThrow(() ->
                        new InvalidBearerTokenException(
                                "Invalid access token"
                        )
                );

        if (!user.isEnabled()) {
            throw new InvalidBearerTokenException(
                    "Invalid access token"
            );
        }

        var authorities = List.of(
                new SimpleGrantedAuthority(
                        "ROLE_" + user.getRole().name()
                )
        );

        return new JwtAuthenticationToken(
                jwt,
                authorities,
                user.getUsername()
        );
    }
}