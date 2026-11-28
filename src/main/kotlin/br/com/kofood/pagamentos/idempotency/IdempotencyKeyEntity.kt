package br.com.kofood.pagamentos.idempotency

import jakarta.persistence.*
import java.time.LocalDateTime

@Entity
@Table(name = "idempotency_keys")
class IdempotencyKeyEntity(
    @Id
    @Column(name = "idempotency_key", nullable = false, length = 64)
    val idempotencyKey: String,

    @Column(name = "request_hash", nullable = false, length = 64)
    val requestHash: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    var status: IdempotencyStatus,

    @Column(name = "response_status")
    var responseStatus: Int? = null,

    @Column(name = "response_body", columnDefinition = "TEXT")
    var responseBody: String? = null,

    @Column(name = "created_at", nullable = false)
    var createdAt: LocalDateTime,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime
)
