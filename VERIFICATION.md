# Verification status

Database verification is **open**. The Oracle implementation and migrated PGVector
module have not been validated end to end against databases in this workspace.

## Checks performed

- Both Compose files passed `docker compose ... config --quiet`.
- An earlier test run passed 53 PGVector unit tests; the database tests were skipped.
- `mvn test -DskipTests` passed for the complete reactor on Java 21: both modules,
  the Oracle Java example and all test sources compiled. No tests or database
  connections were executed by that command.
- Local documentation links and `git diff --check` passed.

## Testcontainers issues observed on 2026-12-23

The local container runtime is Rancher Desktop. The first run could not start Ryuk
because it tried to mount the host socket path inside the VM:

```text
error while creating mount source path '/Users/psilberk/.rd/docker.sock':
operation not supported
```

A subsequent run with `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`
started Ryuk after transient connection refusals, but Docker Hub requests for
`pgvector/pgvector:pg17` timed out:

```text
Head "https://registry-1.docker.io/v2/pgvector/pgvector/manifests/pg17": ... i/o timeout
Client.Timeout exceeded while awaiting headers
```

That run was stopped before database verification completed. Further Testcontainers
troubleshooting was intentionally stopped; no database runtime settings were changed.

## Manual verification

Both integration suites now accept a JDBC URL, user and password for an already
running database. In URL mode they never check Docker or create containers.

- [Oracle: connection settings and command](embabel-rag-oracle/README.md#testing-against-a-running-database)
- [PGVector: connection settings and command](embabel-rag-pgvector/README.md#testing-against-a-running-database)

Use dedicated test users/databases. Oracle uses a unique test table; PostgreSQL
uses a unique test schema. The suites remove their own objects on completion.

Before proposing the contribution for merge, run both integration suites and inspect
the reports in each module's `target/surefire-reports/`. In particular, Oracle Text
index creation/synchronization, JDBC CLOB/BLOB/vector binding, metadata filtering,
and hierarchy deletion still require live database verification.

## Oracle Text is optional

A manual demo run on `gvenzl/oracle-free:23.6-slim-faststart` reported `ORA-29833`
when creating `CTXSYS.CONTEXT`. Slim images exclude Oracle Text. The basic Java
demo and core integration suite now explicitly disable Oracle Text and use native
vector search with deterministic sample embeddings instead. This still requires
Oracle native `VECTOR` support, but no Oracle Text installation or model API key.

Full-text and hybrid coverage is in `OracleTextStoreIntegrationTest`, enabled with
`-Doracle.test.text.enabled=true` or `ORACLE_TEST_TEXT_ENABLED=true`, against a database
with Oracle Text installed. These changes are compile-checked only; neither database
suite has been executed for this adaptation. Manual database verification remains open.
