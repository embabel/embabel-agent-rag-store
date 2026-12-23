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

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("embabel.rag.oracle")
data class OracleStoreProperties(
    val name: String = "oracle-store",
    val contentElementTable: String = "embabel_content_elements",
    val embeddingDimension: Int = 1536,
    val vectorWeight: Double = 0.7,
    val textWeight: Double = 0.3,
    val initializeSchema: Boolean = true,
    val oracleTextEnabled: Boolean = true,
) {
    init {
        require(contentElementTable.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,99}"))) {
            "contentElementTable must be an unquoted Oracle identifier of at most 100 characters"
        }
        require(embeddingDimension in 1..65535) { "embeddingDimension must be between 1 and 65535" }
        require(vectorWeight.isFinite() && textWeight.isFinite() &&
            vectorWeight >= 0 && textWeight >= 0 && vectorWeight + textWeight > 0) {
            "Hybrid weights must be finite, nonnegative and have a positive sum"
        }
    }
}
