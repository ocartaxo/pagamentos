package br.com.kofood.pagamentos.service

import br.com.kofood.pagamentos.dto.PaymentRequest
import br.com.kofood.pagamentos.dto.PaymentResponse
import br.com.kofood.pagamentos.dto.PaymentUpdate
import br.com.kofood.pagamentos.mapper.PaymentMapper
import br.com.kofood.pagamentos.model.Payment
import br.com.kofood.pagamentos.model.Status
import br.com.kofood.pagamentos.outbox.OutboxService
import br.com.kofood.pagamentos.outbox.PaymentEventPayload
import br.com.kofood.pagamentos.repository.PaymentRepository
import jakarta.persistence.EntityNotFoundException
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PaymentService(
    private val repository: PaymentRepository,
    private val mapper: PaymentMapper,
    private val outboxService: OutboxService
) {

    @Transactional(readOnly = true)
    fun getAll(page: Pageable) = repository.findAll(page).map { p -> mapper.toSummaryDto(p) }

    @Transactional(readOnly = true)
    fun getById(id: Long): PaymentResponse = repository.findById(id)
        .orElseThrow { EntityNotFoundException("Pagamento não encontrado! id=$id") }
        .let { mapper.toDto(it) }

    @Transactional
    fun create(newPayment: PaymentRequest, traceId: String? = null): PaymentResponse {
        val payment = repository.save(mapper.toEntity(newPayment))
        enqueuePaymentEvent(payment, EVENT_PAYMENT_CREATED, traceId)
        return mapper.toDto(payment)
    }

    @Transactional
    fun update(id: Long, newInfo: PaymentUpdate): PaymentResponse {
        val payment = repository.findByIdForUpdate(id)
            .orElseThrow { EntityNotFoundException("Pagamento não encontrado! id=$id") }
        payment.update(newInfo)
        return mapper.toDto(repository.save(payment))
    }

    @Transactional
    fun deleteById(id: Long) {
        if (!repository.existsById(id)) {
            throw EntityNotFoundException("Pagamento não encontrado! id=$id")
        }
        repository.deleteById(id)
    }

    @Transactional
    fun paymentConfirm(id: Long, traceId: String? = null): PaymentResponse {
        val payment = repository.findByIdForUpdate(id)
            .orElseThrow { EntityNotFoundException("Pagamento não encontrado! id=$id") }

        if (payment.status != Status.CONFIRMED) {
            payment.status = Status.CONFIRMED
            repository.save(payment)
            enqueuePaymentEvent(payment, EVENT_PAYMENT_CONFIRMED, traceId)
        }

        return mapper.toDto(payment)
    }

    private fun enqueuePaymentEvent(payment: Payment, eventType: String, traceId: String?) {
        val payload = PaymentEventPayload(
            paymentId = payment.id!!,
            orderId = payment.orderId,
            customerName = payment.name,
            amount = payment.value,
            paymentMethodId = payment.paymentMethodId,
            status = payment.status
        )
        outboxService.enqueue(
            aggregateType = AGGREGATE_PAYMENT,
            aggregateId = payment.id.toString(),
            eventType = eventType,
            payload = payload,
            traceId = traceId
        )
    }

    companion object {
        const val AGGREGATE_PAYMENT = "PAYMENT"
        const val EVENT_PAYMENT_CREATED = "PAYMENT_CREATED"
        const val EVENT_PAYMENT_CONFIRMED = "PAYMENT_CONFIRMED"
    }
}
