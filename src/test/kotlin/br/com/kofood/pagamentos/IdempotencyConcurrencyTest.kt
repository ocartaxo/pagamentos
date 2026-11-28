package br.com.kofood.pagamentos

import br.com.kofood.pagamentos.dto.PaymentRequest
import br.com.kofood.pagamentos.dto.PaymentResponse
import br.com.kofood.pagamentos.outbox.OutboxRepository
import br.com.kofood.pagamentos.repository.PaymentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class IdempotencyConcurrencyTest {

    @Autowired
    lateinit var restTemplate: TestRestTemplate

    @Autowired
    lateinit var paymentRepository: PaymentRepository

    @Autowired
    lateinit var outboxRepository: OutboxRepository

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun cleanUp() {
        outboxRepository.deleteAll()
        paymentRepository.deleteAll()
        jdbcTemplate.update("DELETE FROM idempotency_keys")
    }

    @Test
    fun `should create exactly one payment and one outbox event under 20 concurrent identical Idempotency-Key requests`() {
        val idempotencyKey = UUID.randomUUID().toString()
        val requestPayload = PaymentRequest(
            value = BigDecimal("89.90"),
            name = "Maria Silva",
            number = "4111111111111111",
            expirationDate = "12/2029",
            code = "123",
            orderId = 101L,
            paymentMethodId = 1L
        )

        val concurrency = 20
        val startGate = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(concurrency)

        val tasks = (1..concurrency).map {
            Callable {
                startGate.await()
                val headers = HttpHeaders().apply {
                    contentType = MediaType.APPLICATION_JSON
                    set("Idempotency-Key", idempotencyKey)
                }
                restTemplate.exchange(
                    "/pagamentos",
                    HttpMethod.POST,
                    HttpEntity(requestPayload, headers),
                    String::class.java
                )
            }
        }

        val futures = tasks.map { executor.submit(it) }
        startGate.countDown()
        val responses = futures.map { it.get() }
        executor.shutdown()

        val statusCodes = responses.map { it.statusCode }
        assertThat(statusCodes).allMatch { it == HttpStatus.CREATED || it == HttpStatus.CONFLICT }
        assertThat(statusCodes.count { it == HttpStatus.CREATED }).isGreaterThanOrEqualTo(1)

        assertThat(paymentRepository.count()).isEqualTo(1L)
        val outboxEvents = outboxRepository.findAll()
        assertThat(outboxEvents).hasSize(1)
        assertThat(outboxEvents.first().eventType).isEqualTo("PAYMENT_CREATED")

        // Subsequent retry with same key + same payload must replay 201 with identical body
        val replayHeaders = HttpHeaders().apply {
            contentType = MediaType.APPLICATION_JSON
            set("Idempotency-Key", idempotencyKey)
        }
        val replayResponse = restTemplate.exchange(
            "/pagamentos",
            HttpMethod.POST,
            HttpEntity(requestPayload, replayHeaders),
            PaymentResponse::class.java
        )
        assertThat(replayResponse.statusCode).isEqualTo(HttpStatus.CREATED)
        assertThat(replayResponse.headers.getFirst("X-Idempotent-Replayed")).isEqualTo("true")
        assertThat(replayResponse.body?.orderId).isEqualTo(101L)
        assertThat(paymentRepository.count()).isEqualTo(1L)

        // Same Idempotency-Key with divergent payload must return 422 Unprocessable Entity
        val divergentPayload = requestPayload.copy(value = BigDecimal("199.90"))
        val mismatchResponse = restTemplate.exchange(
            "/pagamentos",
            HttpMethod.POST,
            HttpEntity(divergentPayload, replayHeaders),
            String::class.java
        )
        assertThat(mismatchResponse.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY)
    }

    @Test
    fun `should confirm payment idempotently under concurrent confirmation requests and reject missing key`() {
        val createHeaders = HttpHeaders().apply {
            contentType = MediaType.APPLICATION_JSON
            set("Idempotency-Key", UUID.randomUUID().toString())
        }
        val created = restTemplate.postForEntity(
            "/pagamentos",
            HttpEntity(
                PaymentRequest(
                    value = BigDecimal("45.00"),
                    name = "Carlos Souza",
                    number = "5555444433332222",
                    expirationDate = "10/2028",
                    code = "999",
                    orderId = 202L,
                    paymentMethodId = 2L
                ),
                createHeaders
            ),
            PaymentResponse::class.java
        ).body!!

        // Missing Idempotency-Key -> 400 Bad Request
        val missingKeyResp = restTemplate.exchange(
            "/pagamentos/${created.id}/confirmar",
            HttpMethod.PATCH,
            HttpEntity.EMPTY,
            String::class.java
        )
        assertThat(missingKeyResp.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)

        val confirmKey = UUID.randomUUID().toString()
        val threads = 12
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)

        val futures = (1..threads).map {
            pool.submit(Callable {
                gate.await()
                val headers = HttpHeaders().apply { set("Idempotency-Key", confirmKey) }
                restTemplate.exchange(
                    "/pagamentos/${created.id}/confirmar",
                    HttpMethod.PATCH,
                    HttpEntity<Void>(headers),
                    String::class.java
                )
            })
        }
        gate.countDown()
        val results = futures.map { it.get() }
        pool.shutdown()

        assertThat(results.map { it.statusCode }).allMatch { it == HttpStatus.OK || it == HttpStatus.CONFLICT }
        val confirmedEvents = outboxRepository.findAll().filter { it.eventType == "PAYMENT_CONFIRMED" }
        assertThat(confirmedEvents).hasSize(1)
    }
}
