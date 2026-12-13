package com.library_management.user.service;

import com.library_management.audit.service.AuditService;
import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;
import com.library_management.user.dto.CreateUserRequest;
import com.library_management.user.dto.UserResponse;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuditService auditService;

    @InjectMocks
    private UserService userService;

    @Test
    void shouldCreateUserWithEncodedPassword() {

        CreateUserRequest request = new CreateUserRequest(
                "ali",
                "ali@example.com",
                "Password123!",
                Role.USER
        );

        when(passwordEncoder.encode(request.password()))
                .thenReturn("hashed-password");

        when(userRepository.saveAndFlush(any(User.class)))
                .thenAnswer(invocation -> {
                    User user = invocation.getArgument(0);

                    assertEquals(
                            "hashed-password",
                            user.getPasswordHash()
                    );

                    return user;
                });

        UserResponse response =
                userService.createUser(request);

        assertEquals("ali", response.username());
        assertEquals(Role.USER, response.role());

        verify(passwordEncoder).encode(request.password());

        verify(userRepository)
                .saveAndFlush(any(User.class));
    }

    @Test
    void shouldRejectDuplicateUsername() {

        CreateUserRequest request = new CreateUserRequest(
                "ali",
                "ali@example.com",
                "Password123!",
                Role.USER
        );

        when(userRepository.existsByUsername("ali"))
                .thenReturn(true);

        assertThrows(
                ConflictException.class,
                () -> userService.createUser(request)
        );

        verify(userRepository, never())
                .saveAndFlush(any(User.class));
    }

    @Test
    void shouldThrowExceptionWhenUserNotFound() {

        when(userRepository.findById(99L))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> userService.getUserById(99L)
        );
    }

    @Test
    void shouldUpdateUserRole() {

        User user = new User(
                "ali",
                "ali@example.com",
                "hashed-password",
                Role.USER
        );

        when(userRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(user));

        UserResponse response =
                userService.updateRole(1L, Role.LIBRARIAN);

        assertEquals(Role.LIBRARIAN, response.role());
        assertEquals(Role.LIBRARIAN, user.getRole());
    }
}
