
package com.library_management.loan.loan;

import com.library_management.catalog.dto.CreateBookRequest;
import com.library_management.catalog.repository.BookRepository;
import com.library_management.catalog.service.BookService;

import com.library_management.auth.repository.RefreshTokenRepository;

import com.library_management.loan.dto.LoanResponse;
import com.library_management.loan.entity.LoanStatus;
import com.library_management.loan.repository.LoanRepository;
import com.library_management.loan.service.LoanService;

import com.library_management.reservation.repository.ReservationRepository;
import com.library_management.user.entity.Role;
import com.library_management.user.entity.User;
import com.library_management.user.repository.UserRepository;

import com.library_management.common.exception.ConflictException;
import com.library_management.common.exception.BusinessRuleException;

import com.library_management.integration.AbstractIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

class LoanConcurrencyIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private BookService bookService;

    @Autowired
    private LoanService loanService;

    @Autowired
    private ReservationRepository reservationRepository;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAllInBatch();
        loanRepository.deleteAllInBatch();

        refreshTokenRepository.deleteAllInBatch();

        userRepository.deleteAllInBatch();

        bookRepository.deleteAllInBatch();
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 10, 20, 50, 2, 10, 20, 50})
    void shouldAllowOnlyOneBorrowForLastCopy(int requestCount)
            throws Exception {

        Long bookId = createBook(
                "9780132350884",
                1
        );

        for (int i = 0; i < requestCount; i++) {
            createUser("borrower" + i);
        }

        // Warm Redis cache with the old stock.
        assertEquals(
                1,
                bookService.getBookById(bookId)
                        .availableCopies()
        );

        List<Integer> statuses = race(
                requestCount,
                index -> {

                    try {

                        loanService.borrow(
                                "borrower" + index,
                                bookId
                        );

                        return 201;

                    } catch (ConflictException exception) {

                        return 409;
                    }
                }
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 201)
                        .count()
        );

        assertEquals(
                requestCount - 1L,
                statuses.stream()
                        .filter(s -> s == 409)
                        .count()
        );

        assertEquals(1L, loanRepository.count());

        assertEquals(
                0,
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .getAvailableCopies()
        );

        // Cache must not return the old stock.
        assertEquals(
                0,
                bookService.getBookById(bookId)
                        .availableCopies()
        );
    }

    @Test
    void shouldPreventConcurrentDuplicateLoans()
            throws Exception {

        User user = createUser("borrower");

        Long bookId = createBook(
                "9780132350884",
                5
        );

        List<Integer> statuses = race(
                2,
                index -> {

                    try {

                        loanService.borrow(
                                user.getUsername(),
                                bookId
                        );

                        return 201;

                    } catch (ConflictException exception) {

                        return 409;
                    }
                }
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 201)
                        .count()
        );

        assertEquals(
                1L,
                loanRepository.countByUserIdAndStatus(
                        user.getId(),
                        LoanStatus.ACTIVE
                )
        );

        assertEquals(
                4,
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .getAvailableCopies()
        );
    }

    @Test
    void shouldPreventExceedingLoanLimitConcurrently()
            throws Exception {

        User user = createUser("borrower");

        Long firstBook = createBook(
                "9780132350884", 5
        );

        Long secondBook = createBook(
                "9780134685991", 5
        );

        Long thirdBook = createBook(
                "9780321349606", 5
        );

        Long fourthBook = createBook(
                "9780201633610", 5
        );

        loanService.borrow(
                user.getUsername(),
                firstBook
        );

        loanService.borrow(
                user.getUsername(),
                secondBook
        );

        List<Long> candidates =
                List.of(thirdBook, fourthBook);

        List<Integer> statuses = race(
                2,
                index -> {

                    try {

                        loanService.borrow(
                                user.getUsername(),
                                candidates.get(index)
                        );

                        return 201;

                    } catch (BusinessRuleException exception) {

                        return 422;
                    }
                }
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 201)
                        .count()
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 422)
                        .count()
        );

        assertEquals(
                3L,
                loanRepository.countByUserIdAndStatus(
                        user.getId(),
                        LoanStatus.ACTIVE
                )
        );
    }

    @Test
    void shouldAllowOnlyOneConcurrentReturn()
            throws Exception {

        User user = createUser("borrower");

        Long bookId = createBook(
                "9780132350884",
                1
        );

        LoanResponse loan = loanService.borrow(
                user.getUsername(),
                bookId
        );

        List<Integer> statuses = race(
                2,
                index -> {

                    try {

                        loanService.returnLoan(
                                loan.id()
                        );

                        return 200;

                    } catch (ConflictException exception) {

                        return 409;
                    }
                }
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 200)
                        .count()
        );

        assertEquals(
                1L,
                statuses.stream()
                        .filter(s -> s == 409)
                        .count()
        );

        assertEquals(
                LoanStatus.RETURNED,
                loanRepository.findById(loan.id())
                        .orElseThrow()
                        .getStatus()
        );

        assertEquals(
                1,
                bookRepository.findById(bookId)
                        .orElseThrow()
                        .getAvailableCopies()
        );

        assertEquals(
                1,
                bookService.getBookById(bookId)
                        .availableCopies()
        );
    }

    private User createUser(String username) {

        return userRepository.saveAndFlush(
                new User(
                        username,
                        username + "@example.com",
                        "unused-test-password-hash",
                        Role.USER
                )
        );
    }

    private Long createBook(
            String isbn,
            int copies) {

        return bookService.createBook(
                new CreateBookRequest(
                        "Test Book " + isbn,
                        "Test Author",
                        "Programming",
                        isbn,
                        copies
                )
        ).id();
    }

    private List<Integer> race(
            int requestCount,
            IntFunction<Integer> operation)
            throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(
                        requestCount
                );

        CountDownLatch ready =
                new CountDownLatch(requestCount);

        CountDownLatch start =
                new CountDownLatch(1);

        List<Future<Integer>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < requestCount; i++) {

                final int index = i;

                futures.add(
                        executor.submit(() -> {

                            ready.countDown();

                            start.await();

                            return operation.apply(index);
                        })
                );
            }

            assertTrue(
                    ready.await(
                            10,
                            TimeUnit.SECONDS
                    )
            );

            start.countDown();

            List<Integer> results =
                    new ArrayList<>();

            for (Future<Integer> future : futures) {

                results.add(
                        future.get(
                                30,
                                TimeUnit.SECONDS
                        )
                );
            }

            return results;

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }
}
