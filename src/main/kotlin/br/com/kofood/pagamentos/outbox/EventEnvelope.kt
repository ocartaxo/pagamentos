package br.com.kofood.pagamentos.outbox

import br.com.kofood.pagamentos.model.Status
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class PaymentEventPayload(
    val paymentId: Long,
    val orderId: Long,
    val customerName: String,
    val amount: BigDecimal,
    val paymentMethodId: Long,
    val status: Status
)

data class EventEnvelope<T>(
    val eventId: UUID,
    val eventType: String,
    val aggregateType: String,
    val aggregateId: String,
    val occurredAt: Instant,
    val traceId: String,
    val payload: T
)
