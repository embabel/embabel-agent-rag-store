/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.agent.rag.oracle

import com.embabel.agent.rag.model.Chunk
import com.embabel.common.ai.model.EmbeddingService
import com.embabel.common.core.types.TextSimilaritySearchRequest
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.mockito.Mockito.*
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.DockerClientFactory
import org.testcontainers.oracle.OracleContainer
import org.testcontainers.utility.MountableFile
import java.nio.file.Path
import java.util.UUID

/** Shared connection lifecycle. URL mode never initializes Docker. Each suite owns a separate table. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class OracleDatabaseTestSupport(private val oracleTextEnabled: Boolean) {
    private var oracle: OracleContainer? = null
    private lateinit var dataSource: DriverManagerDataSource
    protected val testTable = "embabel_it_" + UUID.randomUUID().toString().replace("-", "").take(16)
    protected lateinit var jdbc: JdbcClient
    protected lateinit var store: OracleStore
    protected lateinit var embeddings: EmbeddingService

    companion object {
        fun setting(key: String): String? =
            System.getProperty("oracle.test.$key")?.takeIf { it.isNotBlank() }
                ?: System.getenv("ORACLE_TEST_${key.uppercase().replace('.', '_')}")?.takeIf { it.isNotBlank() }
    }

    @BeforeAll
    fun startDatabase() {
        val url = setting("url")
        if (url != null) {
            dataSource = DriverManagerDataSource(url,
                requireNotNull(setting("user")) { "Set ORACLE_TEST_USER or oracle.test.user" },
                requireNotNull(setting("password")) { "Set ORACLE_TEST_PASSWORD or oracle.test.password" })
        } else {
            assumeTrue(DockerClientFactory.instance().isDockerAvailable, "Docker unavailable; supply ORACLE_TEST_URL to use a running database")
            val image = setting("image") ?: if (oracleTextEnabled)
                "gvenzl/oracle-free:23.26.0-faststart" else "gvenzl/oracle-free:23.26.0-slim-faststart"
            val container = OracleContainer(image).withUsername("embabel").withPassword("embabel")
            if (oracleTextEnabled) container.withCopyFileToContainer(
                MountableFile.forHostPath(Path.of("init-oracle.sql")), "/container-entrypoint-initdb.d/01-embabel.sql")
            oracle = container
            container.start()
            dataSource = DriverManagerDataSource(container.jdbcUrl, container.username, container.password)
        }
    }

    @AfterAll
    fun stopDatabase() {
        try {
            if (::dataSource.isInitialized) JdbcClient.create(dataSource).sql(
                "BEGIN EXECUTE IMMEDIATE 'DROP TABLE $testTable PURGE'; EXCEPTION WHEN OTHERS THEN IF SQLCODE != -942 THEN RAISE; END IF; END;"
            ).update()
        } finally {
            oracle?.stop()
        }
    }

    @BeforeEach
    fun setup() {
        jdbc = JdbcClient.create(dataSource)
        embeddings = mock(EmbeddingService::class.java)
        `when`(embeddings.dimensions).thenReturn(3)
        `when`(embeddings.embed(anyString())).thenReturn(floatArrayOf(1f, 0f, 0f))
        `when`(embeddings.embed(anyList<String>())).thenAnswer { call ->
            (call.arguments[0] as List<*>).map { floatArrayOf(1f, 0f, 0f) }
        }
        store = OracleStore.builder().withJdbcClient(jdbc).withContentElementTable(testTable)
            .withOracleTextEnabled(oracleTextEnabled).withEmbeddingService(embeddings).build()
        jdbc.sql("DELETE FROM $testTable").update()
    }

    protected fun chunk(id: String, tenant: String, text: String) = Chunk.create(
        id=id, text=text, parentId="root", metadata=mapOf("tenant" to tenant, "rank" to 2, "tag" to "100%_literal")
    )
    protected fun request(q: String, k: Int = 10, threshold: Double = 0.0) =
        TextSimilaritySearchRequest(q, topK=k, similarityThreshold=threshold)

}
