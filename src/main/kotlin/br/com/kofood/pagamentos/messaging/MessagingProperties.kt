package br.com.kofood.pagamentos.messaging

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "kofood")
data class KofoodProperties(
    val messaging: MessagingProperties = MessagingProperties(),
    val outbox: OutboxProperties = OutboxProperties()
)

data class MessagingProperties(
    val paymentEventsTopicArn: String = "arn:aws:sns:us-east-1:000000000000:kofood-payment-events"
)

data class OutboxProperties(
    val enabled: Boolean = true,
    val pollIntervalMs: Long = 500,
    val batchSize: Int = 50,
    val maxRetries: Int = 8,
    val baseBackoffSeconds: Long = 2,
    val maxBackoffSeconds: Long = 300
)
