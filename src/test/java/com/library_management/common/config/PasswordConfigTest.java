package com.library_management.common.config;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

public class PasswordConfigTest {
    private final PasswordEncoder encoder = new PasswordConfig().passwordEncoder();

    @Test
    void shouldHashPassword(){
        String rawPassword = "TestPassword123";
        String encoded = encoder.encode(rawPassword);

        Assertions.assertNotEquals(rawPassword,encoded);
        Assertions.assertTrue(encoder.matches(rawPassword,encoded));
    }

    @Test
    void shouldRejectIncorrectPassword(){
        String encoded = encoder.encode("correct-password");

        Assertions.assertFalse(encoder.matches("wrong-password",encoded));
    }

    @Test

    void shouldGenerateDifferentHashesForSamePassword() {
        String password = "TestPassword123!";

        String first = encoder.encode(password);
        String second = encoder.encode(password);

        Assertions.assertNotEquals(first, second);

        Assertions.assertTrue(encoder.matches(password, first));
        Assertions.assertTrue(encoder.matches(password, second));
    }
}
