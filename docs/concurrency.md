
# Concurrency and Data Consistency

## Problem Statement

Multiple users may attempt to borrow the same book
at the same time.

Without appropriate concurrency control, two transactions
could read the same available copy count and both
attempt to create a loan.

The application must preserve inventory consistency
and enforce borrowing restrictions under concurrent access.

## Pessimistic Locking

The application uses pessimistic database row locks
for shared mutable business state.

JPA repositories use LockModeType.PESSIMISTIC_WRITE
for operations requiring exclusive access to a row.

PostgreSQL coordinates these locks across transactions
and application instances.

## Concurrent Borrowing

Consider a book with one available copy.

```mermaid
sequenceDiagram
    participant A as User A
    participant B as User B
    participant DB as PostgreSQL

    A->>DB: Lock user A
    B->>DB: Lock user B
    A->>DB: Lock book
    DB-->>A: Lock acquired
    B->>DB: Lock same book
    Note over B,DB: Wait for book lock
    A->>DB: Validate and decrement inventory
    A->>DB: Insert loan
    A->>DB: Commit
    DB-->>B: Lock acquired
    B->>DB: Read current inventory
    DB-->>B: Available copies = 0
    B->>DB: Rollback
```

For otherwise eligible users, one request succeeds
with HTTP 201 and the other receives HTTP 409.

The second transaction observes the committed inventory
after acquiring the book lock.

## User-Level Concurrency

Locking only the book would not protect user-level
borrowing restrictions across different books.

For example, a user with two active loans could attempt
to borrow two different books concurrently.

User-level locking serializes those borrowing operations
before the active loan count is evaluated.

This protects the maximum active loan restriction.

Administrative role and account status changes also
acquire the user row lock.

## Lock Ordering

Operations follow a consistent locking strategy.

```text
User
  -> Book
    -> Loan / Reservation
      -> Catalog version
```

Not every operation requires every lock.

Book-specific maintenance operations can begin with
the book lock when they do not acquire a user lock.

Idempotent operations reserve their scoped request key
before invoking the corresponding business service.

Catalog version updates occur near the end of
inventory-changing transactions.

Consistent lock ordering reduces deadlock risk, but
does not eliminate every possible database locking failure.

## Transaction Boundaries

Transactions are defined at the service layer.

A successful borrowing transaction can include:

1. User locking and eligibility validation
2. Book locking
3. Reservation rebalancing when required
4. Inventory allocation
5. Loan creation
6. Audit event insertion
7. Catalog version increment

When the request uses idempotency, the idempotency
record and successful response are committed within
the same enclosing transaction.

If an operation fails, its database changes are
rolled back.

## Database Constraints

Database constraints complement pessimistic locking.

The application uses:

- Inventory bounds
- Unique active loan constraints
- Unique active reservation constraints
- Valid state transition constraints
- Scoped idempotency uniqueness

These constraints protect data even if an application
validation path fails to reject an invalid operation.

## Idempotency

Borrowing and fine settlement require an Idempotency-Key.

The key is scoped to the authenticated actor and operation.

A request fingerprint is calculated from the request
payload.

A database uniqueness constraint prevents multiple
transactions from successfully reserving the same
scoped key.

```mermaid
flowchart TD
    A[Receive request] --> B[Calculate request fingerprint]
    B --> C[Try inserting scoped key]
    C --> D{New key?}
    D -->|Yes| E[Execute business operation]
    E --> F[Store successful status and response]
    F --> G[Commit transaction]
    D -->|No| H{Fingerprint matches?}
    H -->|Yes| I[Replay stored response]
    H -->|No| J[Return HTTP 409]
```

Successful duplicate requests replay the stored
HTTP status and JSON response body.

The replay indicator and request correlation header
may differ between HTTP requests.

Failed business operations roll back their idempotency
records and may be retried.

This design does not persist every failed response.

## Reservation Consistency

Reservation allocation is coordinated through the
book row lock.

The allocation service selects waiting reservations
in FIFO order and assigns available physical copies.

An allocated copy is not available to unrelated users.

When the reservation owner creates a loan, the
reservation transitions to FULFILLED without
decrementing inventory again.

Cancellation and expiration release allocated copies
and trigger another FIFO allocation pass.

## Cache Consistency

PostgreSQL remains the source of truth.

Redis cache keys contain a database generation
identifier and a transactional catalog version.

```text
catalog:details::<epoch>:v<version>:<bookId>
```

Catalog mutations advance the version in the same
database transaction as the inventory change.

```mermaid
sequenceDiagram
    participant W as Writer
    participant DB as PostgreSQL
    participant R as Reader
    participant C as Redis

    R->>DB: Read catalog version 10
    R->>C: Read cache key v10
    W->>DB: Update inventory
    W->>DB: Increment version to 11
    W->>DB: Commit
    R->>DB: Next transaction reads version 11
    R->>C: Read cache key v11
    C-->>R: Cache miss
    R->>DB: Read committed catalog data
    R->>C: Store cache key v11
```

An old reader may populate an old version after a
writer commits. However, new readers select keys
using the new committed catalog version.

Read-only REPEATABLE_READ transactions provide a
consistent snapshot for version and catalog data.

Cache access is bypassed inside incompatible
transactions to prevent publishing uncommitted data.

Old cache entries expire through TTL.

The shared catalog version row simplifies consistency
but serializes version increments and can become
a write contention point.

## Distributed Scheduled Jobs

The application uses ShedLock with PostgreSQL-backed
distributed locks.

Scheduled maintenance is divided into batches, with
individual records processed in separate transactions.

Business operations recheck their current state before
applying changes.

This supports repeated execution without duplicating
completed state transitions.

ShedLock lock durations must exceed the expected
execution time. If a job exceeds its maximum lock
duration, overlapping executions can become possible.

## Integration Testing

Concurrency tests use real PostgreSQL and Redis
containers rather than an in-memory database.

ExecutorService and CountDownLatch coordinate
concurrent request attempts.

Important assertions include:

- Exactly one successful loan for the last copy
- No negative inventory
- No duplicate active loans
- Enforcement of user-level borrowing restrictions
- Identical successful idempotency replay bodies
- Correct reservation ownership
- Correct inventory after rollback
- Correct cache version after committed mutations
- Single audit event for a replayed business operation

## Trade-offs

Pessimistic locking prioritizes consistency over
maximum write throughput.

Database-backed idempotency provides atomicity
with business changes but adds storage and locking costs.

Version-based caching avoids complex invalidation races
at the cost of broader cache invalidation.

Transactional audit logging guarantees consistency
with committed business changes but adds synchronous
database work.

The chosen architecture is designed for correctness
and maintainability within the scope of this project.

Performance claims require workload-specific
measurements and are not inferred solely from
passing functional tests.
