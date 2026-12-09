package com.library_management.user.service;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;
import com.library_management.user.dto.CreateUserRequest;
import com.library_management.user.dto.UserResponse;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.mapper.UserMapper;
import com.library_management.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public UserResponse createUser(CreateUserRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new ConflictException("Username already exists");
        }

        if (userRepository.existsByEmail(request.email())) {
            throw new ConflictException("email already exists");
        }

        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password must be exceed 72 bytes");
        }
        String passwordHash = passwordEncoder.encode(request.password());

        User user = new User(
                request.username(),
                request.email(),
                passwordHash,
                request.role()
        );
        try {
            User savedUser = userRepository.saveAndFlush(user);
            return UserMapper.toResponse(savedUser);
        } catch (DataIntegrityViolationException exception) {
            throw new ConflictException("User data conflicts with existing data or constraints");
        }
    }

    public UserResponse getUserById(Long id) {
        User user = findUser(id);
        return UserMapper.toResponse(user);
    }


    public Page<UserResponse> getAllUsers(Pageable pageable) {

        return userRepository.findAll(pageable)
                .map(UserMapper::toResponse);
    }

    @Transactional
    public UserResponse updateRole(Long id, Role role) {

        User user = findUser(id);

        user.setRole(role);

        userRepository.flush();

        return UserMapper.toResponse(user);
    }

    @Transactional
    public UserResponse updateStatus(Long id, boolean enabled) {

        User user = findUser(id);

        user.setEnabled(enabled);

        userRepository.flush();

        return UserMapper.toResponse(user);
    }

    private User findUser(Long id) {

        return userRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found with id: " + id
                        )
                );
    }
}
