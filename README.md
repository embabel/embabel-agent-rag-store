# Embabel Agent RAG Stores

Database implementations of Embabel's content repository and search interfaces.
This is a Maven reactor with two independently consumable JARs.

| Implementation | Maven coordinates | Setup and examples |
| --- | --- | --- |
| PostgreSQL / pgvector | `com.embabel.rag:embabel-rag-pgvector` | [PGVector README](embabel-rag-pgvector/README.md) |
| Oracle AI Vector Search | `com.embabel.rag:embabel-rag-oracle` | [Oracle README](embabel-rag-oracle/README.md) |

The root `com.embabel.rag:embabel-agent-rag-store` artifact is a parent/aggregator POM.
Each implementation owns its source, tests, README, Docker Compose and initialization SQL.
Choose the implementation needed by your application; both JARs are not required.

## Build

Requires Java 21 or later and Maven. Both modules use **Embabel 1.5.6**, its
`embabel-agent-rag-core` API, and the corresponding Spring Boot 4 / Jackson 3 baseline.

```sh
mvn verify                                # both modules, including Testcontainers tests
mvn -pl embabel-rag-pgvector -am verify   # PostgreSQL only
mvn -pl embabel-rag-oracle -am verify     # Oracle only
mvn install                               # install both JARs and parent POM locally
```

Database integration tests accept an existing database URL, or start Testcontainers
when no URL is supplied. See [Oracle test instructions](embabel-rag-oracle/README.md#testing-against-a-running-database)
and [PGVector test instructions](embabel-rag-pgvector/README.md#testing-against-a-running-database).
URL mode never checks or starts Docker. Without a URL or usable Docker, the database
tests are skipped. The existing PGVector local tests also remain opt-in.
`-DskipTests` compiles and packages without executing tests.

Oracle unit, core integration, and Oracle Text/hybrid tests have passed. PGVector
unit and integration tests have passed using a running database URL. See
[test verification and setup notes](VERIFICATION.md) for coverage and the remaining
PGVector Testcontainers readiness issue on Rancher Desktop.

The module version is `0.1.0-SNAPSHOT`. These changes are a contribution under
development; install locally before using these coordinates. Publishing requires
the upstream maintainers' release process and credentials.

## Database setup

Run the Compose file for the chosen implementation:

```sh
docker compose -f embabel-rag-pgvector/docker-compose.yml up -d
docker compose -f embabel-rag-oracle/docker-compose.yml up -d
```

Connection settings, schema provisioning and examples are documented in each module.
The PGVector README/KDoc examples and existing test applications moved with its
source. The Oracle module has its own [Java example](embabel-rag-oracle/src/test/java/com/embabel/agent/rag/oracle/OracleStoreExample.java) for storage and vector search using local sample embeddings;
Oracle Text is optional and disabled in this basic demo.

## Contribution layout

```text
pom.xml                         parent POM, shared versions and build configuration
embabel-rag-pgvector/
  pom.xml                       existing PGVector JAR coordinates
  README.md
  docker-compose.yml
  init-extensions.sql
  src/
embabel-rag-oracle/
  pom.xml                       Oracle JAR coordinates
  README.md
  docker-compose.yml
  init-oracle.sql
  src/
```

The original PGVector artifact coordinates and Java/Kotlin package names are retained.
Upgrading the dependency baseline changes its Jackson-facing APIs to Jackson 3.
Repository-wide CI builds the reactor; snapshot deployment publishes the parent and
both modules together and runs only in the upstream repository.
