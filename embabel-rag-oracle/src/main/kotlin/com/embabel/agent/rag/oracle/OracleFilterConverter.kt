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

internal data class OracleSqlFilter(val clause: String, val parameters: Map<String, Any>)

/** Filters execute in Oracle before topK. Unsupported operators fail explicitly. */
internal class OracleFilterConverter {
    fun convert(metadata: PropertyFilter?, entity: EntityFilter?): OracleSqlFilter {
        val parameters = linkedMapOf<String, Any>()
        fun bind(value: Any): String {
            val key = "filter${parameters.size}"
            parameters[key] = value
            return ":$key"
        }
        fun path(key: String): String {
            require(key.matches(Regex("[A-Za-z0-9_. -]+"))) { "Unsupported metadata key: $key" }
            return "$.\"$key\""
        }
        fun value(key: String, numeric: Boolean = false): String =
            "JSON_VALUE(e.metadata, '${path(key)}' RETURNING ${if (numeric) "NUMBER" else "VARCHAR2(4000)"} NULL ON ERROR)"
        fun eq(key: String, v: Any?): String = if (v == null) {
            "JSON_EXISTS(e.metadata, '${path(key)}?(@ == null)')"
        } else {
            "JSON_EXISTS(e.metadata, '${path(key)}?(@ == \$v)' PASSING ${bind(v)} AS \"v\")"
        }
        fun escaped(v: String) = v.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        fun like(key: String, pattern: String, ignoreCase: Boolean = false): String {
            val column = value(key)
            return "${if (ignoreCase) "LOWER($column)" else column} LIKE ${bind(if (ignoreCase) pattern.lowercase() else pattern)} ESCAPE '!'"
        }
        fun visit(f: PropertyFilter): String = when (f) {
            is PropertyFilter.Eq -> eq(f.key, f.value)
            is PropertyFilter.Ne -> "NOT (${eq(f.key, f.value)})"
            is PropertyFilter.Gt -> "${value(f.key, true)} > ${bind(f.value)}"
            is PropertyFilter.Gte -> "${value(f.key, true)} >= ${bind(f.value)}"
            is PropertyFilter.Lt -> "${value(f.key, true)} < ${bind(f.value)}"
            is PropertyFilter.Lte -> "${value(f.key, true)} <= ${bind(f.value)}"
            is PropertyFilter.In -> f.values.joinToString(" OR ", "(", ")") { eq(f.key, it) }.let { if (f.values.isEmpty()) "1=0" else it }
            is PropertyFilter.Nin -> "NOT (${visit(PropertyFilter.In(f.key, f.values))})"
            is PropertyFilter.Contains -> like(f.key, "%${escaped(f.value)}%")
            is PropertyFilter.ContainsIgnoreCase -> like(f.key, "%${escaped(f.value)}%", true)
            is PropertyFilter.StartsWith -> like(f.key, "${escaped(f.value)}%")
            is PropertyFilter.EndsWith -> like(f.key, "%${escaped(f.value)}")
            is PropertyFilter.EqIgnoreCase -> "LOWER(${value(f.key)}) = ${bind(f.value.lowercase())}"
            is PropertyFilter.And -> if (f.filters.isEmpty()) "1=1" else f.filters.joinToString(" AND ") { "(${visit(it)})" }
            is PropertyFilter.Or -> if (f.filters.isEmpty()) "1=0" else f.filters.joinToString(" OR ") { "(${visit(it)})" }
            is PropertyFilter.Not -> "NOT (${visit(f.filter)})"
            is EntityFilter.HasAnyLabel -> f.labels.joinToString(" OR ", "(", ")") {
                "JSON_EXISTS(e.labels, '$[*]?(@ == \$label)' PASSING ${bind(it)} AS \"label\")"
            }
            else -> throw IllegalArgumentException("Unsupported Oracle filter: ${f.javaClass.simpleName}")
        }
        val clause = listOfNotNull(metadata, entity).joinToString(" AND ") { "(${visit(it)})" }
        return OracleSqlFilter(if (clause.isEmpty()) "1=1" else clause, parameters)
    }
}
