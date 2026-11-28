package br.com.kofood.pagamentos.idempotency

import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.util.UUID

data class IdempotentExecutionResult<T>(
    val statusCode: Int,
    val body: T?,
    val replayed: Boolean
)

@Service
class IdempotencyService(
    private val repository: IdempotencyRepository,
    private val hashGenerator: RequestHashGenerator,
    private val objectMapper: ObjectMapper,
    transactionManager: PlatformTransactionManager,
    @Value("\${kofood.idempotency.ttl-hours:24}") private val ttlHours: Long
) {
    private val businessTx = TransactionTemplate(transactionManager)

    fun <T> execute(
        rawKey: String?,
        operation: String,
        requestPayload: Any?,
        responseType: Class<T>,
        successStatus: Int,
        action: () -> T?
    ): IdempotentExecutionResult<T> {
        val normalizedKey = validateUuidKey(rawKey)
        val requestHash = hashGenerator.generateHash(operation, requestPayload)
        val now = LocalDateTime.now()
        val expiresAt = now.plusHours(ttlHours)

        val inserted = repository.tryInsertInProgress(normalizedKey, requestHash, now, expiresAt)
        if (!inserted) {
            val existing = repository.findByKeyInNewTx(normalizedKey)
                ?: throw IdempotencyKeyInProgressException(normalizedKey)

            if (existing.requestHash != requestHash) {
                throw IdempotencyKeyPayloadMismatchException(normalizedKey)
            }

            if (existing.status == IdempotencyStatus.COMPLETED) {
                val cachedBody: T? = if (existing.responseBody.isNullOrBlank() || responseType == Unit::class.java) {
                    null
                } else {
                    objectMapper.readValue(existing.responseBody, responseType)
                }
                return IdempotentExecutionResult(
                    statusCode = existing.responseStatus ?: successStatus,
                    body = cachedBody,
                    replayed = true
                )
            }

            val reclaimed = repository.tryReclaimFailedOrExpiredInNewTx(normalizedKey, now, expiresAt)
            if (!reclaimed) {
                throw IdempotencyKeyInProgressException(normalizedKey)
            }
        }

        return try {
            val result = businessTx.execute {
                val response = action()
                val serializedBody = if (response == null || response is Unit) {
                    null
                } else {
                    objectMapper.writeValueAsString(response)
                }
                repository.markCompletedInCurrentTx(normalizedKey, successStatus, serializedBody)
                response
            }
            IdempotentExecutionResult(
                statusCode = successStatus,
                body = result,
                replayed = false
            )
        } catch (ex: Throwable) {
            repository.markFailedInNewTx(normalizedKey)
            throw ex
        }
    }

    private fun validateUuidKey(rawKey: String?): String {
        if (rawKey.isNullOrBlank()) {
            throw InvalidIdempotencyKeyException("O header 'Idempotency-Key' é obrigatório e deve ser um UUID válido.")
        }
        return try {
            UUID.fromString(rawKey.trim()).toString()
        } catch (_: IllegalArgumentException) {
            throw InvalidIdempotencyKeyException("O header 'Idempotency-Key' possui formato inválido: '$rawKey'. Esperado UUID.")
        }
    }
}
