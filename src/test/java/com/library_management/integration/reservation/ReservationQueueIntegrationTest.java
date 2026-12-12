
package com.library_management.integration.reservation;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.catalog.cache.CatalogVersionService;
import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.ResourceNotFoundException;

import com.library_management.integration.AbstractIntegrationTest;

import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.entity.ReservationStatus;
import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.reservation.service.ReservationService;

import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class ReservationQueueIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private LoanService loanService;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private CatalogVersionService catalogVersionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long bookId;

    @BeforeEach
    void setUp() {

        // Remove dependent records before deleting
        // users and books to satisfy foreign key constraints.
        jdbcTemplate.update(
                "DELETE FROM idempotency_records"
        );

        reservationRepository.deleteAllInBatch();

        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();

        createUser("borrower");
        createUser("ali");
        createUser("reza");
        createUser("sara");

        bookId = bookService.createBook(
                new CreateBookRequest(
                        "Clean Code",
                        "Robert Martin",
                        "Programming",
                        "9780132350884",
                        1
                )
        ).id();

        // Borrow the only available copy so that
        // other users can join the reservation queue.
        loanService.borrow("borrower", bookId);
    }

    @Test
    void shouldCreateWaitingReservation() {

        long originalVersion =
                catalogVersionService.currentVersion();

        var response = reservationService
                .createReservation("ali", bookId);

        assertEquals(
                ReservationStatus.WAITING,
                response.status()
        );

        assertEquals(
                1L,
                response.queuePosition()
        );

        assertNull(response.allocatedAt());

        assertNull(response.expiresAt());

        assertEquals(
                1L,
                reservationRepository.count()
        );

        // Waiting reservations do not consume copies.
        assertEquals(0, availableCopies());

        // The catalog has not changed.
        assertEquals(
                originalVersion,
                catalogVersionService.currentVersion()
        );
    }

    @Test
    void shouldMaintainFifoQueueOrder() {

        var first = reservationService
                .createReservation("ali", bookId);

        var second = reservationService
                .createReservation("reza", bookId);

        var third = reservationService
                .createReservation("sara", bookId);

        assertEquals(1L, first.queuePosition());

        assertEquals(2L, second.queuePosition());

        assertEquals(3L, third.queuePosition());
    }

    @Test
    void shouldRejectDuplicateActiveReservation() {

        reservationService.createReservation(
                "ali",
                bookId
        );

        assertThrows(
                ConflictException.class,
                () -> reservationService
                        .createReservation(
                                "ali",
                                bookId
                        )
        );

        assertEquals(
                1L,
                reservationRepository.count()
        );
    }

    @Test
    void shouldRejectReservationForAvailableBook() {

        Long availableBookId =
                bookService.createBook(
                        new CreateBookRequest(
                                "Effective Java",
                                "Joshua Bloch",
                                "Programming",
                                "9780134685991",
                                5
                        )
                ).id();

        assertThrows(
                ConflictException.class,
                () -> reservationService
                        .createReservation(
                                "ali",
                                availableBookId
                        )
        );

        assertEquals(
                0L,
                reservationRepository.count()
        );
    }

    @Test
    void shouldRejectReservationForAlreadyBorrowedBook() {

        // The current borrower already holds this book.
        assertThrows(
                ConflictException.class,
                () -> reservationService
                        .createReservation(
                                "borrower",
                                bookId
                        )
        );

        assertEquals(
                0L,
                reservationRepository.count()
        );
    }

    @Test
    void shouldUpdateQueuePositionsAfterCancellation() {

        var first = reservationService
                .createReservation("ali", bookId);

        var second = reservationService
                .createReservation("reza", bookId);

        var third = reservationService
                .createReservation("sara", bookId);

        reservationService.cancelReservation(
                "ali",
                first.id()
        );

        var updatedSecond = reservationService
                .getReservation(
                        "reza",
                        second.id()
                );

        var updatedThird = reservationService
                .getReservation(
                        "sara",
                        third.id()
                );

        assertEquals(
                1L,
                updatedSecond.queuePosition()
        );

        assertEquals(
                2L,
                updatedThird.queuePosition()
        );

        var cancelled = reservationService
                .getReservation(
                        "ali",
                        first.id()
                );

        assertEquals(
                ReservationStatus.CANCELLED,
                cancelled.status()
        );

        assertNull(cancelled.queuePosition());

        // Cancellation must preserve historical records.
        assertEquals(
                3L,
                reservationRepository.count()
        );

        assertEquals(0, availableCopies());
    }

    @Test
    void shouldAllowNewReservationAfterCancellation() {

        var original = reservationService
                .createReservation("ali", bookId);

        reservationService.cancelReservation(
                "ali",
                original.id()
        );

        var newReservation = reservationService
                .createReservation("ali", bookId);

        assertNotEquals(
                original.id(),
                newReservation.id()
        );

        assertEquals(
                ReservationStatus.WAITING,
                newReservation.status()
        );

        assertEquals(
                2L,
                reservationRepository.count()
        );
    }

    @Test
    void shouldPreventAccessToOtherUsersReservation() {

        var reservation = reservationService
                .createReservation("ali", bookId);

        // Reza must not be able to read or cancel
        // a reservation owned by Ali.
        assertThrows(
                ResourceNotFoundException.class,
                () -> reservationService
                        .getReservation(
                                "reza",
                                reservation.id()
                        )
        );

        assertThrows(
                ResourceNotFoundException.class,
                () -> reservationService
                        .cancelReservation(
                                "reza",
                                reservation.id()
                        )
        );

        assertEquals(
                ReservationStatus.WAITING,
                reservationRepository
                        .findById(reservation.id())
                        .orElseThrow()
                        .getStatus()
        );
    }

    @Test
    void shouldReturnOnlyCurrentUsersReservations() {

        reservationService.createReservation(
                "ali",
                bookId
        );

        reservationService.createReservation(
                "reza",
                bookId
        );

        var response = reservationService
                .getMyReservations(
                        "ali",
                        PageRequest.of(0, 20)
                );

        Long aliId = userRepository
                .findByUsername("ali")
                .orElseThrow()
                .getId();

        assertEquals(
                1L,
                response.totalElements()
        );

        assertEquals(
                aliId,
                response.content()
                        .getFirst()
                        .userId()
        );
    }

    @Test
    void shouldPreventConcurrentDuplicateReservations()
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready =
                new CountDownLatch(2);

        CountDownLatch start =
                new CountDownLatch(1);

        try {

            Callable<Integer> task = () -> {

                // Synchronize the start of both workers
                // to simulate simultaneous requests.
                ready.countDown();

                start.await();

                try {

                    reservationService
                            .createReservation(
                                    "ali",
                                    bookId
                            );

                    return 201;

                } catch (ConflictException exception) {

                    return 409;
                }
            };

            Future<Integer> first =
                    executor.submit(task);

            Future<Integer> second =
                    executor.submit(task);

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            List<Integer> results = List.of(
                    first.get(
                            30,
                            TimeUnit.SECONDS
                    ),
                    second.get(
                            30,
                            TimeUnit.SECONDS
                    )
            );

            assertEquals(
                    1L,
                    results.stream()
                            .filter(status ->
                                    status == 201
                            )
                            .count()
            );

            assertEquals(
                    1L,
                    results.stream()
                            .filter(status ->
                                    status == 409
                            )
                            .count()
            );

            // Only one reservation should be persisted.
            assertEquals(
                    1L,
                    reservationRepository.count()
            );

            assertEquals(0, availableCopies());

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    private void createUser(String username) {

        userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        "unused-test-password-hash",
                        Role.USER
                )
        );
    }

    private int availableCopies() {

        return bookRepository.findById(bookId)
                .orElseThrow()
                .getAvailableCopies();
    }
}
