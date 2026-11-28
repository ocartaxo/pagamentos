package br.com.kofood.pagamentos.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.MDC
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

@Service
class OutboxService(
    private val outboxRepository: OutboxRepository,
    private val objectMapper: ObjectMapper
) {

    fun enqueue(
        aggregateType: String,
        aggregateId: String,
        eventType: String,
        payload: Any,
        traceId: String? = null
    ): OutboxEvent {
        val eventId = UUID.randomUUID()
        val resolvedTraceId = traceId ?: MDC.get("traceId") ?: UUID.randomUUID().toString()
        val envelope = EventEnvelope(
            eventId = eventId,
            eventType = eventType,
            aggregateType = aggregateType,
            aggregateId = aggregateId,
            occurredAt = Instant.now(),
            traceId = resolvedTraceId,
            payload = payload
        )
        val now = LocalDateTime.now()
        val event = OutboxEvent(
            id = eventId,
            aggregateType = aggregateType,
            aggregateId = aggregateId,
            eventType = eventType,
            payload = objectMapper.writeValueAsString(envelope),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            nextRetryAt = now,
            createdAt = now
        )
        return outboxRepository.save(event)
    }
}
