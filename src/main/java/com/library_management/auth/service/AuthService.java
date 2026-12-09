package com.library_management.auth.service;

import com.library_management.auth.dto.LoginRequest;
import com.library_management.auth.dto.TokenResponse;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
public class AuthService {
    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;

    public TokenResponse login(LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadCredentialsException("Invalid credentials");
        }
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.username(),
                        request.password()
                )
        );

        User user = userRepository
                .findByUsername(authentication.getName())
                .orElseThrow(()->
                        new BadCredentialsException("Invalid credentials"));

        return refreshTokenService.issueTokenPair(user);
    }
    public TokenResponse refresh(String refreshToken){
        return refreshTokenService.rotate(refreshToken);
    }

    public void logout(String jti, String username) {
        refreshTokenService.logout(jti, username);
    }
}
