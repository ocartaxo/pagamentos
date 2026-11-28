package br.com.kofood.pagamentos.outbox

enum class OutboxStatus {
    PENDING,
    PROCESSED,
    FAILED
}
