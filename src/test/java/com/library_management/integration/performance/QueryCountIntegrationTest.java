package com.library_management.integration.performance;

import com.library_management.catalog.dto.BookSearchRequest;
import com.library_management.catalog.service.BookService;
import com.library_management.fine.service.FineService;
import com.library_management.integration.AbstractIntegrationTest;
import com.library_management.loan.service.LoanService;
import com.library_management.reservation.service.ReservationService;
import com.library_management.user.service.UserService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.IntSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class QueryCountIntegrationTest extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private BookService books;
    @Autowired private LoanService loans;
    @Autowired private ReservationService reservations;
    @Autowired private FineService fines;
    @Autowired private UserService users;

    private long patronId;

    @BeforeEach
    void seedDistinctBooksAndFullPages() {
        resetBusinessData();
        patronId = jdbc.queryForObject("""
                INSERT INTO users (username,email,password_hash) VALUES ('query-patron','query-patron@example.test','unused-fixture')
                RETURNING id
                """, Long.class);
        jdbc.update("""
                INSERT INTO users (username,email,password_hash)
                SELECT 'query-user-' || n, 'query-user-' || n || '@example.test','unused-fixture'
                FROM generate_series(1,60) AS n
                """);
        jdbc.update("""
                INSERT INTO books (title,author,category,isbn,total_copies,available_copies)
                SELECT 'Query title ' || n,'Query author','Performance', LPAD(n::text,13,'0'),1,1
                FROM generate_series(1,60) AS n
                """);
        jdbc.update("""
                INSERT INTO loans (user_id,book_id,status,borrowed_at,due_at,returned_at,fine_amount)
                SELECT ?,id,'RETURNED',now()-interval '16 days',now()-interval '2 days',now()-interval '1 day',5
                FROM books
                """, patronId);
        jdbc.update("""
                INSERT INTO reservations (user_id,book_id,status,created_at,completed_at)
                SELECT ?,id,'CANCELLED',now()-interval '2 days',now()-interval '1 day' FROM books
                """, patronId);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10, 50})
    void readsFullPagesWithConstantHibernateStatementCounts(int size) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean wasEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            var page = PageRequest.of(0, size);
            // Measure a cold catalog response. Its JDBC epoch lookup is outside Hibernate statistics.
            measure(statistics, "book search", size, 2,
                    () -> books.searchBooks(new BookSearchRequest("Query title", null, null, null), page).content().size());
            measure(statistics, "loan history", size, 2, () -> loans.getMyLoans("query-patron", page).content().size());
            measure(statistics, "reservation history", size, 2,
                    () -> reservations.getMyReservations("query-patron", page).content().size());
            measure(statistics, "user fine history", size, 2,
                    () -> fines.getMyUnpaidFines("query-patron", page).content().size());
            measure(statistics, "librarian fine lookup", size, 3,
                    () -> fines.getUserUnpaidFines(patronId, page).content().size());
            measure(statistics, "user listing", size, 2, () -> users.getAllUsers(page).getNumberOfElements());
        } finally {
            statistics.setStatisticsEnabled(wasEnabled);
        }
    }

    private void measure(Statistics statistics, String operation, int size, int expected, IntSupplier request) {
        long before = statistics.getPrepareStatementCount();
        assertThat(request.getAsInt()).as(operation + " returned rows").isEqualTo(size);
        long statements = statistics.getPrepareStatementCount() - before;
        System.out.printf("%s (page size %d): %d Hibernate statements%n", operation, size, statements);
        assertThat(statements).as(operation + " prepared statements").isEqualTo(expected);
    }
}
