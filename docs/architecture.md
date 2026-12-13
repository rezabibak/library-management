
# Application Architecture

## Architecture Style

The system is implemented as a modular monolith.

Each business feature has its own package and separates
HTTP handling, business rules and persistence concerns.

This architecture keeps deployment simple while
maintaining explicit business module boundaries.

## Layered Design

```mermaid
flowchart TD
    Request[HTTP Request]
    Controller[Controller Layer]
    DTO[DTO Validation]
    Service[Service Layer]
    Domain[Domain Model]
    Repository[Repository Layer]
    Database[(PostgreSQL)]

    Request --> Controller
    Controller --> DTO
    DTO --> Service
    Service --> Domain
    Service --> Repository
    Repository --> Database
```

### Controller Layer

Controllers handle HTTP requests, request validation,
authentication context and response construction.

Business rules are delegated to services.

### Service Layer

Services coordinate business operations and define
transaction boundaries.

Cross-module operations such as returning a book and
allocating a reservation are coordinated within the
appropriate database transaction.

### Domain Layer

Domain entities enforce local state transition rules.

Examples include:

- Preventing negative book inventory
- Preventing duplicate loan returns
- Validating reservation state transitions
- Preventing duplicate fine settlement

### Repository Layer

Spring Data JPA repositories provide entity persistence.

JdbcTemplate is used for operations that benefit from
explicit SQL, including catalog version updates,
idempotency records, audit inserts and database time.

## Module Responsibilities

| Module | Responsibility |
|---|---|
| auth | Login, JWT issuance, rotation and revocation |
| user | User accounts and administrative changes |
| catalog | Inventory, book metadata, search and caching |
| loan | Borrowing rules and loan lifecycle |
| reservation | FIFO queue and allocated copies |
| fine | Overdue calculation and settlement |
| audit | Persistent business event history |
| job | Scheduled maintenance |
| common | Shared application infrastructure |

## Authentication Flow

```mermaid
sequenceDiagram
    participant C as Client
    participant A as Auth Controller
    participant S as Auth Service
    participant D as PostgreSQL

    C->>A: Username and password
    A->>S: Authenticate credentials
    S->>D: Retrieve user
    D-->>S: User account
    S->>S: Validate password
    S->>S: Generate signed access token
    S->>D: Store hashed refresh token
    S-->>C: Access and refresh tokens
```

Access tokens are signed using RSA keys.

Refresh tokens are generated using secure random values.
Only their hashes are persisted in the database.

During refresh token rotation, the old token is locked,
validated and revoked before the new token pair is issued.

Redis accelerates access token revocation checks.
PostgreSQL provides the authoritative fallback.

The current user role and account status are checked
during JWT authentication.

## Reservation Lifecycle

```mermaid
stateDiagram-v2
    [*] --> WAITING

    WAITING --> ALLOCATED: Copy becomes available
    WAITING --> CANCELLED: User cancels

    ALLOCATED --> FULFILLED: User borrows
    ALLOCATED --> EXPIRED: Deadline reached
    ALLOCATED --> CANCELLED: User cancels

    FULFILLED --> [*]
    EXPIRED --> [*]
    CANCELLED --> [*]
```

Waiting reservations are ordered by creation time
and reservation identifier.

When a copy becomes available, it is allocated to the
first waiting reservation.

An allocation expires after 24 hours unless fulfilled.

Expired or cancelled allocations release their held copy.
The allocation service then assigns available copies
to the next waiting reservations.

## Audit Logging

Sensitive business operations generate audit records.

Each record contains:

- Actor
- Actor type
- Action
- Resource type
- Resource identifier
- Event details
- Correlation identifier
- Timestamp

Audit records are inserted within the same database
transaction as the corresponding business operation.

If the transaction rolls back, its audit records are
rolled back as well.

System-generated operations use a SYSTEM actor.

## Scheduled Maintenance

The application performs two scheduled maintenance tasks:

1. Overdue fine recalculation
2. Reservation expiration processing

ShedLock coordinates job execution through PostgreSQL
so that multiple application instances do not normally
execute the same scheduled job concurrently.

Records are processed in bounded batches.

Individual records are handled in separate transactions
to limit the impact of processing failures.

Job executions produce correlation-aware logs and
Micrometer metrics.

## Observability

An HTTP filter establishes a correlation identifier
before Spring Security processes the request.

The identifier is propagated through MDC and included
in HTTP responses and audit records.

The MDC context is cleaned up when processing completes.

Scheduled jobs use their own correlation context.

## Deployment

```mermaid
flowchart TD
    Client[Local Client]

    subgraph Docker Network
        App[Spring Boot Application]
        DB[(PostgreSQL)]
        Redis[(Redis)]
    end

    Client --> App
    App --> DB
    App --> Redis
    DB --> PV[PostgreSQL Volume]
    Redis --> RV[Redis Volume]
    Keys[JWT Key Files] --> App
```

The runtime container uses a non-root identity.

JWT keys are mounted read-only and are excluded from
the Docker build context.

PostgreSQL and Redis use persistent named volumes.
