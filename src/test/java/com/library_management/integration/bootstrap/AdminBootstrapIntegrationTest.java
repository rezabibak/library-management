package com.library_management.integration.bootstrap;

import com.library_management.common.config.AdminInitializer;
import com.library_management.integration.AbstractIntegrationTest;
import com.library_management.user.entity.Role;
import com.library_management.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class AdminBootstrapIntegrationTest extends AbstractIntegrationTest {

    private static final String USERNAME = "bootstrap-fixture";
    private static final String PASSWORD = "BootstrapFixture1!";

    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder encoder;

    @Test
    void bothStartupRunnersCanFinishWhenCreatingTheSameAdministrator() throws Exception {
        resetBusinessData();
        CyclicBarrier bothPassedTheLookup = new CyclicBarrier(2);
        PasswordEncoder synchronizedEncoder = new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                // Force both runners past the fast-path existence check before either inserts.
                try {
                    bothPassedTheLookup.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                } catch (BrokenBarrierException | TimeoutException exception) {
                    throw new AssertionError(exception);
                }
                return encoder.encode(rawPassword);
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return encoder.matches(rawPassword, encodedPassword);
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> initializer(synchronizedEncoder).run());
            var second = executor.submit(() -> initializer(synchronizedEncoder).run());
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }

        var account = users.findByUsername(USERNAME).orElseThrow();
        String hash = account.getPasswordHash();
        assertThat(users.count()).isEqualTo(1);
        assertThat(account.getRole()).isEqualTo(Role.ADMIN);
        assertThat(encoder.matches(PASSWORD, hash)).isTrue();
        initializer(encoder).run();
        assertThat(users.findByUsername(USERNAME).orElseThrow().getPasswordHash().equals(hash)).isTrue();
    }

    private AdminInitializer initializer(PasswordEncoder passwordEncoder) {
        var initializer = new AdminInitializer(users, passwordEncoder);
        ReflectionTestUtils.setField(initializer, "username", USERNAME);
        ReflectionTestUtils.setField(initializer, "email", "bootstrap-fixture@example.test");
        ReflectionTestUtils.setField(initializer, "password", PASSWORD);
        return initializer;
    }
}
