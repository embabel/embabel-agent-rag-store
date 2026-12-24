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
import org.junit.jupiter.api.condition.EnabledIf

/** Explicitly opt in on a database with Oracle Text installed. */
@EnabledIf("textTestsEnabled")
class OracleTextStoreIntegrationTest : OracleDatabaseTestSupport(true) {
    companion object {
        @JvmStatic
        fun textTestsEnabled(): Boolean = setting("text.enabled")?.equals("true", ignoreCase = true) == true
    }

    @Test fun `text and hybrid apply filters before topK`() {
        store.onNewRetrievables(listOf(chunk("a", "other", "galaxy telescope"), chunk("b", "mine", "galaxy observatory")))
        val filter = PropertyFilter.eq("tenant", "mine")
        val label = EntityFilter.hasAnyLabel("Chunk")
        assertEquals("b", store.textSearchWithFilter(request("galaxy", 1), Chunk::class.java, filter, label).single().match.id)
        assertEquals("b", store.hybridSearch(request("galaxy", 1), Chunk::class.java, filter, label).single().match.id)
        assertTrue(store.textSearch(request("+++"), Chunk::class.java).isEmpty())
    }

    @Test fun `hybrid includes semantic matches with no lexical match`() {
        store.onNewRetrievables(listOf(chunk("semantic", "mine", "unrelated vocabulary")))
        assertEquals("semantic", store.hybridSearch(request("galaxy"), Chunk::class.java).single().match.id)
        assertTrue(store.textSearch(request("galaxy"), Chunk::class.java).isEmpty())
    }

    @Test fun `provision is repeatable and text only mode needs no embedding service`() {
        store.provision()
        val textOnly = OracleStore.builder().withJdbcClient(jdbc).withContentElementTable(testTable).withEmbeddingDimension(3).withOracleTextEnabled(true).buildWithoutProvision()
        textOnly.onNewRetrievables(listOf(chunk("a", "mine", "galaxy")))
        assertEquals("a", textOnly.textSearch(request("galaxy"), Chunk::class.java).single().match.id)
        assertThrows(IllegalStateException::class.java) { textOnly.vectorSearch(request("galaxy"), Chunk::class.java) }
    }
}
