package com.library_management.auth.controller;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.RefreshTokenRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.auth.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(
        name = "Authentication",
        description = "Login, token rotation and logout"
)
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(
            summary = "Authenticate a library member",
            description = """
                Validates the username and password and returns
                a JWT access token together with an opaque refresh token.
                """
    )
    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authService.login(request));
    }


    @Operation(
            summary = "Rotate the token pair",
            description = """
                Exchanges a valid refresh token for a new access
                and refresh token pair. The previous token pair
                is revoked.
                """
    )
    @PostMapping("/refresh")
    public ResponseEntity<TokenResponse> refresh(
            @Valid @RequestBody RefreshTokenRequest request) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(
                        authService.refresh(
                                request.refreshToken()
                        )
                );
    }

    @Operation(
            summary = "Revoke the current token pair",
            description = """
                Invalidates the current access token and its
                associated refresh token.
                """
    )
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal Jwt jwt) {

        authService.logout(
                jwt.getId(),
                jwt.getSubject()
        );

        return ResponseEntity.noContent().build();
    }

}
