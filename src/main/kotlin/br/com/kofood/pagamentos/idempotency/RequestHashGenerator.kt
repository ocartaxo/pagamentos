package br.com.kofood.pagamentos.idempotency

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.DecimalNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.springframework.stereotype.Component
import java.security.MessageDigest

@Component
class RequestHashGenerator {

    private val canonicalMapper: ObjectMapper = JsonMapper.builder()
        .addModule(KotlinModule.Builder().build())
        .addModule(JavaTimeModule())
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build()

    fun generateHash(operation: String, payload: Any?): String {
        val canonicalPayload = if (payload == null) {
            ""
        } else {
            val tree = canonicalMapper.valueToTree<JsonNode>(payload)
            canonicalMapper.writeValueAsString(normalizeNode(tree))
        }
        val raw = "$operation|$canonicalPayload"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun normalizeNode(node: JsonNode): JsonNode {
        return when (node) {
            is DecimalNode -> DecimalNode.valueOf(node.decimalValue().stripTrailingZeros())
            is ObjectNode -> {
                val sorted = canonicalMapper.nodeFactory.objectNode()
                node.fieldNames().asSequence().sorted().forEach { field ->
                    sorted.set<JsonNode>(field, normalizeNode(node.get(field)))
                }
                sorted
            }
            is ArrayNode -> {
                val arr = canonicalMapper.nodeFactory.arrayNode()
                node.forEach { elem -> arr.add(normalizeNode(elem)) }
                arr
            }
            else -> node
        }
    }
}
