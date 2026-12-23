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

import com.embabel.agent.rag.ingestion.ChunkTransformer
import com.embabel.agent.rag.ingestion.ContentChunker
import com.embabel.agent.rag.ingestion.RetrievableEnhancer
import com.embabel.common.ai.model.EmbeddingService
import org.springframework.jdbc.core.simple.JdbcClient
import javax.sql.DataSource

/** Immutable builder. build() provisions the schema; buildWithoutProvision() uses an existing schema. */
data class OracleStoreBuilder(
    private val dataSource: DataSource? = null,
    private val jdbcClient: JdbcClient? = null,
    private val properties: OracleStoreProperties = OracleStoreProperties(),
    private val embeddingService: EmbeddingService? = null,
    private val chunkerConfig: ContentChunker.Config = ContentChunker.Config(),
    private val chunkTransformer: ChunkTransformer = ChunkTransformer.NO_OP,
    private val enhancers: List<RetrievableEnhancer> = emptyList(),
) {
    fun withDataSource(value: DataSource) = copy(dataSource = value)
    fun withJdbcClient(value: JdbcClient) = copy(jdbcClient = value)
    fun withName(value: String) = copy(properties = properties.copy(name = value))
    fun withContentElementTable(value: String) = copy(properties = properties.copy(contentElementTable = value))
    fun withEmbeddingDimension(value: Int) = copy(properties = properties.copy(embeddingDimension = value))
    /** Disable Oracle Text when only content storage and vector search are needed. */
    fun withOracleTextEnabled(value: Boolean) = copy(properties = properties.copy(oracleTextEnabled = value))
    fun withEmbeddingService(value: EmbeddingService) = copy(embeddingService = value)
    fun withChunkerConfig(value: ContentChunker.Config) = copy(chunkerConfig = value)
    fun withChunkTransformer(value: ChunkTransformer) = copy(chunkTransformer = value)
    fun withEnhancers(value: List<RetrievableEnhancer>) = copy(enhancers = value)
    fun withHybridWeights(vector: Double, text: Double) =
        copy(properties = properties.copy(vectorWeight = vector, textWeight = text))

    fun build(): OracleStore = buildWithoutProvision().also { it.provision() }

    fun buildWithoutProvision(): OracleStore = OracleStore(
        jdbcClient ?: dataSource?.let(JdbcClient::create)
            ?: throw IllegalStateException("A DataSource or JdbcClient is required"),
        properties.copy(embeddingDimension = embeddingService?.dimensions ?: properties.embeddingDimension),
        chunkerConfig, chunkTransformer, embeddingService, enhancers,
    )
}
