package br.com.kofood.pagamentos.error

import br.com.kofood.pagamentos.idempotency.IdempotencyKeyInProgressException
import br.com.kofood.pagamentos.idempotency.IdempotencyKeyPayloadMismatchException
import br.com.kofood.pagamentos.idempotency.InvalidIdempotencyKeyException
import jakarta.persistence.EntityNotFoundException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.sql.SQLException
import java.time.Instant

data class ApiErrorResponse(
    val timestamp: Instant = Instant.now(),
    val status: Int,
    val error: String,
    val message: String,
    val path: String
)

@RestControllerAdvice
class ErrorHandler {

    @ExceptionHandler(InvalidIdempotencyKeyException::class)
    fun handleInvalidIdempotencyKey(
        ex: InvalidIdempotencyKeyException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.BAD_REQUEST, ex.message ?: "Idempotency-Key inválida", request)

    @ExceptionHandler(IdempotencyKeyInProgressException::class)
    fun handleIdempotencyInProgress(
        ex: IdempotencyKeyInProgressException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.CONFLICT, ex.message ?: "Processamento em andamento", request)

    @ExceptionHandler(IdempotencyKeyPayloadMismatchException::class)
    fun handleIdempotencyPayloadMismatch(
        ex: IdempotencyKeyPayloadMismatchException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.UNPROCESSABLE_ENTITY, ex.message ?: "Conflito de payload para Idempotency-Key", request)

    @ExceptionHandler(EntityNotFoundException::class)
    fun handleNotFound(
        ex: EntityNotFoundException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.NOT_FOUND, ex.message ?: "Recurso não encontrado", request)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(
        ex: MethodArgumentNotValidException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> {
        val details = ex.bindingResult.fieldErrors.joinToString("; ") { "${it.field}: ${it.defaultMessage}" }
        return buildResponse(HttpStatus.BAD_REQUEST, details.ifBlank { "Payload inválido" }, request)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleMalformedJson(
        ex: HttpMessageNotReadableException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.BAD_REQUEST, "Corpo da requisição ausente ou JSON malformado", request)

    @ExceptionHandler(SQLException::class)
    fun handleSQLException(
        ex: SQLException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> = buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "Erro de persistência no banco de dados", request)

    private fun buildResponse(status: HttpStatus, message: String, request: HttpServletRequest): ResponseEntity<ApiErrorResponse> =
        ResponseEntity.status(status).body(
            ApiErrorResponse(
                status = status.value(),
                error = status.reasonPhrase,
                message = message,
                path = request.requestURI
            )
        )
}
