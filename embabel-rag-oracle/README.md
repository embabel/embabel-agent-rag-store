# Embabel RAG Oracle

Oracle implementation of Embabel's `ChunkingContentElementRepository`,
`CoreSearchOperations`, `FilteringTextSearch` and `FilteringVectorSearch`.
Uses JDBC, native `VECTOR` storage, cosine similarity and JSON metadata.
Oracle Text adds optional full-text and hybrid search.

Requires Java 21+, Embabel 1.5.6 and an Oracle database with native `VECTOR` support
(23ai or later). The basic demo and core tests disable Oracle Text and need no
external embedding provider. They accept any compatible running database via JDBC;
they do not require a particular container image or tag.

Oracle Text remains enabled by default for existing store callers. To use only
storage and vector search, set `.withOracleTextEnabled(false)` or
`embabel.rag.oracle.oracle-text-enabled=false`. Text and hybrid searches then fail
with a clear configuration error. Enabling them requires Oracle Text in the target PDB.

## Optional development database

You can use your existing database. If you want a container instead, the included
Compose setup uses `gvenzl/oracle-free:23.26.0-slim-faststart` for the basic vector
demo. This image excludes Oracle Text. From this module directory:

```sh
docker compose up -d --wait
```

The database service is `FREEPDB1`, at `localhost:1521`, with application user
`embabel` and development password `embabel`. Set `ORACLE_PASSWORD` to override
the application password, `ORACLE_ADMIN_PASSWORD` for the administrator password,
and `ORACLE_PORT` if port 1521 is already occupied. These are local development defaults.

The image creates the application user. `init-oracle.sql` grants `CTXAPP` only if
Oracle Text is present in `FREEPDB1`; initialization scripts run only for new volumes.
`OracleStore.provision()` creates the content table and parent index, and creates
an Oracle Text CONTEXT index only when `oracleTextEnabled` is true. Repeated
provisioning preserves existing objects; it is not a schema migration system.
The embedding dimension is fixed when the table is created. Changing models to a
different dimension requires a separate table and reingestion.

For an existing database, have its administrator grant the application schema
`CREATE SESSION`, `CREATE TABLE` and tablespace quota. Oracle Text installations may
also grant `CTXAPP` for text administration. Set
`embabel.rag.oracle.initialize-schema=false` if the schema is provisioned separately.
Tables are created in the connected user's schema; cross-schema provisioning is not supported.

## Dependency and Spring configuration

Install the reactor locally with `mvn install`, then add:

```xml
<dependency>
    <groupId>com.embabel.rag</groupId>
    <artifactId>embabel-rag-oracle</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

The Oracle JDBC driver is a runtime dependency. A Spring Boot application also needs
its normal JDBC starter / connection pool to supply a `DataSource`.

```yaml
spring:
  datasource:
    url: jdbc:oracle:thin:@//localhost:1521/FREEPDB1
    username: embabel
    password: ${ORACLE_PASSWORD:embabel}

embabel:
  rag:
    oracle:
      name: oracle-store
      content-element-table: embabel_content_elements
      embedding-dimension: 1536
      initialize-schema: true
      oracle-text-enabled: false
```

The module creates an `OracleStore` when a `DataSource` is available, unless the
application defines its own store. An optional `EmbeddingService` bean supplies
embeddings and determines the dimension. Without it, ingestion still works;
text search also works if Oracle Text is enabled. Vector and hybrid searches
require an embedding service; hybrid search additionally requires Oracle Text. Optional chunker configuration,
chunk transformer and retrievable enhancers use the same Embabel contracts as PGVector.

Use one backend's auto-configuration per application. For multiple databases,
exclude the auto-configurations and construct each store explicitly with the
appropriate `DataSource`.

## Programmatic use

The following example enables the optional Oracle Text features:

```java
OracleStore store = OracleStore.builder()
    .withDataSource(dataSource)
    .withEmbeddingService(embeddingService)
    .withOracleTextEnabled(true)
    .withName("policies")
    .build();

store.writeAndChunkDocument(document);

var request = TextSimilaritySearchRequest.create("refund policy", 0.0, 10);
var semantic = store.vectorSearch(request, Chunk.class);
var lexical = store.textSearch(request, Chunk.class);
var combined = store.hybridSearch(request, Chunk.class);
var scoped = store.vectorSearchWithFilter(
    request, Chunk.class, PropertyFilter.eq("tenant", "customer-a"), null);
```

Use `buildWithoutProvision()` to connect to a schema already provisioned with the
same settings. `save()` persists an element without generating embeddings;
`writeAndChunkDocument()` performs chunking and embedding. Failed embedding batches
retain the chunks and raise `EmbeddingIncompleteException`; retry their IDs through
`reembedChunks()`. Missing embeddings replace old vectors with NULL, preventing stale results.

For a basic storage/vector-search example without Oracle Text or an external model provider, see
[OracleStoreExample.java](src/test/java/com/embabel/agent/rag/oracle/OracleStoreExample.java).
From this module directory, with your Oracle database running:

```sh
mvn test-compile dependency:build-classpath -Dmdep.outputFile=target/example-classpath.txt
java -cp "target/test-classes:target/classes:$(cat target/example-classpath.txt)" \
  com.embabel.agent.rag.oracle.OracleStoreExample
```

The example takes `ORACLE_JDBC_URL`, `ORACLE_USER` and `ORACLE_PASSWORD` from the
environment, falling back to the connection values in the example. Set these to
your existing database; the configured connection values in the source are preserved.
It uses a separate `EMBABEL_VECTOR_DEMO` table with 3-dimensional vectors, creates
and queries one sample document, then removes that document. The table remains
available for later runs.

The demo's local embedding fixture maps sample text to fixed vectors. It checks
storage, ingestion and cosine search; it is not a semantic embedding model. Replace
it with an actual `EmbeddingService` when demonstrating real semantic retrieval.

## Search behavior and scope

- Vector search is exact cosine search. Scores are clamped to 0–1 and the requested
  threshold is honored. Approximate vector indexes are not provisioned by this module.
- Text search treats input as literal terms joined by AND. Oracle Text tokenization
  and stopwords apply. Scores are `SCORE()/100`. The index synchronizes on commit.
- Hybrid search combines semantic and lexical scores using normalized weights
  (defaults 0.7 and 0.3). It includes semantic matches with no lexical match.
  The scores from the two engines are useful ranking signals, not calibrated probabilities.
- Metadata and label filters run in SQL before `topK`. Supported metadata filters are
  equality, inequality, numeric comparisons, membership, literal string contains/prefix/suffix,
  case-insensitive equality/contains, and AND/OR/NOT. Keys may contain letters, digits,
  underscores, dots, spaces and hyphens; each key denotes one top-level JSON property.
  Regex/`Like` and other unsupported operators throw explicitly.
- The repository stores documents, sections, chunks, structural metadata and optional
  raw document bytes. It supports root lookup, hierarchy traversal and cascading document deletion.
- This module does not model named entities or graph relationships; `findChunksForEntity`
  returns an empty list. It does not provide PGVector's trigram fuzzy matching.
  [Embabel Graph RAG](https://github.com/embabel/embabel-agent-rag-graph) is the separate
  graph implementation to consider when graph traversal is required.

Operations participate in Spring-managed transactions. Without one, JDBC autocommit
applies per statement; an entire document ingestion is not automatically atomic.
Oracle DDL commits implicitly, so provision the schema before application transactions.

## Development

From the repository root: `mvn -pl embabel-rag-oracle -am verify`.
`OracleStoreIntegrationTest` covers ingestion, vector search, filters before topK,
raw bytes, hierarchy deletion and embedding failure/recovery with Oracle Text disabled.
`OracleTextStoreIntegrationTest` separately covers full-text and hybrid search and
is skipped unless explicitly enabled. Both suites accept a running database URL.

### Testing against a running database

From the repository root, using a dedicated test user with `CREATE SESSION`,
`CREATE TABLE` and tablespace quota (Oracle Text is not needed):

```sh
export ORACLE_TEST_URL='jdbc:oracle:thin:@//localhost:1521/FREEPDB1'
export ORACLE_TEST_USER='embabel'
export ORACLE_TEST_PASSWORD='replace-me'
mvn -f embabel-rag-oracle/pom.xml -Dtest=OracleStoreIntegrationTest test
```

Alternatively supply `-Doracle.test.url=...`, `-Doracle.test.user=...` and
`-Doracle.test.password=...`; system properties take precedence over environment variables.
When the URL is set, Docker is never checked or started. Invalid credentials or an
unreachable database fail the tests, rather than falling back to Testcontainers.
The suite creates a uniquely named `EMBABEL_IT_*` table and its indexes, uses
3-dimensional deterministic embeddings without an API key, and drops its table
at the end. It never deletes the application's `EMBABEL_CONTENT_ELEMENTS` table.
If interrupted, its `EMBABEL_IT_*` table may need manual cleanup.

### Optional Oracle Text tests

On a database that has Oracle Text installed, use the same connection settings and
explicitly enable the separate suite:

```sh
mvn -f embabel-rag-oracle/pom.xml -Dtest=OracleTextStoreIntegrationTest \
  -Doracle.test.text.enabled=true test
```

`ORACLE_TEST_TEXT_ENABLED=true` is the equivalent environment option. Enabling this
suite on a database without Oracle Text produces a failure; it does not silently
skip missing components.

Without a URL, the core suite uses the slim Testcontainers image and the explicitly
enabled text suite uses the regular image. `ORACLE_TEST_IMAGE` or
`-Doracle.test.image=...` can override that optional container image. URL mode never
uses this setting or initializes Docker.

**Verified:** all 4 unit tests, 5 core integration tests, and 3 Oracle Text/hybrid
tests passed. Core integration tests used a running database URL; Text/hybrid
tests used Testcontainers with Oracle Text installed. See
[test verification and setup notes](../VERIFICATION.md).

[All RAG stores](../README.md)
