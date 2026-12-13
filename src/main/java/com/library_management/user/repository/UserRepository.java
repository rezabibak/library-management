package com.library_management.user.repository;

import com.library_management.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO users (username, email, password_hash, role)
            VALUES (:username, :email, :passwordHash, 'ADMIN')
            ON CONFLICT (username) DO NOTHING
            """, nativeQuery = true)
    int insertBootstrapAdmin(
            @Param("username") String username,
            @Param("email") String email,
            @Param("passwordHash") String passwordHash
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT u
        FROM User u
        WHERE u.id = :id
        """)
    Optional<User> findByIdForUpdate(
            @Param("id") Long id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT u
            FROM User u
            WHERE u.username = :username
            """)
    Optional<User> findByUsernameForUpdate(
            @Param("username") String username
    );
}
