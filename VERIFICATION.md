# Test verification

Unit and integration tests have passed for both implementations using Java 21.

| Implementation | Suite | Result | Database setup |
| --- | --- | --- | --- |
| Oracle | Unit tests | 4 passed | No database required |
| Oracle | Core integration tests | 5 passed | Running database via JDBC URL |
| Oracle | Oracle Text/hybrid integration tests | 3 passed | Testcontainers with Oracle Text installed |
| PGVector | Unit tests | 53 passed | No database required |
| PGVector | Integration tests | 35 passed | Running database via JDBC URL |

The five optional PGVector local tests were not run. They require a separately
prepared database and `PGVECTOR_TEST=true`.

Both modules and the Oracle Java example compile successfully. Both Docker
Compose configurations also passed validation. Test reports are generated under
each module's `target/surefire-reports/`.

## Setup notes

### Oracle Text and hybrid search

Core Oracle tests require native VECTOR support but do not require Oracle Text.
Text/hybrid tests require Oracle Text and are enabled with
`-Doracle.test.text.enabled=true` or `ORACLE_TEST_TEXT_ENABLED=true`.

Text/hybrid tests passed with `gvenzl/oracle-free:23.26.0`. Slim images omit Oracle
Text. To use the verified regular image, set
`-Doracle.test.image=gvenzl/oracle-free:23.26.0`; this overrides the fixture's
regular faststart image for that run.

### Rancher Desktop

The following environment settings worked for Oracle Testcontainers and can be
limited to the test command:

```bash
DOCKER_HOST="unix://${HOME}/.rd/docker.sock" \
TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock \
mvn -f embabel-rag-oracle/pom.xml test \
  -Dtest=OracleTextStoreIntegrationTest \
  -Doracle.test.text.enabled=true \
  -Doracle.test.image=gvenzl/oracle-free:23.26.0
```

Leave the database URL unset when using Testcontainers. Ensure the container VM
has enough available memory for another database instance. The running-database
URL option avoids starting an additional container.

### PGVector container readiness

Automatic PGVector Testcontainers startup on Rancher Desktop has an unresolved
JDBC readiness issue: the first connection was refused immediately after the
container reported that it had started. The same integration suite passed against
`pgvector/pgvector:pg17` through the running-database URL option after the database
was reachable. Automatic startup in that environment is not yet verified.

## Running the tests

Both integration suites accept a JDBC URL, user and password. URL mode bypasses
Docker entirely. Use a dedicated test database/user; the suites create and clean
up their own uniquely named Oracle table or PostgreSQL schema.

- [Oracle test instructions](embabel-rag-oracle/README.md#testing-against-a-running-database)
- [PGVector test instructions](embabel-rag-pgvector/README.md#testing-against-a-running-database)
