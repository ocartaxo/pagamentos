package br.com.kofood.pagamentos.idempotency

enum class IdempotencyStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}
