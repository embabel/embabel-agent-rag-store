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
import com.embabel.common.core.types.TextSimilaritySearchRequest
import com.embabel.common.ai.model.EmbeddingService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import javax.sql.DataSource

class OracleAutoConfigurationTest {
    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(OracleAutoConfiguration::class.java))
        .withPropertyValues("embabel.rag.oracle.initialize-schema=false", "embabel.rag.oracle.name=configured-store", "embabel.rag.oracle.oracle-text-enabled=false")

    @Test fun `requires datasource and binds properties without provisioning`() {
        runner.run { assertEquals(0, it.getBeansOfType(OracleStore::class.java).size) }
        val ds = mock(DataSource::class.java)
        runner.withBean(DataSource::class.java, { ds }).run {
            assertNull(it.startupFailure)
            assertEquals("configured-store", it.getBean(OracleStore::class.java).name)
            val store = it.getBean(OracleStore::class.java)
            val request = TextSimilaritySearchRequest("+++", topK = 1, similarityThreshold = 0.0)
            assertThrows(IllegalStateException::class.java) { store.textSearch(request, Chunk::class.java) }
            assertThrows(IllegalStateException::class.java) { store.hybridSearch(request, Chunk::class.java) }
            assertThrows(IllegalStateException::class.java) { store.textSearchWithFilter(request, Chunk::class.java, null, null) }
            verifyNoInteractions(ds)
        }
    }

    @Test fun `backs off for application supplied store`() {
        val supplied = mock(OracleStore::class.java)
        runner.withBean(DataSource::class.java, { mock(DataSource::class.java) })
            .withBean(OracleStore::class.java, { supplied }).run {
                assertNull(it.startupFailure)
                assertEquals(1, it.getBeansOfType(OracleStore::class.java).size)
                assertSame(supplied, it.getBean(OracleStore::class.java))
            }
    }

    @Test fun `infers dimensions from embedding service`() {
        val embedding = mock(EmbeddingService::class.java)
        `when`(embedding.dimensions).thenReturn(3)
        runner.withBean(DataSource::class.java, { mock(DataSource::class.java) })
            .withBean(EmbeddingService::class.java, { embedding }).run {
                assertNull(it.startupFailure)
                assertNotNull(it.getBean(OracleStore::class.java))
            }
    }

    @Test fun `rejects invalid identifiers and weights before SQL execution`() {
        assertThrows(IllegalArgumentException::class.java) { OracleStoreProperties(contentElementTable="content;DROP TABLE x") }
        assertThrows(IllegalArgumentException::class.java) { OracleStoreProperties(embeddingDimension=0) }
        assertThrows(IllegalArgumentException::class.java) { OracleStoreProperties(vectorWeight=0.0, textWeight=0.0) }
        assertThrows(IllegalArgumentException::class.java) { OracleStoreProperties(vectorWeight=Double.NaN) }
    }
}
