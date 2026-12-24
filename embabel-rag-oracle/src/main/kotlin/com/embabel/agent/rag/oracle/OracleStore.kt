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
import com.embabel.agent.rag.ingestion.ChunkTransformer
import com.embabel.agent.rag.ingestion.ContentChunker
import com.embabel.agent.rag.ingestion.RetrievableEnhancer
import com.embabel.agent.rag.model.*
import com.embabel.agent.rag.service.CoreSearchOperations
import com.embabel.agent.rag.service.FilteringTextSearch
import com.embabel.agent.rag.service.FilteringVectorSearch
import com.embabel.agent.rag.service.TextQueryMode
import com.embabel.agent.rag.store.AbstractChunkingContentElementRepository
import com.embabel.agent.rag.store.ContentElementRepositoryInfo
import com.embabel.agent.rag.store.DocumentDeletionResult
import com.embabel.common.ai.model.EmbeddingService
import com.embabel.common.core.types.SimilarityResult
import com.embabel.common.core.types.TextSimilaritySearchRequest
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.core.support.SqlBinaryValue
import java.sql.ResultSet
import java.sql.Types
import java.time.Instant

/** Oracle 23ai+ content store. Uses exact cosine search and optionally an Oracle Text CONTEXT index. */
class OracleStore @JvmOverloads constructor(
    private val jdbcClient: JdbcClient,
    private val properties: OracleStoreProperties = OracleStoreProperties(),
    chunkerConfig: ContentChunker.Config = ContentChunker.Config(),
    chunkTransformer: ChunkTransformer = ChunkTransformer.NO_OP,
    private val embeddingService: EmbeddingService? = null,
    override val enhancers: List<RetrievableEnhancer> = emptyList(),
) : AbstractChunkingContentElementRepository(chunkerConfig, chunkTransformer),
    CoreSearchOperations, FilteringTextSearch, FilteringVectorSearch {

    private val table = properties.contentElementTable
    private val mapper = JsonMapper.builder().build()
    private val filters = OracleFilterConverter()
    override val name: String get() = properties.name
    override val supportedQueryModes = setOf(TextQueryMode.LITERAL)
    override val luceneSyntaxNotes = "Plain text terms; all terms must match. Oracle Text tokenization applies. No query operators."

    init {
        require(embeddingService == null || embeddingService.dimensions == properties.embeddingDimension) {
            "EmbeddingService dimensions must match the configured table dimension"
        }
    }

    companion object {
        @JvmStatic fun builder() = OracleStoreBuilder()
    }

    override fun provision() {
        // Ignore only the Oracle 'object already exists' error; privilege and syntax failures propagate.
        ddl("""CREATE TABLE $table (
            id VARCHAR2(255 CHAR) PRIMARY KEY,
            uri VARCHAR2(4000 CHAR),
            element_kind VARCHAR2(32 CHAR) NOT NULL,
            title VARCHAR2(4000 CHAR),
            text CLOB, urtext CLOB,
            parent_id VARCHAR2(255 CHAR),
            labels CLOB CHECK (labels IS JSON),
            metadata CLOB CHECK (metadata IS JSON),
            embedding VECTOR(${properties.embeddingDimension}, FLOAT32),
            ingestion_timestamp VARCHAR2(40 CHAR),
            raw_content BLOB, content_type VARCHAR2(255 CHAR)
        )""")
        ddl("CREATE INDEX ${table}_parent_idx ON $table(parent_id)")
        if (properties.oracleTextEnabled) {
            ddl("CREATE INDEX ${table}_text_idx ON $table(text) INDEXTYPE IS CTXSYS.CONTEXT PARAMETERS ('SYNC (ON COMMIT)')")
        }
    }

    private fun ddl(statement: String) {
        jdbcClient.sql("BEGIN EXECUTE IMMEDIATE '${statement.replace("'", "''")}'; EXCEPTION WHEN OTHERS THEN IF SQLCODE != -955 THEN RAISE; END IF; END;").update()
    }

    override fun onNewRetrievables(retrievables: List<Retrievable>) {
        embedAndPersist(retrievables, embeddingService) { chunks, vectors ->
            chunks.forEach { persist(it, vectors[it.id], replaceEmbedding = true) }
        }
    }

    override fun saveChunks(chunks: List<Chunk>) { /* embedAndPersist writes every chunk once. */ }
    override fun createInternalRelationships(root: NavigableDocument) { /* Stored in parent_id. */ }
    override fun commit() { /* JdbcClient participates in Spring transactions or JDBC autocommit. */ }

    override fun save(element: ContentElement): ContentElement = persist(element)

    private fun persist(element: ContentElement, embedding: FloatArray? = null, replaceEmbedding: Boolean = false): ContentElement {
        val chunk = element as? Chunk
        val kind = when (element) {
            is Chunk -> "Chunk"
            is ContentRoot -> "Document"
            is LeafSection -> "LeafSection"
            is ContainerSection -> "ContainerSection"
            else -> "ContentElement"
        }
        val vectorUpdate = if (replaceEmbedding) ", e.embedding = TO_VECTOR(:embedding)" else ""
        val vectorInsert = if (replaceEmbedding) "TO_VECTOR(:embedding)" else "NULL"
        val sql = """MERGE INTO $table e USING (SELECT :id id FROM dual) s ON (e.id = s.id)
            WHEN MATCHED THEN UPDATE SET e.uri=:uri, e.element_kind=:kind, e.title=:title,
                e.text=:text, e.urtext=:urtext, e.parent_id=:parentId, e.labels=:labels,
                e.metadata=:metadata, e.ingestion_timestamp=:timestamp $vectorUpdate
            WHEN NOT MATCHED THEN INSERT
                (id,uri,element_kind,title,text,urtext,parent_id,labels,metadata,ingestion_timestamp,embedding)
                VALUES (:id,:uri,:kind,:title,:text,:urtext,:parentId,:labels,:metadata,:timestamp,$vectorInsert)
        """
        val metadata = element.metadata + (chunk?.structure?.toMetadata() ?: emptyMap())
        val query = jdbcClient.sql(sql)
            .param("id", element.id).param("uri", element.uri, Types.VARCHAR).param("kind", kind)
            .param("title", (element as? ContentRoot)?.title ?: (element as? Section)?.title, Types.VARCHAR)
            .param("text", chunk?.text ?: (element as? LeafSection)?.text, Types.CLOB)
            .param("urtext", chunk?.urtext, Types.CLOB)
            .param("parentId", (element as? HierarchicalContentElement)?.parentId, Types.VARCHAR)
            .param("labels", mapper.writeValueAsString(element.labels()), Types.CLOB)
            .param("metadata", mapper.writeValueAsString(metadata), Types.CLOB)
            .param("timestamp", (element as? ContentRoot)?.ingestionTimestamp?.toString(), Types.VARCHAR)
        if (replaceEmbedding) query.param("embedding", embedding?.let(::vectorLiteral), Types.CLOB)
        query.update()
        return element
    }

    private fun vectorLiteral(vector: FloatArray): String {
        require(vector.size == properties.embeddingDimension) { "Unexpected embedding dimension: ${vector.size}" }
        require(vector.all { it.isFinite() } && vector.any { it != 0f }) { "Cosine search requires finite, nonzero vectors" }
        return vector.joinToString(",", "[", "]")
    }

    override fun supportsType(type: String) = type == Chunk::class.java.simpleName

    override fun <T : Retrievable> textSearch(request: TextSimilaritySearchRequest, clazz: Class<T>) =
        textSearchWithFilter(request, clazz, null, null)

    override fun <T : Retrievable> vectorSearch(request: TextSimilaritySearchRequest, clazz: Class<T>) =
        vectorSearchWithFilter(request, clazz, null, null)

    override fun <T : Retrievable> textSearchWithFilter(
        request: TextSimilaritySearchRequest, clazz: Class<T>, metadataFilter: PropertyFilter?, entityFilter: EntityFilter?,
    ): List<SimilarityResult<T>> = search(request, clazz, metadataFilter, entityFilter, "text")

    override fun <T : Retrievable> vectorSearchWithFilter(
        request: TextSimilaritySearchRequest, clazz: Class<T>, metadataFilter: PropertyFilter?, entityFilter: EntityFilter?,
    ): List<SimilarityResult<T>> = search(request, clazz, metadataFilter, entityFilter, "vector")

    @JvmOverloads
    fun <T : Retrievable> hybridSearch(
        request: TextSimilaritySearchRequest, clazz: Class<T>, metadataFilter: PropertyFilter? = null, entityFilter: EntityFilter? = null,
    ): List<SimilarityResult<T>> = search(request, clazz, metadataFilter, entityFilter, "hybrid")

    private fun <T : Retrievable> search(
        request: TextSimilaritySearchRequest, clazz: Class<T>, metadataFilter: PropertyFilter?, entityFilter: EntityFilter?, mode: String,
    ): List<SimilarityResult<T>> {
        if (mode != "vector") {
            check(properties.oracleTextEnabled) {
                "Oracle Text is disabled. Text and hybrid search require Oracle Text and oracleTextEnabled=true. Use vectorSearch instead."
            }
        }
        require(clazz == Chunk::class.java) { "OracleStore searches return Chunk only" }
        require(request.topK > 0) { "topK must be positive" }
        require(request.similarityThreshold.isFinite()) { "similarityThreshold must be finite" }
        val terms = Regex("[\\p{L}\\p{N}_]+").findAll(request.query).map { "{${it.value}}" }.toList()
        if (mode == "text" && terms.isEmpty()) return emptyList()
        val filter = filters.convert(metadataFilter, entityFilter)
        val vector = if (mode != "text") vectorLiteral(
            checkNotNull(embeddingService) { "EmbeddingService is required for vector and hybrid search" }.embed(request.query)
        ) else null
        val lexical = mode != "vector" && terms.isNotEmpty()
        val cte = if (lexical) "WITH lexical AS (SELECT id, SCORE(1)/100.0 score FROM $table WHERE CONTAINS(text, :query, 1) > 0)" else ""
        val from = when {
            mode == "text" -> "$table e JOIN lexical l ON e.id=l.id"
            lexical -> "$table e LEFT JOIN lexical l ON e.id=l.id"
            else -> "$table e"
        }
        val similarity = "GREATEST(0, 1 - VECTOR_DISTANCE(e.embedding, TO_VECTOR(:embedding), COSINE))"
        val score = when (mode) {
            "text" -> "l.score"
            "vector" -> similarity
            else -> "(:vectorWeight * NVL($similarity, 0) + :textWeight * ${if (lexical) "NVL(l.score,0)" else "0"}) / :totalWeight"
        }
        val candidates = if (mode == "vector") "AND e.embedding IS NOT NULL" else if (mode == "hybrid")
            "AND (e.embedding IS NOT NULL ${if (lexical) "OR l.id IS NOT NULL" else ""})" else ""
        val sql = """$cte SELECT * FROM (
            SELECT e.*, $score score FROM $from
            WHERE e.element_kind='Chunk' $candidates AND (${filter.clause})
        ) WHERE score >= :threshold ORDER BY score DESC, id FETCH FIRST :topK ROWS ONLY"""
        val query = jdbcClient.sql(sql).param("threshold", request.similarityThreshold).param("topK", request.topK)
            .params(filter.parameters)
        if (lexical) query.param("query", terms.joinToString(" AND "))
        if (vector != null) query.param("embedding", vector, Types.CLOB)
        if (mode == "hybrid") query.param("vectorWeight", properties.vectorWeight)
            .param("textWeight", properties.textWeight).param("totalWeight", properties.vectorWeight + properties.textWeight)
        return query.query { rs, _ -> SimilarityResult<T>(clazz.cast(read(rs)), rs.getDouble("score")) }.list()
    }

    override fun findById(id: String): ContentElement? = jdbcClient.sql("SELECT * FROM $table WHERE id=:id")
        .param("id", id).query { rs, _ -> read(rs) }.optional().orElse(null)

    override fun <C : ContentElement> findAll(clazz: Class<C>): Iterable<C> =
        jdbcClient.sql("SELECT * FROM $table ORDER BY id").query { rs, _ -> read(rs) }.list()
            .filter(clazz::isInstance).map(clazz::cast)

    override fun findAllChunksById(chunkIds: List<String>): Iterable<Chunk> = chunkIds.distinct().chunked(500).flatMap { ids ->
        jdbcClient.sql("SELECT * FROM $table WHERE element_kind='Chunk' AND id IN (:ids)")
            .param("ids", ids).query { rs, _ -> read(rs) as Chunk }.list()
    }

    override fun findContentRootByUri(uri: String): ContentRoot? = jdbcClient.sql(
        "SELECT * FROM $table WHERE uri=:uri AND element_kind='Document'"
    ).param("uri", uri).query { rs, _ -> read(rs) as ContentRoot }.optional().orElse(null)

    override fun existsRootWithUri(uri: String) = jdbcClient.sql(
        "SELECT COUNT(*) FROM $table WHERE uri=:uri AND element_kind='Document'"
    ).param("uri", uri).query(Int::class.java).single() > 0

    override fun deleteRootAndDescendants(uri: String): DocumentDeletionResult? {
        if (!existsRootWithUri(uri)) return null
        val count = jdbcClient.sql("""DELETE FROM $table WHERE id IN (
            SELECT id FROM $table START WITH uri=:uri AND element_kind='Document'
            CONNECT BY NOCYCLE PRIOR id = parent_id
        )""").param("uri", uri).update()
        return DocumentDeletionResult(rootUri = uri, deletedCount = count)
    }

    override fun findChunksForEntity(entityId: String): List<Chunk> = emptyList()

    override fun info(): ContentElementRepositoryInfo = jdbcClient.sql("""SELECT COUNT(*) total,
        COUNT(CASE WHEN element_kind='Chunk' THEN 1 END) chunks,
        COUNT(CASE WHEN element_kind='Document' THEN 1 END) documents FROM $table""")
        .query { rs, _ -> OracleRepositoryInfo(rs.getInt("chunks"), rs.getInt("documents"), rs.getInt("total"), embeddingService != null) }.single()

    fun saveDocumentWithContent(element: ContentRoot, rawContent: ByteArray, contentType: String): ContentElement {
        save(element)
        jdbcClient.sql("UPDATE $table SET raw_content=:content, content_type=:type WHERE id=:id")
            .param("content", SqlBinaryValue(rawContent), Types.BLOB).param("type", contentType).param("id", element.id).update()
        return element
    }

    fun getRawContent(documentId: String): OracleDocumentContent? = jdbcClient.sql(
        "SELECT raw_content, content_type FROM $table WHERE id=:id AND element_kind='Document' AND raw_content IS NOT NULL"
    ).param("id", documentId).query { rs, _ -> OracleDocumentContent(rs.getBytes("raw_content"), rs.getString("content_type")) }
        .optional().orElse(null)

    private fun read(rs: ResultSet): ContentElement {
        @Suppress("UNCHECKED_CAST")
        val metadata = mapper.readValue(rs.getString("metadata"), Map::class.java) as Map<String, Any?>
        val id = rs.getString("id")
        val uri = rs.getString("uri")
        val parent = rs.getString("parent_id")
        val title = rs.getString("title") ?: ""
        return when (rs.getString("element_kind")) {
            "Chunk" -> Chunk.create(id=id, text=rs.getString("text") ?: "", urtext=rs.getString("urtext") ?: "",
                parentId=parent ?: "", metadata=metadata)
            "Document" -> OracleContentRoot(id, uri, title, Instant.parse(rs.getString("ingestion_timestamp")), metadata)
            "LeafSection" -> LeafSection(id=id, uri=uri, title=title, text=rs.getString("text") ?: "", parentId=parent, metadata=metadata)
            "ContainerSection" -> OracleContainerSection(id, uri, title, parent, metadata)
            else -> OracleContentElement(id, uri, parent, metadata, mapper.readValue(rs.getString("labels"), Array<String>::class.java).toSet())
        }
    }
}

private data class OracleRepositoryInfo(
    override val chunkCount: Int, override val documentCount: Int, override val contentElementCount: Int,
    override val hasEmbeddings: Boolean, override val isPersistent: Boolean = true,
) : ContentElementRepositoryInfo
private data class OracleContentRoot(
    override val id: String, override val uri: String, override val title: String,
    override val ingestionTimestamp: Instant, override val metadata: Map<String, Any?>,
) : ContentRoot
private data class OracleContainerSection(
    override val id: String, override val uri: String?, override val title: String,
    override val parentId: String?, override val metadata: Map<String, Any?>,
) : ContainerSection
private data class OracleContentElement(
    override val id: String, override val uri: String?, override val parentId: String?,
    override val metadata: Map<String, Any?>, private val storedLabels: Set<String>,
) : HierarchicalContentElement {
    override fun labels() = storedLabels
}
class OracleDocumentContent(val rawContent: ByteArray, val contentType: String)
