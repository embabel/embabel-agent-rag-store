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

import com.embabel.agent.filter.PropertyFilter
import com.embabel.agent.rag.filter.EntityFilter
import com.embabel.agent.rag.model.*
import com.embabel.agent.rag.store.EmbeddingIncompleteException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/** Core database tests: native VECTOR and JDBC only; Oracle Text is disabled. */
class OracleStoreIntegrationTest : OracleDatabaseTestSupport(false) {
    @Test fun `vector search applies filters before topK`() {
        store.onNewRetrievables(listOf(chunk("a", "other", "galaxy telescope"), chunk("b", "mine", "galaxy observatory")))
        val filter = PropertyFilter.eq("tenant", "mine")
        val label = EntityFilter.hasAnyLabel("Chunk")
        assertEquals("b", store.vectorSearchWithFilter(request("galaxy", 1), Chunk::class.java, filter, label).single().match.id)
        assertTrue(store.vectorSearch(request("galaxy", threshold=1.1), Chunk::class.java).isEmpty())
    }

    @Test fun `metadata filters bind values and escape wildcards`() {
        store.onNewRetrievables(listOf(chunk("a", "O'Reilly", "galaxy"), chunk("b", "other", "galaxy")))
        val filter = PropertyFilter.And(listOf(PropertyFilter.eq("tenant", "O'Reilly"), PropertyFilter.gte("rank", 2)))
        assertEquals("a", store.vectorSearchWithFilter(request("galaxy"), Chunk::class.java, filter, null).single().match.id)
        assertEquals(2, store.vectorSearchWithFilter(request("galaxy"), Chunk::class.java, PropertyFilter.Contains("tag", "%_"), null).size)
        assertTrue(store.vectorSearchWithFilter(request("galaxy"), Chunk::class.java, PropertyFilter.Contains("tag", "100X"), null).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            store.vectorSearchWithFilter(request("galaxy"), Chunk::class.java, PropertyFilter.eq("bad'key", "x"), null)
        }
    }

    @Test fun `document ingestion preserves hierarchy content and metadata then deletes descendants`() {
        val document = MaterializedDocument(id="doc", uri="test:document", title="Astronomy",
            children=listOf(LeafSection(id="leaf", title="Stars", text="A galaxy contains many stars.", parentId="doc")),
            metadata=mapOf("tenant" to "mine"))
        val ids = store.writeAndChunkDocument(document)
        assertFalse(ids.isEmpty())
        assertEquals(ids.size, store.findAllChunksById(ids).count())
        assertEquals("Astronomy", store.findContentRootByUri(document.uri)!!.title)
        val c = store.findAllChunksById(ids).first()
        assertEquals("mine", c.metadata["tenant"])
        assertEquals("doc", c.structure.rootDocumentId)
        assertEquals("doc", store.pathFromRoot(c)!!.first())
        val bytes = "original content".toByteArray()
        store.saveDocumentWithContent(document, bytes, "text/plain")
        assertArrayEquals(bytes, store.getRawContent("doc")!!.rawContent)
        assertEquals(1, store.info().documentCount)
        assertNotNull(store.deleteRootAndDescendants(document.uri))
        assertEquals(0, store.info().contentElementCount)
        assertNull(store.deleteRootAndDescendants(document.uri))
    }

    @Test fun `incomplete embedding persists chunks and clears previous vectors`() {
        val c = chunk("a", "mine", "galaxy")
        store.onNewRetrievables(listOf(c))
        `when`(embeddings.embed(anyList<String>())).thenThrow(IllegalStateException("provider unavailable"))
        assertThrows(EmbeddingIncompleteException::class.java) { store.onNewRetrievables(listOf(c)) }
        assertNotNull(store.findById("a"))
        assertTrue(store.vectorSearch(request("galaxy"), Chunk::class.java).isEmpty())
        `when`(embeddings.embed(anyList<String>())).thenReturn(listOf(floatArrayOf(1f, 0f, 0f)))
        store.reembedChunks(listOf("a"))
        assertEquals("a", store.vectorSearch(request("galaxy"), Chunk::class.java).single().match.id)
    }

    @Test fun `core provisioning creates no Oracle Text index and needs no embedding provider for storage`() {
        store.provision()
        val domainIndexes = jdbc.sql("SELECT COUNT(*) FROM user_indexes WHERE table_name=:tableName AND index_type='DOMAIN'")
            .param("tableName", testTable.uppercase()).query(Int::class.java).single()
        assertEquals(0, domainIndexes)
        val storageOnly = OracleStore.builder().withJdbcClient(jdbc).withContentElementTable(testTable)
            .withEmbeddingDimension(3).withOracleTextEnabled(false).buildWithoutProvision()
        storageOnly.onNewRetrievables(listOf(chunk("a", "mine", "galaxy")))
        assertNotNull(storageOnly.findById("a"))
        assertThrows(IllegalStateException::class.java) { storageOnly.vectorSearch(request("galaxy"), Chunk::class.java) }
        assertThrows(IllegalStateException::class.java) { storageOnly.textSearch(request("+++"), Chunk::class.java) }
        assertThrows(IllegalStateException::class.java) { store.hybridSearch(request("galaxy"), Chunk::class.java) }
    }
}
