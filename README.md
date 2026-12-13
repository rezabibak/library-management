
# Library Management System

A RESTful library management backend built with Java 21,
Spring Boot, PostgreSQL, and Redis.

The application manages library users, book inventory,
loans, FIFO reservations, and overdue fines, with a focus
on transactional consistency, concurrent request handling,
security, and maintainability.

## Features

### Authentication and Authorization

- RSA-signed JWT access tokens
- Refresh token rotation
- Access token revocation using Redis
- Database-backed revocation fallback
- BCrypt password hashing
- Role-based access control
- Administrative user management

### Book Catalog

- Book creation, modification, and soft deletion
- ISBN normalization and validation
- Dynamic filtering using JPA Specifications
- Pagination and sorting
- PostgreSQL search indexes
- Version-based Redis caching

### Loan Management

- Thread-safe borrowing and returning
- Pessimistic database locking
- Maximum of three active loans per user
- Outstanding fine and overdue loan restrictions
- Prevention of duplicate active loans
- Transactional inventory management
- Idempotent borrowing requests

### Reservations

- FIFO reservation queue
- Automatic allocation of returned books
- 24-hour allocation deadline
- Automatic expiration processing
- Reservation cancellation and ownership validation
- Conversion of allocated reservations into loans

### Fine Management

- Automatic overdue fine calculation
- Daily scheduled fine recalculation
- Librarian-controlled fine settlement
- Idempotent fine payment requests

### Observability

- Transactional audit logging
- HTTP correlation IDs
- MDC-based application logging
- Distributed scheduled jobs using ShedLock
- Spring Boot Actuator
- Liveness and readiness probes
- Micrometer application and job metrics

## Technology Stack

| Technology | Purpose |
|---|---|
| Java 21 | Programming language |
| Spring Boot 3.5 | Application framework |
| Spring MVC | REST API |
| Spring Security | Authentication and authorization |
| Spring Data JPA | Persistence |
| Hibernate | ORM |
| PostgreSQL 16 | Primary database |
| Redis 7 | Caching and token revocation |
| Flyway | Database migrations |
| ShedLock | Distributed scheduled job locking |
| Springdoc OpenAPI | API documentation |
| Micrometer | Application metrics |
| JUnit 5 | Automated testing |
| Mockito | Unit testing |
| Testcontainers | Integration testing |
| Maven | Build and dependency management |
| Docker Compose | Local deployment |

## Architecture

The application follows a modular monolith architecture
organized around business features.

```mermaid
flowchart TD
    Client[REST Client / Swagger UI]
    Filter[Correlation ID Filter]
    Security[Spring Security and JWT]
    Controller[REST Controllers]
    Service[Business Services]
    Repository[Repositories]
    DB[(PostgreSQL)]
    Cache[(Redis)]
    Scheduler[Scheduled Jobs]
    Audit[Audit Service]

    Client --> Filter
    Filter --> Security
    Security --> Controller
    Controller --> Service
    Service --> Repository
    Repository --> DB
    Service --> Cache
    Security --> Cache
    Security --> DB
    Service --> Audit
    Audit --> DB
    Scheduler --> Service
```

Business rules are implemented in service and domain
classes rather than REST controllers.

PostgreSQL is the authoritative source of business data.
Redis is used to accelerate reads and token revocation
checks.

For more details, see:

- [Architecture documentation](docs/architecture.md)
- [Database design](docs/database.md)
- [Concurrency and consistency](docs/concurrency.md)

## Project Structure

```text
src/main/java/com/library_management/
├── auth/          Authentication and token lifecycle
├── user/          User and role management
├── catalog/       Books, search and caching
├── loan/          Borrowing and returning
├── reservation/   FIFO reservation management
├── fine/          Fine calculation and settlement
├── audit/         Transactional audit history
├── job/           Distributed scheduled maintenance
└── common/        Shared infrastructure and configuration
```

## Getting Started

### Prerequisites

For Docker-based execution:

- Docker Engine or Docker Desktop
- Docker Compose v2
- OpenSSL
- Bash or a compatible environment for key generation

For local development:

- Java 21
- Maven 3.9+
- Docker for integration tests and infrastructure

### 1. Configure the Environment

Copy the provided environment template:

```bash
cp .env.example .env
```

Replace the example database and administrator passwords
with secure local values.

On Linux, determine the current user's UID and GID:

```bash
id -u
id -g
```

Set `APP_UID` and `APP_GID` in `.env` accordingly.

The application container must run with a non-root identity
that can read the mounted JWT keys.

For first-time administrator creation, configure:

```dotenv
ADMIN_BOOTSTRAP_ENABLED=true
ADMIN_USERNAME=admin
ADMIN_EMAIL=admin@library.local
ADMIN_PASSWORD=your-secure-admin-password
```

Do not commit the `.env` file.

### 2. Generate JWT Keys

```bash
bash scripts/generate-keys.sh
```

The script generates an RSA key pair in the `keys/`
directory without overwriting existing keys.

Private keys must never be committed to version control.

### 3. Start the Application

```bash
docker compose up --build -d
```

Check container status:

```bash
docker compose ps
```

View application logs:

```bash
docker compose logs -f app
```

Flyway automatically applies database migrations during
application startup. Hibernate validates the database schema.

### 4. Verify Application Health

```bash
curl http://localhost:8080/actuator/health/readiness
```

Expected response when all dependencies are healthy:

```json
{
  "status": "UP"
}
```

### 5. Disable Administrator Bootstrap

After the initial administrator has been created successfully,
update `.env`:

```dotenv
ADMIN_BOOTSTRAP_ENABLED=false
ADMIN_PASSWORD=
```

Recreate the application container:

```bash
docker compose up -d app
```

The existing administrator remains stored in PostgreSQL.

## API Documentation

Swagger UI:

http://localhost:8080/swagger-ui/index.html

OpenAPI specification:

http://localhost:8080/v3/api-docs

The default host port is 8080 and can be changed through
the environment configuration.

### Authentication

Authenticate using:

```http
POST /api/v1/auth/login
Content-Type: application/json
```

Example request:

```json
{
  "username": "admin",
  "password": "your-password"
}
```

The response contains an access token and a refresh token.

Protected endpoints require:

```http
Authorization: Bearer <access-token>
```

For Swagger UI, use the Authorize button and enter the
access token without the Bearer prefix.

### User Roles

| Role | Responsibilities |
|---|---|
| USER | Borrow books, manage personal reservations, view personal loans and fines |
| LIBRARIAN | Register loans, return books and settle fines |
| ADMIN | Manage books, users, roles and operational metrics |

### Main API Endpoints

| Method | Endpoint | Access |
|---|---|---|
| POST | /api/v1/auth/login | Public |
| POST | /api/v1/auth/refresh | Public |
| POST | /api/v1/auth/logout | Authenticated |
| GET | /api/v1/books | Authenticated |
| GET | /api/v1/books/{id} | Authenticated |
| POST | /api/v1/admin/books | ADMIN |
| PUT | /api/v1/admin/books/{id} | ADMIN |
| DELETE | /api/v1/admin/books/{id} | ADMIN |
| POST | /api/v1/admin/users | ADMIN |
| GET | /api/v1/admin/users | ADMIN |
| GET | /api/v1/admin/users/{id} | ADMIN |
| PATCH | /api/v1/admin/users/{id}/role | ADMIN |
| PATCH | /api/v1/admin/users/{id}/status | ADMIN |
| POST | /api/v1/loans | USER |
| GET | /api/v1/loans/me | USER |
| POST | /api/v1/librarian/loans | LIBRARIAN |
| POST | /api/v1/librarian/loans/{id}/return | LIBRARIAN |
| POST | /api/v1/reservations | USER |
| GET | /api/v1/reservations/me | USER |
| GET | /api/v1/reservations/{id} | USER |
| DELETE | /api/v1/reservations/{id} | USER |
| GET | /api/v1/fines/me | USER |
| GET | /api/v1/librarian/fines/users/{userId} | LIBRARIAN |
| POST | /api/v1/librarian/fines/{loanId}/pay | LIBRARIAN |

Consult the generated OpenAPI specification for request
schemas, response schemas and supported query parameters.

## Example: Borrowing a Book

```http
POST /api/v1/loans
Authorization: Bearer <access-token>
Content-Type: application/json
Idempotency-Key: borrow-request-001
X-Correlation-ID: library-request-001
```

```json
{
  "bookId": 1
}
```

A successful request returns HTTP 201.

Reusing the same idempotency key and request payload
replays the previously successful response without
creating another loan.

A different payload with the same scoped key is rejected
with HTTP 409.

## Concurrency Control

The application uses PostgreSQL pessimistic row locking
to serialize operations affecting shared inventory.

Borrowing locks the user before locking the book.

Database constraints provide an additional layer of
protection against invalid inventory and duplicate
active loans.

For a book with one available copy, concurrent borrowing
requests from otherwise eligible users must not create
multiple loans for that copy.

See [Concurrency and consistency](docs/concurrency.md)
for the locking strategy and transaction boundaries.

## Inventory Consistency

The following invariant must hold after committed
business operations:

```text
Total copies =
    Available copies
    + Active loans
    + Allocated reservations
```

An allocated reservation consumes one available copy.
Fulfilling that reservation creates a loan without
decrementing the inventory a second time.

## Redis Caching

The application caches book details and catalog searches.

Cache keys contain:

- Database generation identifier
- Transactional catalog version
- Resource identifier or search fingerprint

Catalog mutations increment the version in the same
PostgreSQL transaction as the business operation.

Old cache entries become unreachable through the new
version and expire according to their configured TTL.

Shared cache access is bypassed when a transaction
cannot provide a safe read-only snapshot.

## Error Handling

The API uses Problem Details responses for application
and security errors.

Example:

```json
{
  "type": "about:blank",
  "title": "Business rule violation",
  "status": 422,
  "detail": "User has unpaid fines",
  "instance": "/api/v1/loans",
  "correlationId": "library-request-001"
}
```

| Status | Meaning |
|---|---|
| 400 | Invalid request or validation failure |
| 401 | Authentication failure |
| 403 | Insufficient permissions |
| 404 | Resource not found |
| 409 | Resource or concurrency conflict |
| 422 | Business rule violation |
| 500 | Unexpected internal error |

## Monitoring

| Endpoint | Access |
|---|---|
| /actuator/health | Public |
| /actuator/health/liveness | Public |
| /actuator/health/readiness | Public |
| /actuator/info | ADMIN |
| /actuator/metrics | ADMIN |

Detailed health information is restricted to administrators.

Readiness checks PostgreSQL and Redis availability,
while liveness represents the application's internal state.

## Testing

The project contains unit tests and integration tests.

Integration tests use real PostgreSQL and Redis instances
started through Testcontainers.

The test suite covers:

- Authentication and token rotation
- Role-based authorization
- Domain validation
- Concurrent borrowing and returning
- Idempotent request replay
- Cache invalidation
- Transaction rollback behavior
- FIFO reservation allocation
- Reservation expiration
- Fine calculation and settlement
- Distributed lock behavior
- Audit consistency
- Correlation IDs
- OpenAPI contracts
- Actuator endpoint security

Run the complete test suite:

```bash
mvn clean test
```

Run a specific integration test:

```bash
mvn -Dtest=LoanConcurrencyIntegrationTest test
```

Docker must be available when running integration tests.

## Local Development

Start only the database and Redis:

```bash
docker compose up -d postgres redis
```

Ensure the application container is stopped:

```bash
docker compose stop app
```

Configure the local application's environment to use
localhost for PostgreSQL and Redis.

Then run the application:

```bash
mvn spring-boot:run
```

The database credentials must match the existing
PostgreSQL user credentials.

## Design Decisions

| Decision | Rationale |
|---|---|
| Modular monolith | Clear module boundaries without distributed service complexity |
| PostgreSQL as source of truth | Strong transactional consistency |
| Pessimistic locking | Protect shared inventory during concurrent operations |
| Versioned caching | Avoid stale cache repopulation after catalog mutations |
| Database-backed idempotency | Coordinate retries across application instances |
| Transactional audit logging | Commit business changes and audit events together |
| ShedLock | Coordinate scheduled jobs across application instances |
| Testcontainers | Test real database and Redis behavior |

## Business Defaults

| Setting | Default |
|---|---|
| Access token lifetime | 15 minutes |
| Refresh token lifetime | 7 days |
| Loan duration | 14 days |
| Maximum active loans | 3 |
| Reservation allocation deadline | 24 hours |
| Daily overdue fine | 5.00 |
| Book details cache TTL | 10 minutes |
| Book search cache TTL | 5 minutes |
| Reservation expiration job | Every 30 seconds |
| Overdue fine job | Daily at 00:05 UTC |

The fine amount is expressed in application-defined
monetary units. No external payment gateway is integrated.

## Known Limitations

- Idempotency persists successful responses. Failed
  operations may be retried after transaction rollback.
- Catalog version updates use a shared database row,
  which can become a write contention point under
  sufficiently high traffic.
- Audit logging is synchronous and transactional.
- Scheduled job lock durations must be appropriate
  for the expected processing workload.
- Metrics are maintained per application instance.
- Cache generations must be rotated or cached data cleared
  when restoring an older database backup.
- The provided Docker Compose configuration is intended
  for local development and evaluation.
- Production deployment would require stronger secret
  management, TLS, infrastructure security, centralized
  monitoring and workload-specific performance testing.

## Stopping the Application

```bash
docker compose down
```

Named volumes preserve PostgreSQL and Redis data.

Do not use `docker compose down -v` unless you
intentionally want to delete the persisted data.

## Author

Reza
