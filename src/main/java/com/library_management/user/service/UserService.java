package com.library_management.user.service;

import com.library_management.common.web.PageRequests;
import com.library_management.audit.entity.AuditAction;
import com.library_management.audit.entity.AuditResourceType;
import com.library_management.audit.service.AuditService;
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
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    // Restrict sorting to supported and safe user properties.
    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of(
                    "id",
                    "username",
                    "email",
                    "role",
                    "enabled",
                    "createdAt",
                    "updatedAt"
            );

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
            // Never include passwords or password hashes in audit details.
            auditService.record(
                    AuditAction.USER_CREATED,
                    AuditResourceType.USER,
                    savedUser.getId(),
                    Map.of(
                            "username", savedUser.getUsername(),
                            "role", savedUser.getRole().name(),
                            "enabled", savedUser.isEnabled()
                    )
            );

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

        Pageable safePageable = sanitizePageable(pageable);

        return userRepository.findAll(safePageable)
                .map(UserMapper::toResponse);
    }

    @Transactional
    public UserResponse updateRole(Long id, Role role) {

        User user = findUserForUpdate(id);

        Role previousRole = user.getRole();

        user.setRole(role);

        userRepository.flush();

        // Keep track of privilege changes for security investigations.
        if (previousRole != user.getRole()) {

            auditService.record(
                    AuditAction.USER_ROLE_CHANGED,
                    AuditResourceType.USER,
                    user.getId(),
                    Map.of(
                            "username", user.getUsername(),
                            "previousRole", previousRole.name(),
                            "newRole", user.getRole().name()
                    )
            );
        }

        return UserMapper.toResponse(user);
    }

    @Transactional
    public UserResponse updateStatus(Long id, boolean enabled) {

        User user = findUserForUpdate(id);

        boolean previousStatus = user.isEnabled();

        user.setEnabled(enabled);

        userRepository.flush();

        // Record actual account status changes only.
        if (previousStatus != user.isEnabled()) {

            auditService.record(
                    AuditAction.USER_STATUS_CHANGED,
                    AuditResourceType.USER,
                    user.getId(),
                    Map.of(
                            "username", user.getUsername(),
                            "previousEnabled", previousStatus,
                            "newEnabled", user.isEnabled()
                    )
            );
        }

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

    private User findUserForUpdate(Long id) {

        // Serialize administrative account changes
        // with borrowing and fine-related operations.
        return userRepository
                .findByIdForUpdate(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "User not found with id: " + id
                        )
                );
    }

    private Pageable sanitizePageable(Pageable pageable) {

        Sort sort = pageable.getSort();

        // Reject invalid properties before accessing the database.
        for (Sort.Order order : sort) {

            if (!ALLOWED_SORT_FIELDS.contains(order.getProperty())) {

                throw new IllegalArgumentException(
                        "Unsupported user sort field"
                );
            }
        }

        // Ensure stable ordering across paginated requests.
        if (sort.getOrderFor("id") == null) {
            sort = sort.and(Sort.by("id").ascending());
        }

        // Prevent clients from requesting excessively large pages.
        return PageRequests.checked(
                pageable.getPageNumber(),
                Math.min(pageable.getPageSize(), 100),
                sort
        );
    }
}
