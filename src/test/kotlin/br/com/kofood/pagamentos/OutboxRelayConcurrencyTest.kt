package br.com.kofood.pagamentos

import br.com.kofood.pagamentos.dto.PaymentRequest
import br.com.kofood.pagamentos.messaging.KofoodProperties
import br.com.kofood.pagamentos.messaging.MessagingProperties
import br.com.kofood.pagamentos.messaging.OutboxProperties
import br.com.kofood.pagamentos.messaging.SnsEventPublisher
import br.com.kofood.pagamentos.outbox.OutboxRelayScheduler
import br.com.kofood.pagamentos.outbox.OutboxRepository
import br.com.kofood.pagamentos.outbox.OutboxStatus
import br.com.kofood.pagamentos.repository.PaymentRepository
import br.com.kofood.pagamentos.service.PaymentService
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sns.SnsClient
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
class OutboxRelayConcurrencyTest {

    @Autowired
    lateinit var paymentService: PaymentService

    @Autowired
    lateinit var paymentRepository: PaymentRepository

    @Autowired
    lateinit var outboxRepository: OutboxRepository

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    private lateinit var mockSnsServer: HttpServer
    private lateinit var localSnsClient: SnsClient
    private val failSns = AtomicBoolean(false)
    private val publishedMessages = ConcurrentHashMap.newKeySet<String>()
    private val totalPublishCalls = AtomicInteger(0)

    @BeforeEach
    fun setUp() {
        outboxRepository.deleteAll()
        paymentRepository.deleteAll()
        publishedMessages.clear()
        totalPublishCalls.set(0)
        failSns.set(false)

        mockSnsServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockSnsServer.executor = Executors.newCachedThreadPool()
        mockSnsServer.createContext("/") { exchange ->
            val body = String(exchange.requestBody.readAllBytes(), StandardCharsets.UTF_8)
            if (failSns.get()) {
                val errXml = """
                    <ErrorResponse xmlns="http://sns.amazonaws.com/doc/2010-03-31/">
                      <Error><Type>Receiver</Type><Code>InternalFailure</Code><Message>Simulated SNS outage</Message></Error>
                    </ErrorResponse>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(500, errXml.size.toLong())
                exchange.responseBody.use { it.write(errXml) }
            } else {
                Thread.sleep(5)
                val params = body.split("&").associate {
                    val parts = it.split("=", limit = 2)
                    URLDecoder.decode(parts[0], StandardCharsets.UTF_8) to
                        URLDecoder.decode(parts.getOrElse(1) { "" }, StandardCharsets.UTF_8)
                }
                params["Message"]?.let { publishedMessages.add(it) }
                totalPublishCalls.incrementAndGet()

                val okXml = """
                    <PublishResponse xmlns="http://sns.amazonaws.com/doc/2010-03-31/">
                      <PublishResult><MessageId>${UUID.randomUUID()}</MessageId></PublishResult>
                    </PublishResponse>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, okXml.size.toLong())
                exchange.responseBody.use { it.write(okXml) }
            }
        }
        mockSnsServer.start()

        localSnsClient = SnsClient.builder()
            .region(Region.US_EAST_1)
            .endpointOverride(URI.create("http://127.0.0.1:${mockSnsServer.address.port}"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
            .build()
    }

    @AfterEach
    fun tearDown() {
        localSnsClient.close()
        mockSnsServer.stop(0)
    }

    @Test
    fun `should publish each outbox event exactly once across concurrent SKIP LOCKED relay workers`() {
        val totalEvents = 24
        repeat(totalEvents) { idx ->
            paymentService.create(
                PaymentRequest(
                    value = BigDecimal("35.50"),
                    name = "Cliente $idx",
                    number = "4111222233334444",
                    expirationDate = "11/2030",
                    code = "321",
                    orderId = 500L + idx,
                    paymentMethodId = 1L
                )
            )
        }

        val props = KofoodProperties(
            messaging = MessagingProperties("arn:aws:sns:us-east-1:000000000000:kofood-payment-events"),
            outbox = OutboxProperties(enabled = true, batchSize = 4, maxRetries = 3, baseBackoffSeconds = 2, maxBackoffSeconds = 60)
        )
        val relay = OutboxRelayScheduler(
            outboxRepository = outboxRepository,
            eventPublisher = SnsEventPublisher(localSnsClient, props),
            properties = props,
            transactionTemplate = transactionTemplate
        )

        val workers = 6
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(workers)

        val futures = (1..workers).map {
            pool.submit(Callable {
                gate.await()
                var count = 0
                while (totalPublishCalls.get() < totalEvents) {
                    val processed = relay.relayPendingBatch()
                    count += processed
                    if (processed == 0) Thread.yield()
                }
                count
            })
        }
        gate.countDown()
        val totalProcessed = futures.sumOf { it.get() }
        pool.shutdown()

        assertThat(totalProcessed).isEqualTo(totalEvents)
        assertThat(totalPublishCalls.get()).isEqualTo(totalEvents)
        assertThat(publishedMessages).hasSize(totalEvents)
        assertThat(outboxRepository.findAll()).allMatch { it.status == OutboxStatus.PROCESSED && it.processedAt != null }
    }

    @Test
    fun `should apply exponential backoff on SNS failure and transition to FAILED after maxRetries`() {
        failSns.set(true)
        paymentService.create(
            PaymentRequest(
                value = BigDecimal("50.00"),
                name = "Teste Falha",
                number = "4111222233334444",
                expirationDate = "11/2030",
                code = "111",
                orderId = 999L,
                paymentMethodId = 1L
            )
        )

        val props = KofoodProperties(
            messaging = MessagingProperties("arn:aws:sns:us-east-1:000000000000:kofood-payment-events"),
            outbox = OutboxProperties(enabled = true, batchSize = 10, maxRetries = 3, baseBackoffSeconds = 1, maxBackoffSeconds = 30)
        )
        val relay = OutboxRelayScheduler(
            outboxRepository = outboxRepository,
            eventPublisher = SnsEventPublisher(localSnsClient, props),
            properties = props,
            transactionTemplate = transactionTemplate
        )

        relay.relayPendingBatch()
        var event = outboxRepository.findAll().single()
        assertThat(event.retryCount).isEqualTo(1)
        assertThat(event.status).isEqualTo(OutboxStatus.PENDING)

        event.nextRetryAt = event.createdAt.minusSeconds(1)
        outboxRepository.save(event)
        relay.relayPendingBatch()

        event = outboxRepository.findAll().single()
        assertThat(event.retryCount).isEqualTo(2)
        assertThat(event.status).isEqualTo(OutboxStatus.PENDING)

        event.nextRetryAt = event.createdAt.minusSeconds(1)
        outboxRepository.save(event)
        relay.relayPendingBatch()

        event = outboxRepository.findAll().single()
        assertThat(event.retryCount).isEqualTo(3)
        assertThat(event.status).isEqualTo(OutboxStatus.FAILED)
    }
}
