# StockTrack API

A small, local inventory management REST API written in Java 21, with a separate inventory service, HTTP routes, input validation, file-backed persistence, low-stock filtering and tests. No external services, frameworks, accounts, real inventory data or runtime dependencies are required.

**Portfolio status:** This is an AI-assisted learning scaffold intended for code review, hands-on practice, and extension by the learner. The source and sample data do not represent an employer's production inventory or independent work performed without assistance.

## Why this project?

A small parts inventory needs reliable stock counts. A negative stock adjustment must not silently corrupt data; duplicate SKUs must be rejected; and an API consumer needs predictable status codes and error responses. This project focuses on those requirements and demonstrates the difference between service-layer validation, HTTP routing, and persistence.

## Quick start

Requirements: a Java 21 JDK, and optionally curl (on Windows, use `curl.exe` in PowerShell). Open a terminal in this project folder.

```sh
java -version
java tools/Build.java
java -cp build/classes portfolio.inventory.InventoryServer 8080
```

The server listens at **http://127.0.0.1:8080** and stores data in `data/inventory.tsv`. Supply a different port or data path using command-line arguments:

```sh
java -cp build/classes portfolio.inventory.InventoryServer 8081 data/demo.tsv
```

Press Ctrl+C to stop it. A production server would use a database and proper deployment configuration, not this local TSV storage.

## API

Requests with bodies use `application/x-www-form-urlencoded` for simple, dependency-free parsing. All normal data responses and errors are JSON. JSON input, authentication, and pagination are intentionally outside the current scope.

| Method | Endpoint | Purpose | Successful status |
| --- | --- | --- | --- |
| GET | `/health` | Liveness | 200 |
| GET | `/items` | List items sorted by canonical SKU | 200 |
| GET | `/items?lowStock=true` | List quantity at or below reorder level | 200 |
| POST | `/items` | Create an item with SKU, name, quantity, reorderLevel | 201 |
| GET | `/items/{sku}` | Fetch an item | 200 |
| PATCH | `/items/{sku}/stock` | Adjust quantity by signed nonzero delta | 200 |
| DELETE | `/items/{sku}` | Delete an item | 204 |

### Sample workflow

Start a server with a new test data file, then run:

```sh
curl http://127.0.0.1:8080/health
curl -i -X POST http://127.0.0.1:8080/items -H "Content-Type: application/x-www-form-urlencoded" -d "sku=bolt-01&name=Steel+bolt&quantity=12&reorderLevel=5"
curl -X PATCH http://127.0.0.1:8080/items/BOLT-01/stock -H "Content-Type: application/x-www-form-urlencoded" -d "delta=-8"
curl http://127.0.0.1:8080/items?lowStock=true
curl -i -X PATCH http://127.0.0.1:8080/items/BOLT-01/stock -H "Content-Type: application/x-www-form-urlencoded" -d "delta=-9"
curl -i -X DELETE http://127.0.0.1:8080/items/BOLT-01
```

After the successful adjustment, the low-stock response is:

```json
[{"sku":"BOLT-01","name":"Steel bolt","quantity":4,"reorderLevel":5,"lowStock":true}]
```

The attempted negative adjustment returns 409 Conflict without changing the count. Restarting the server preserves saved records until deleted.

| Error status | Example |
| --- | --- |
| 400 | Missing/duplicate form field, invalid SKU, negative initial quantity, or invalid query |
| 404 | Item or route not found |
| 405 | Method not supported (includes Allow header) |
| 409 | Duplicate SKU or impossible stock adjustment |
| 413 | Body over 8 KiB |
| 415 | Request body uses an unsupported media type |
| 500 | Storage or transport failure |

## Tests

```sh
java tools/Build.java
java -cp build/classes portfolio.inventory.InventoryTests
```

The self-contained test runner creates temporary inventory files, starts actual HTTP servers on ephemeral local ports, exercises endpoints with Java's HttpClient, and removes test files. Assertions throw on failure and produce a nonzero exit status. They cover:

- SKU normalization and duplicate rejection, stock bounds, required fields, and invalid data.
- Low-stock thresholds, ordering, and persistence across service/server restarts.
- Create, read, adjust, delete, and correct HTTP status codes.
- Rejecting corrupt persisted files without silently accepting invalid data.
- Keeping in-memory data unchanged when writing a snapshot fails.

No external test framework is required, so these tests run with only a JDK. The optional CI template in `ci/github-actions.yml` can be adapted to the hosting repository; it is not active until placed under that repository's `.github/workflows/` directory.

## Architecture and design

```
HTTP client → InventoryServer → InventoryStore → inventory.tsv
                         │
                         └─ status codes / JSON response
```

- `InventoryServer.java`: routes HTTP methods and paths, parses forms, translates domain errors into HTTP status codes, and serializes responses.
- `InventoryStore.java`: immutable item record, a sorted map indexed by canonical SKU, synchronous stock mutations, and snapshot persistence.
- `InventoryTests.java`: direct store checks and real HTTP integration tests.
- `tools/Build.java`: invokes the JDK compiler through its standard API to compile production and test sources into a local build directory.
- `data/inventory.tsv`: generated at runtime; never committed. Fields are SKU, name, quantity and reorder level.

A mutation builds a proposed snapshot, writes a sibling temporary file, moves it into place, then swaps the in-memory map. This avoids advertising a successful update before storage has been written. The store synchronizes mutation operations for concurrent requests and uses an atomic rename on supported filesystems; it is not designed to allow several processes to share one file.

## Learn it before describing it in an interview

1. Run the tests and explain why a rejected stock adjustment must leave quantity unchanged.
2. Follow POST from `route()` to `create()`, then trace the 201 response and `Location` header.
3. Explain the difference between a missing required field (400) and a valid request that conflicts with current stock (409).
4. Change the low-stock threshold test and verify the boundary behavior when stock equals the reorder level.
5. Add your own endpoint, such as a PUT to edit the reorder level. Write a failing test first, implement it, and commit the change yourself.

## Possible next improvements

Replace TSV with SQLite or PostgreSQL and transactions; migrate to Spring Boot with JSON request DTOs, schema validation, and JUnit; add auth, pagination, and structured logging; add an outbound JSON parser and OpenAPI contract. These are ideas, not implemented functionality.
