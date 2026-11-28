package br.com.kofood.pagamentos.idempotency

class InvalidIdempotencyKeyException(message: String) : RuntimeException(message)

class IdempotencyKeyInProgressException(key: String) :
    RuntimeException("A requisição com Idempotency-Key '$key' já está em processamento concorrente.")

class IdempotencyKeyPayloadMismatchException(key: String) :
    RuntimeException("A Idempotency-Key '$key' já foi utilizada com um payload ou recurso diferente.")
