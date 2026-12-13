
#!/usr/bin/env python3

import json
import os
import uuid
import sys
import getpass
import secrets

from concurrent.futures import ThreadPoolExecutor
from threading import Barrier, Lock

from urllib.request import Request, urlopen
from urllib.error import HTTPError


BASE_URL = os.getenv(
    "API_BASE_URL",
    "http://localhost:8080"
).rstrip("/")

RUN_ID = uuid.uuid4().hex

# Generate a 12-character password with uppercase,
# lowercase, numeric and special characters.
TEST_PASSWORD = "Qa1!" + secrets.token_hex(4)

PASSED = 0
FAILED = 0
COUNTER_LOCK = Lock()


def record(condition, message):
    global PASSED, FAILED
    with COUNTER_LOCK:
        if condition:
            PASSED += 1
            print(f"[PASS] {message}")
        else:
            FAILED += 1
            print(f"[FAIL] {message}")


def api(method, path, token=None, body=None,
        key=None, expected=200):

    # Assign a unique tracing identifier to every request.
    correlation_id = str(uuid.uuid4())

    headers = {
        "Accept": "application/json",
        "X-Correlation-ID": correlation_id
    }

    if token:
        headers["Authorization"] = f"Bearer {token}"

    if key is not None:
        headers["Idempotency-Key"] = key

    data = None

    if body is not None:

        headers["Content-Type"] = "application/json"

        data = json.dumps(body).encode("utf-8")

    request = Request(
        BASE_URL + path,
        data=data,
        headers=headers,
        method=method
    )

    try:

        with urlopen(request, timeout=30) as response:

            status = response.status
            raw_body = response.read()
            response_headers = response.headers

    except HTTPError as error:

        status = error.code
        raw_body = error.read()
        response_headers = error.headers

    result = None

    if raw_body:

        try:
            result = json.loads(raw_body)
        except ValueError:
            result = raw_body.decode(
                "utf-8",
                errors="replace"
            )

    expected_codes = (
        expected
        if isinstance(expected, tuple)
        else (expected,)
    )

    if status not in expected_codes:

        record(
            False,
            f"{method} {path}: expected {expected}, received {status} "
            f"(correlation ID {correlation_id})"
        )
        raise AssertionError(
            f"Unexpected HTTP status: {status}"
        )

    context = f"{method} {path} (correlation ID {correlation_id})"
    verify(response_headers.get("X-Correlation-ID") == correlation_id,
           f"{context} response correlation")

    if status >= 400:
        verify(
            response_headers.get_content_type() == "application/problem+json"
            and isinstance(result, dict)
            and result.get("status") == status
            and result.get("correlationId") == correlation_id
            and result.get("instance") == path.split("?", 1)[0],
            f"{context} Problem Details"
        )

    record(True, f"{method} {path} -> {status}")

    return status, result, response_headers, raw_body


def verify(condition, message):

    record(condition, message)
    if not condition:
        raise AssertionError(message)


def login(username, password):

    _, result, _, _ = api(
        "POST",
        "/api/v1/auth/login",
        body={
            "username": username,
            "password": password
        }
    )

    return result


def create_user(admin_token, name, role="USER"):

    username = f"qa_{RUN_ID}_{name}"

    _, result, _, _ = api(
        "POST",
        "/api/v1/admin/users",
        token=admin_token,
        body={
            "username": username,
            "email": f"{username}@example.com",
            "password": TEST_PASSWORD,
            "role": role
        },
        expected=201
    )

    return result, login(username, TEST_PASSWORD)


def generate_isbn():

    # Generate a valid ISBN-13 checksum.
    prefix = "978" + str(
        secrets.randbelow(10**9)
    ).zfill(9)

    checksum = sum(
        int(value) * (1 if index % 2 == 0 else 3)
        for index, value in enumerate(prefix)
    )

    return prefix + str((10 - checksum % 10) % 10)


def create_book(admin_token, copies=1):

    _, result, _, _ = api(
        "POST",
        "/api/v1/admin/books",
        token=admin_token,
        body={
            "title": f"QA Book {RUN_ID}",
            "author": "QA Author",
            "category": "QA Testing",
            "isbn": generate_isbn(),
            "totalCopies": copies
        },
        expected=201
    )

    return result


def borrow(token, book_id, key=None, expected=201):

    return api(
        "POST",
        "/api/v1/loans",
        token=token,
        body={"bookId": book_id},
        key=key or str(uuid.uuid4()),
        expected=expected
    )


def return_loan(token, loan_id, expected=200):

    return api(
        "POST",
        f"/api/v1/librarian/loans/{loan_id}/return",
        token=token,
        expected=expected
    )


def get_book(token, book_id):

    return api(
        "GET",
        f"/api/v1/books/{book_id}",
        token=token
    )[1]


def reserve(token, book_id, expected=201):

    return api(
        "POST",
        "/api/v1/reservations",
        token=token,
        body={"bookId": book_id},
        expected=expected
    )[1]


def get_reservation(token, reservation_id):

    return api(
        "GET",
        f"/api/v1/reservations/{reservation_id}",
        token=token
    )[1]


def main():

    admin_username = os.getenv("SMOKE_ADMIN_USERNAME") or input(
        "Admin username [admin]: "
    ).strip() or "admin"

    admin_password = os.getenv("SMOKE_ADMIN_PASSWORD") or getpass.getpass(
        "Admin password: "
    )

    print("\n=== Infrastructure ===")

    _, health, _, _ = api(
        "GET", "/actuator/health/readiness"
    )

    verify(
        health["status"] == "UP",
        "Application readiness"
    )

    api("GET", "/actuator/health/liveness")
    api("GET", "/v3/api-docs")
    api("GET", "/swagger-ui/index.html")

    print("\n=== Authentication ===")

    admin_tokens = login(
        admin_username,
        admin_password
    )

    admin = admin_tokens["accessToken"]

    api(
        "POST",
        "/api/v1/auth/login",
        body={
            "username": admin_username,
            "password": secrets.token_hex(24)
        },
        expected=401
    )

    api("GET", "/api/v1/books", expected=401)

    print("\n=== User Management ===")

    user_a, tokens_a = create_user(admin, "a")
    user_b, tokens_b = create_user(admin, "b")
    user_c, tokens_c = create_user(admin, "c")

    librarian_user, librarian_tokens = create_user(
        admin, "librarian", "LIBRARIAN"
    )

    a = tokens_a["accessToken"]
    b = tokens_b["accessToken"]
    c = tokens_c["accessToken"]

    librarian = librarian_tokens["accessToken"]

    api("GET", "/api/v1/admin/users", token=admin)

    api(
        "GET",
        f"/api/v1/admin/users/{user_a['id']}",
        token=admin
    )

    api(
        "GET",
        "/api/v1/admin/users?sort=invalidProperty",
        token=admin,
        expected=400
    )

    api(
        "POST",
        "/api/v1/admin/users",
        token=admin,
        body={
            "username": user_a["username"],
            "email": user_a["email"],
            "password": TEST_PASSWORD,
            "role": "USER"
        },
        expected=409
    )

    api(
        "GET",
        "/api/v1/admin/users",
        token=a,
        expected=403
    )

    api(
        "GET",
        "/api/v1/admin/users",
        token=librarian,
        expected=403
    )

    print("\n=== Catalog ===")

    book = create_book(admin)
    book_id = book["id"]

    verify(
        get_book(a, book_id)["availableCopies"] == 1,
        "Initial inventory equals one"
    )

    _, search, _, _ = api(
        "GET",
        f"/api/v1/books?title={RUN_ID}&available=true",
        token=a
    )
    verify(book_id in {entry["id"] for entry in search["content"]},
           "Catalog search contains the newly created book")

    api(
        "GET",
        "/api/v1/books?sort=invalidProperty",
        token=a,
        expected=400
    )

    api(
        "POST",
        "/api/v1/admin/books",
        token=admin,
        body={
            "title": "Invalid Inventory",
            "author": "QA",
            "category": "QA",
            "isbn": generate_isbn(),
            "totalCopies": -1
        },
        expected=400
    )

    api(
        "POST",
        "/api/v1/admin/books",
        token=a,
        body={
            "title": "Unauthorized Book",
            "author": "QA",
            "category": "QA",
            "isbn": generate_isbn(),
            "totalCopies": 1
        },
        expected=403
    )

    print("\n=== Borrow and Idempotency ===")

    api(
        "POST",
        "/api/v1/loans",
        token=a,
        body={"bookId": book_id},
        expected=400
    )

    api(
        "POST",
        "/api/v1/loans",
        token=a,
        body={"bookId": -1},
        key=str(uuid.uuid4()),
        expected=400
    )

    key = str(uuid.uuid4())

    first = borrow(a, book_id, key)
    replay = borrow(a, book_id, key)

    verify(
        first[3] == replay[3],
        "Idempotency returns identical response body"
    )

    verify(
        replay[2].get("Idempotency-Replayed") == "true",
        "Replay header is true"
    )

    original_loan = first[1]

    verify(
        get_book(a, book_id)["availableCopies"] == 0,
        "Cache reflects borrowed inventory"
    )

    borrow(a, book_id, expected=409)
    borrow(b, book_id, expected=409)

    api(
        "DELETE",
        f"/api/v1/admin/books/{book_id}",
        token=admin,
        expected=409
    )

    api(
        "GET",
        "/api/v1/loans/me",
        token=a
    )

    print("\n=== FIFO Reservations ===")

    first_reservation = reserve(b, book_id)
    second_reservation = reserve(c, book_id)

    verify(
        first_reservation["queuePosition"] == 1,
        "First FIFO position"
    )

    verify(
        second_reservation["queuePosition"] == 2,
        "Second FIFO position"
    )

    api(
        "GET",
        "/api/v1/reservations/me",
        token=b
    )

    reserve(b, book_id, expected=409)

    api(
        "GET",
        "/api/v1/reservations/"
        + str(first_reservation["id"]),
        token=c,
        expected=404
    )

    api(
        "DELETE",
        "/api/v1/reservations/"
        + str(first_reservation["id"]),
        token=c,
        expected=404
    )

    return_loan(librarian, original_loan["id"])

    allocated = get_reservation(
        b, first_reservation["id"]
    )

    verify(
        allocated["status"] == "ALLOCATED",
        "Returned copy allocated to first user"
    )

    borrow(c, book_id, expected=409)

    loan_b = borrow(b, book_id)[1]

    verify(
        get_reservation(
            b, first_reservation["id"]
        )["status"] == "FULFILLED",
        "Reservation fulfilled"
    )

    return_loan(librarian, loan_b["id"])

    verify(
        get_reservation(
            c, second_reservation["id"]
        )["status"] == "ALLOCATED",
        "Second reservation allocated"
    )

    api(
        "DELETE",
        "/api/v1/reservations/"
        + str(second_reservation["id"]),
        token=c,
        expected=204
    )

    verify(
        get_book(a, book_id)["availableCopies"] == 1,
        "Cancelled allocation releases inventory"
    )

    print("\n=== Concurrent Borrowing ===")

    barrier = Barrier(2, timeout=10)

    def concurrent_borrow(token):

        barrier.wait()

        return borrow(
            token,
            book_id,
            expected=(201, 409)
        )

    with ThreadPoolExecutor(max_workers=2) as executor:

        results = list(
            executor.map(concurrent_borrow, [a, b])
        )

    verify(
        sorted(result[0] for result in results)
        == [201, 409],
        "Exactly one successful concurrent borrower"
    )

    verify(
        get_book(a, book_id)["availableCopies"] == 0,
        "Inventory never becomes negative"
    )

    winning_loan = next(
        result[1] for result in results
        if result[0] == 201
    )

    return_loan(librarian, winning_loan["id"])

    return_loan(
        librarian,
        winning_loan["id"],
        expected=409
    )

    print("\n=== Fine Access and Security ===")

    api("GET", "/api/v1/fines/me", token=a)

    api(
        "GET",
        f"/api/v1/librarian/fines/users/{user_a['id']}",
        token=librarian
    )

    api(
        "POST",
        f"/api/v1/librarian/fines/{winning_loan['id']}/pay",
        token=a,
        key=str(uuid.uuid4()),
        expected=403
    )

    print("\n=== Catalog Update and Delete ===")

    api(
        "PUT",
        f"/api/v1/admin/books/{book_id}",
        token=admin,
        body={
            "title": book["title"] + " Updated",
            "author": book["author"],
            "category": book["category"],
            "isbn": book["isbn"],
            "totalCopies": 3
        }
    )

    verify(
        get_book(a, book_id)["availableCopies"] == 3,
        "Updated catalog cache is consistent"
    )

    api(
        "DELETE",
        f"/api/v1/admin/books/{book_id}",
        token=admin,
        expected=204
    )

    api(
        "GET",
        f"/api/v1/books/{book_id}",
        token=a,
        expected=404
    )

    print("\n=== Librarian Borrowing ===")

    second_book = create_book(admin)

    _, librarian_loan, _, _ = api(
        "POST",
        "/api/v1/librarian/loans",
        token=librarian,
        body={
            "userId": user_a["id"],
            "bookId": second_book["id"]
        },
        key=str(uuid.uuid4()),
        expected=201
    )

    return_loan(librarian, librarian_loan["id"])

    print("\n=== Account Status and Role ===")

    api(
        "PATCH",
        f"/api/v1/admin/users/{user_c['id']}/role",
        token=admin,
        body={"role": "LIBRARIAN"}
    )

    # Existing access tokens must use current database roles.
    api(
        "GET",
        f"/api/v1/librarian/fines/users/{user_a['id']}",
        token=c
    )

    api(
        "PATCH",
        f"/api/v1/admin/users/{user_c['id']}/status",
        token=admin,
        body={"enabled": False}
    )

    api(
        "GET",
        "/api/v1/books",
        token=c,
        expected=401
    )

    print("\n=== Refresh Token Rotation ===")

    _, rotated, _, _ = api(
        "POST",
        "/api/v1/auth/refresh",
        body={
            "refreshToken": tokens_a["refreshToken"]
        }
    )

    api(
        "POST",
        "/api/v1/auth/refresh",
        body={
            "refreshToken": tokens_a["refreshToken"]
        },
        expected=401
    )

    api(
        "GET",
        "/api/v1/books",
        token=a,
        expected=401
    )

    api(
        "POST",
        "/api/v1/auth/logout",
        token=rotated["accessToken"],
        expected=204
    )

    api(
        "GET",
        "/api/v1/books",
        token=rotated["accessToken"],
        expected=401
    )

    api(
        "POST",
        "/api/v1/auth/refresh",
        body={
            "refreshToken": rotated["refreshToken"]
        },
        expected=401
    )

    print("\n=== Actuator Security ===")

    api("GET", "/actuator/health")

    api(
        "GET",
        "/actuator/metrics",
        expected=401
    )

    api(
        "GET",
        "/actuator/metrics",
        token=b,
        expected=403
    )

    api("GET", "/actuator/info", token=admin)

    api("GET", "/actuator/metrics", token=admin)

    api(
        "GET",
        "/actuator/env",
        token=admin,
        expected=404
    )


if __name__ == "__main__":

    exit_code = 0

    try:

        main()

    except Exception as error:

        exit_code = 1

        if not FAILED:
            record(False, f"Smoke test aborted ({type(error).__name__})")
        else:
            print(f"\n[ABORTED] {type(error).__name__}")

    finally:

        print("\n=============================")
        print("FINAL API SMOKE TEST REPORT")
        print("=============================")
        print(f"Run ID: {RUN_ID}")
        print(f"Passed checks: {PASSED}")
        print(f"Failed checks: {FAILED}")

        print(
            "RESULT: PASS"
            if exit_code == 0
            else "RESULT: FAIL"
        )

    sys.exit(exit_code)
