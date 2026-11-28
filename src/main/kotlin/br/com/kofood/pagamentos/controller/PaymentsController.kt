package br.com.kofood.pagamentos.controller

import br.com.kofood.pagamentos.dto.PaymentRequest
import br.com.kofood.pagamentos.dto.PaymentResponse
import br.com.kofood.pagamentos.dto.PaymentUpdate
import br.com.kofood.pagamentos.idempotency.IdempotencyService
import br.com.kofood.pagamentos.service.PaymentService
import jakarta.validation.Valid
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.util.UriComponentsBuilder

@RestController
@RequestMapping("/pagamentos")
class PaymentsController(
    private val service: PaymentService,
    private val idempotencyService: IdempotencyService
) {

    @PostMapping
    fun create(
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestHeader(name = "X-Trace-Id", required = false) traceId: String?,
        @RequestBody @Valid request: PaymentRequest,
        builder: UriComponentsBuilder
    ): ResponseEntity<PaymentResponse> {
        val result = idempotencyService.execute(
            rawKey = idempotencyKey,
            operation = "POST:/pagamentos",
            requestPayload = request,
            responseType = PaymentResponse::class.java,
            successStatus = HttpStatus.CREATED.value()
        ) {
            service.create(request, traceId)
        }

        val body = result.body!!
        val uri = builder.path("/pagamentos/{id}").buildAndExpand(body.id).toUri()
        return ResponseEntity.status(result.statusCode)
            .location(uri)
            .header("X-Idempotent-Replayed", result.replayed.toString())
            .body(body)
    }

    @GetMapping
    fun list(@PageableDefault(size = 10) page: Pageable) = ResponseEntity.ok(service.getAll(page))

    @GetMapping("/{id}")
    fun show(@PathVariable id: Long) = ResponseEntity.ok(service.getById(id))

    @RequestMapping("/{id}", method = [RequestMethod.PUT, RequestMethod.PATCH])
    fun update(
        @PathVariable id: Long,
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody newInfo: PaymentUpdate
    ): ResponseEntity<PaymentResponse> {
        if (idempotencyKey.isNullOrBlank()) {
            return ResponseEntity.ok(service.update(id, newInfo))
        }
        val result = idempotencyService.execute(
            rawKey = idempotencyKey,
            operation = "UPDATE:/pagamentos/$id",
            requestPayload = newInfo,
            responseType = PaymentResponse::class.java,
            successStatus = HttpStatus.OK.value()
        ) {
            service.update(id, newInfo)
        }
        return ResponseEntity.status(result.statusCode)
            .header("X-Idempotent-Replayed", result.replayed.toString())
            .body(result.body)
    }

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseEntity<Unit> {
        service.deleteById(id)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @RequestMapping("/{id}/confirmar", method = [RequestMethod.PATCH, RequestMethod.PUT])
    fun paymentConfirm(
        @PathVariable id: Long,
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestHeader(name = "X-Trace-Id", required = false) traceId: String?
    ): ResponseEntity<PaymentResponse> {
        val result = idempotencyService.execute(
            rawKey = idempotencyKey,
            operation = "CONFIRM:/pagamentos/$id/confirmar",
            requestPayload = mapOf("paymentId" to id),
            responseType = PaymentResponse::class.java,
            successStatus = HttpStatus.OK.value()
        ) {
            service.paymentConfirm(id, traceId)
        }

        return ResponseEntity.status(result.statusCode)
            .header("X-Idempotent-Replayed", result.replayed.toString())
            .body(result.body)
    }
}
