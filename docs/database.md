
# Database Design

## Overview

PostgreSQL is the primary source of truth for the
application's business state.

The database schema is managed through Flyway migrations.

Hibernate validates the schema rather than creating
or modifying production tables automatically.

## Entity Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : owns
    USERS ||--o{ LOANS : borrows
    BOOKS ||--o{ LOANS : references
    USERS ||--o{ RESERVATIONS : creates
    BOOKS ||--o{ RESERVATIONS : references

    USERS {
        bigint id PK
        varchar username UK
        varchar email UK
        varchar password_hash
        varchar role
        boolean enabled
        timestamptz created_at
        timestamptz updated_at
    }

    REFRESH_TOKENS {
        bigint id PK
        bigint user_id FK
        varchar token_hash UK
        varchar access_token_jti UK
        timestamptz access_token_expires_at
        timestamptz created_at
        timestamptz expires_at
        timestamptz revoked_at
    }

    BOOKS {
        bigint id PK
        varchar title
        varchar author
        varchar category
        varchar isbn UK
        int total_copies
        int available_copies
        boolean deleted
        timestamptz deleted_at
        timestamptz created_at
        timestamptz updated_at
    }

    LOANS {
        bigint id PK
        bigint user_id FK
        bigint book_id FK
        varchar status
        timestamptz borrowed_at
        timestamptz due_at
        timestamptz returned_at
        decimal fine_amount
        timestamptz fine_paid_at
    }

    RESERVATIONS {
        bigint id PK
        bigint user_id FK
        bigint book_id FK
        varchar status
        timestamptz created_at
        timestamptz allocated_at
        timestamptz expires_at
        timestamptz completed_at
    }

    IDEMPOTENCY_RECORDS {
        bigint id PK
        varchar actor
        varchar operation
        varchar idempotency_key
        varchar request_hash
        int response_status
        text response_body
        timestamptz created_at
        timestamptz completed_at
    }

    CATALOG_VERSION {
        int id PK
        bigint version
        uuid cache_epoch
    }

    AUDIT_LOGS {
        bigint id PK
        varchar actor
        varchar actor_type
        varchar action
        varchar resource_type
        bigint resource_id
        jsonb details
        varchar correlation_id
        timestamptz created_at
    }

    SHEDLOCK {
        varchar name PK
        timestamp lock_until
        timestamp locked_at
        varchar locked_by
    }
```

## Table Responsibilities

| Table | Responsibility |
|---|---|
| users | User accounts, credentials and roles |
| refresh_tokens | Refresh token lifecycle and access token identifiers |
| books | Catalog metadata and physical copy inventory |
| loans | Loan history and associated fine information |
| reservations | FIFO reservation queue and allocation lifecycle |
| idempotency_records | Request deduplication and response replay |
| catalog_version | Transactional cache generation and version |
| audit_logs | Business event history |
| shedlock | Distributed scheduled job coordination |

Fine information is stored as part of the corresponding
loan rather than in a separate fine table.

Audit resources are represented using resource type
and resource identifier instead of foreign keys.

## Database Constraints

Database constraints provide an additional layer of
protection beyond application-level validation.

Important constraints include:

- Unique usernames and email addresses
- Unique normalized ISBNs
- Non-negative total and available copy counts
- Available copies cannot exceed total copies
- Valid loan status and return timestamps
- Valid reservation state transitions
- Non-negative fine amounts
- Unique active loan per user and book
- Unique active reservation per user and book
- Unique scoped idempotency keys

## Indexing Strategy

Indexes are designed around frequently executed queries.

### Book Search

Book search uses PostgreSQL trigram indexes for
case-insensitive title and author filtering.

Category and availability indexes support catalog
filtering.

Partial indexes exclude soft-deleted books where
appropriate.

### Loan Queries

Loan indexes support:

- Active loan lookup
- Overdue loan processing
- User loan history
- Outstanding fine lookup
- Active loan existence checks

### Reservation Queries

Reservation indexes support:

- FIFO queue ordering
- Active reservation lookup
- Allocation expiration processing
- User reservation history

### Audit Queries

Audit indexes support lookups by:

- Resource type and resource identifier
- Actor
- Timestamp
- Correlation identifier

## Database Migrations

| Migration | Purpose |
|---|---|
| V1 | Create users |
| V2 | Create refresh tokens |
| V3 | Create books |
| V4 | Optimize book search |
| V5 | Create catalog version |
| V6 | Create loans |
| V7 | Create idempotency records |
| V8 | Create reservations |
| V9 | Create ShedLock table |
| V10 | Create audit logs |
| V11 | Add catalog cache generation |

Applied migrations should not be modified.

Schema changes must be introduced through new
versioned migrations.

## Inventory Invariant

```text
total_copies =
    available_copies
    + active_loans
    + allocated_reservations
```

The application maintains this cross-table invariant
through transactional business operations and row locks.

Local inventory bounds are enforced directly by
database constraints.

The following diagnostic query identifies books whose
inventory does not satisfy the invariant:

```sql
WITH active_loans AS (
    SELECT book_id, COUNT(*) AS loan_count
    FROM loans
    WHERE status = 'ACTIVE'
    GROUP BY book_id
),
allocated_reservations AS (
    SELECT book_id, COUNT(*) AS reservation_count
    FROM reservations
    WHERE status = 'ALLOCATED'
    GROUP BY book_id
)
SELECT
    b.id,
    b.title,
    b.total_copies,
    b.available_copies,
    COALESCE(l.loan_count, 0) AS active_loans,
    COALESCE(r.reservation_count, 0) AS allocated_reservations
FROM books b
LEFT JOIN active_loans l
    ON l.book_id = b.id
LEFT JOIN allocated_reservations r
    ON r.book_id = b.id
WHERE b.total_copies <>
    b.available_copies
    + COALESCE(l.loan_count, 0)
    + COALESCE(r.reservation_count, 0);
```

A consistent database should return no rows.

## Soft Deletion

Books are soft-deleted to preserve historical
relationships with loans and reservations.

Deletion is rejected when a book has active loans
or active reservations.

Soft-deleted books are excluded from normal catalog
queries.

## Time Handling

Business timestamps are represented using Instant
and PostgreSQL timestamp with time zone columns.

Database time is used for time-sensitive reservation
allocation and expiration operations to reduce
clock differences between application instances.
