package br.com.kofood.pagamentos.outbox

import br.com.kofood.pagamentos.messaging.KofoodProperties
import br.com.kofood.pagamentos.messaging.OutboxEventPublisher
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import kotlin.math.min

@Component
class OutboxRelayScheduler(
    private val outboxRepository: OutboxRepository,
    private val eventPublisher: OutboxEventPublisher,
    private val properties: KofoodProperties,
    private val transactionTemplate: TransactionTemplate
) {
    private val log = LoggerFactory.getLogger(OutboxRelayScheduler::class.java)

    @Scheduled(fixedDelayString = "\${kofood.outbox.poll-interval-ms:500}")
    fun scheduledRelay() {
        if (!properties.outbox.enabled) return
        relayPendingBatch()
    }

    fun relayPendingBatch(): Int {
        val outboxProps = properties.outbox
        return transactionTemplate.execute {
            val now = LocalDateTime.now()
            val batch = outboxRepository.claimPendingBatch(now, outboxProps.batchSize)
            var processedCount = 0

            for (event in batch) {
                try {
                    eventPublisher.publish(event)
                    event.status = OutboxStatus.PROCESSED
                    event.processedAt = LocalDateTime.now()
                    processedCount++
                } catch (ex: Exception) {
                    val nextAttempt = event.retryCount + 1
                    event.retryCount = nextAttempt
                    if (nextAttempt >= outboxProps.maxRetries) {
                        event.status = OutboxStatus.FAILED
                        log.error(
                            "Outbox event permanent failure after {} retries: eventId={}, eventType={}, aggregateId={}",
                            nextAttempt, event.id, event.eventType, event.aggregateId, ex
                        )
                    } else {
                        val backoffSeconds = computeExponentialBackoffSeconds(
                            attempt = nextAttempt,
                            baseSeconds = outboxProps.baseBackoffSeconds,
                            maxSeconds = outboxProps.maxBackoffSeconds
                        )
                        event.status = OutboxStatus.PENDING
                        event.nextRetryAt = LocalDateTime.now().plusSeconds(backoffSeconds)
                        log.warn(
                            "Outbox publish failed (attempt {}/{}), scheduling retry in {}s: eventId={}, error={}",
                            nextAttempt, outboxProps.maxRetries, backoffSeconds, event.id, ex.message
                        )
                    }
                }
            }

            if (batch.isNotEmpty()) {
                outboxRepository.saveAll(batch)
            }
            processedCount
        } ?: 0
    }

    internal fun computeExponentialBackoffSeconds(attempt: Int, baseSeconds: Long, maxSeconds: Long): Long {
        val shift = (attempt - 1).coerceIn(0, 20)
        val rawDelay = baseSeconds * (1L shl shift)
        return min(maxSeconds, rawDelay)
    }
}
