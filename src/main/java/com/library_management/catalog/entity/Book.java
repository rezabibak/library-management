package com.library_management.catalog.entity;

import com.library_management.common.exception.ConflictException;
import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "books")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Book {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(nullable = false, length = 255)
    private String author;

    @Column(nullable = false, length = 100)
    private String category;

    @Column(nullable = false, unique = true, length = 20)
    private String isbn;

    @Column(name = "total_copies", nullable = false)
    private int totalCopies;

    @Column(name = "available_copies", nullable = false)
    private int availableCopies;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "created_at", nullable = false,
            updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Book(
            String title,
            String author,
            String category,
            String isbn,
            int totalCopies) {

        if (totalCopies < 0) {
            throw new IllegalArgumentException(
                    "Total copies cannot be negative"
            );
        }

        this.title = title;
        this.author = author;
        this.category = category;
        this.isbn = isbn;
        this.totalCopies = totalCopies;
        this.availableCopies = totalCopies;
    }

    public boolean isAvailable() {

        return !deleted && availableCopies > 0;
    }

    public void borrowCopy() {

        ensureNotDeleted();

        if (availableCopies <= 0) {
            throw new ConflictException(
                    "No available copies"
            );
        }

        availableCopies--;
    }

    public void returnCopy() {

        ensureNotDeleted();

        if (availableCopies >= totalCopies) {
            throw new ConflictException(
                    "All copies are already available"
            );
        }

        availableCopies++;
    }

    public void updateTotalCopies(int newTotalCopies) {

        ensureNotDeleted();

        if (newTotalCopies < 0) {
            throw new IllegalArgumentException(
                    "Total copies cannot be negative"
            );
        }

        int unavailableCopies =
                totalCopies - availableCopies;

        if (newTotalCopies < unavailableCopies) {
            throw new ConflictException(
                    "Total copies cannot be less than "
                            + "unavailable copies"
            );
        }

        this.totalCopies = newTotalCopies;

        this.availableCopies =
                newTotalCopies - unavailableCopies;
    }

    public void updateDetails(
            String title,
            String author,
            String category,
            String isbn) {

        ensureNotDeleted();

        this.title = title;
        this.author = author;
        this.category = category;
        this.isbn = isbn;
    }

    public void softDelete(Instant now) {

        if (deleted) {
            return;
        }

        if (availableCopies != totalCopies) {
            throw new ConflictException(
                    "Book has unavailable copies"
            );
        }

        this.deleted = true;
        this.deletedAt = now;
    }

    private void ensureNotDeleted() {

        if (deleted) {
            throw new ConflictException(
                    "Book has been deleted"
            );
        }
    }

    @PrePersist
    protected void onCreate() {

        Instant now = Instant.now();

        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {

        this.updatedAt = Instant.now();
    }
}
