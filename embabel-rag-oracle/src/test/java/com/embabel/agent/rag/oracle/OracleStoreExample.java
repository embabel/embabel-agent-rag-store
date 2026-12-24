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
package com.embabel.agent.rag.oracle;

import com.embabel.agent.rag.model.Chunk;
import com.embabel.agent.rag.model.LeafSection;
import com.embabel.agent.rag.model.MaterializedDocument;
import com.embabel.common.core.types.TextSimilaritySearchRequest;
import com.embabel.common.ai.model.EmbeddingService;
import com.embabel.common.ai.model.PricingModel;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;

/**
 * Storage/vector-search example for a running Oracle database with native VECTOR support.
 * The deterministic fixture below is not a semantic embedding model.
 */
public class OracleStoreExample {
    public static void main(String[] args) {
        var env = System.getenv();
        var dataSource = new DriverManagerDataSource(
                env.getOrDefault("ORACLE_JDBC_URL", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"),
                env.getOrDefault("ORACLE_USER", "scott"),
                env.getOrDefault("ORACLE_PASSWORD", "tiger"));
        var store = OracleStore.builder()
                .withDataSource(dataSource)
                .withContentElementTable("embabel_vector_demo")
                .withOracleTextEnabled(false)
                .withEmbeddingService(new DemoEmbeddings())
                .build();
        var id = UUID.randomUUID().toString();
        var uri = "example:" + id;
        var document = new MaterializedDocument(id, uri, "Astronomy", Instant.now(),
                List.of(new LeafSection(id + "-section", null, "Galaxies",
                        "A galaxy contains billions of stars.", id, Map.of())),
                Map.of("source", "oracle-example"));
        try {
            store.writeAndChunkDocument(document);
            store.vectorSearch(TextSimilaritySearchRequest.create("galaxy", 0.5, 5), Chunk.class)
                    .forEach(result -> System.out.println(result.getMatch().getText()));
        } finally {
            store.deleteRootAndDescendants(uri);
        }
    }

    /** Fixed vectors for a repeatable database demonstration; replace with a real service for semantic search. */
    private static final class DemoEmbeddings implements EmbeddingService {
        @Override public String getName() { return "demo-fixture"; }
        @Override public String getProvider() { return "local"; }
        @Override public int getDimensions() { return 3; }
        @Override public PricingModel getPricingModel() { return PricingModel.usdPerToken(0, 0); }

        @Override public float[] embed(String text) {
            return text.toLowerCase(Locale.ROOT).contains("galaxy")
                    ? new float[]{1, 0, 0} : new float[]{0, 1, 0};
        }

        @Override public List<float[]> embed(List<String> texts) {
            return texts.stream().map(this::embed).toList();
        }
    }
}
