package br.com.kofood.pagamentos.idempotency

import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.LocalDateTime

data class StoredIdempotencyRecord(
    val idempotencyKey: String,
    val requestHash: String,
    val status: IdempotencyStatus,
    val responseStatus: Int?,
    val responseBody: String?,
    val createdAt: LocalDateTime,
    val expiresAt: LocalDateTime
)

@Repository
class IdempotencyRepository(
    private val jdbcTemplate: JdbcTemplate,
    transactionManager: PlatformTransactionManager
) {
    private val requiresNewTx = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun tryInsertInProgress(key: String, requestHash: String, now: LocalDateTime, expiresAt: LocalDateTime): Boolean {
        return try {
            requiresNewTx.execute {
                jdbcTemplate.update(
                    """
                    INSERT INTO idempotency_keys (idempotency_key, request_hash, status, created_at, expires_at)
                    VALUES (?, ?, ?, ?, ?)
                    """.trimIndent(),
                    key,
                    requestHash,
                    IdempotencyStatus.IN_PROGRESS.name,
                    Timestamp.valueOf(now),
                    Timestamp.valueOf(expiresAt)
                )
            }
            true
        } catch (_: DataIntegrityViolationException) {
            false
        }
    }

    fun findByKeyInNewTx(key: String): StoredIdempotencyRecord? {
        return requiresNewTx.execute {
            jdbcTemplate.query(
                """
                SELECT idempotency_key, request_hash, status, response_status, response_body, created_at, expires_at
                FROM idempotency_keys
                WHERE idempotency_key = ?
                """.trimIndent(),
                { rs, _ ->
                    StoredIdempotencyRecord(
                        idempotencyKey = rs.getString("idempotency_key"),
                        requestHash = rs.getString("request_hash"),
                        status = IdempotencyStatus.valueOf(rs.getString("status")),
                        responseStatus = rs.getObject("response_status") as? Int,
                        responseBody = rs.getString("response_body"),
                        createdAt = rs.getTimestamp("created_at").toLocalDateTime(),
                        expiresAt = rs.getTimestamp("expires_at").toLocalDateTime()
                    )
                },
                key
            ).firstOrNull()
        }
    }

    fun tryReclaimFailedOrExpiredInNewTx(key: String, now: LocalDateTime, expiresAt: LocalDateTime): Boolean {
        val updated = requiresNewTx.execute {
            jdbcTemplate.update(
                """
                UPDATE idempotency_keys
                SET status = ?, created_at = ?, expires_at = ?
                WHERE idempotency_key = ?
                  AND (status = ? OR (status = ? AND expires_at < ?))
                """.trimIndent(),
                IdempotencyStatus.IN_PROGRESS.name,
                Timestamp.valueOf(now),
                Timestamp.valueOf(expiresAt),
                key,
                IdempotencyStatus.FAILED.name,
                IdempotencyStatus.IN_PROGRESS.name,
                Timestamp.valueOf(now)
            )
        } ?: 0
        return updated == 1
    }

    fun markCompletedInCurrentTx(key: String, responseStatus: Int, responseBody: String?) {
        jdbcTemplate.update(
            """
            UPDATE idempotency_keys
            SET status = ?, response_status = ?, response_body = ?
            WHERE idempotency_key = ?
            """.trimIndent(),
            IdempotencyStatus.COMPLETED.name,
            responseStatus,
            responseBody,
            key
        )
    }

    fun markFailedInNewTx(key: String) {
        requiresNewTx.execute {
            jdbcTemplate.update(
                """
                UPDATE idempotency_keys
                SET status = ?
                WHERE idempotency_key = ? AND status = ?
                """.trimIndent(),
                IdempotencyStatus.FAILED.name,
                key,
                IdempotencyStatus.IN_PROGRESS.name
            )
        }
    }
}
