package br.com.kofood.pagamentos.messaging

import br.com.kofood.pagamentos.outbox.OutboxEvent
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sns.SnsClient
import software.amazon.awssdk.services.sns.model.MessageAttributeValue
import software.amazon.awssdk.services.sns.model.PublishRequest

interface OutboxEventPublisher {
    fun publish(event: OutboxEvent)
}

@Component
class SnsEventPublisher(
    private val snsClient: SnsClient,
    private val properties: KofoodProperties
) : OutboxEventPublisher {

    override fun publish(event: OutboxEvent) {
        val attributes = mapOf(
            "eventType" to MessageAttributeValue.builder()
                .dataType("String")
                .stringValue(event.eventType)
                .build(),
            "eventId" to MessageAttributeValue.builder()
                .dataType("String")
                .stringValue(event.id.toString())
                .build(),
            "aggregateType" to MessageAttributeValue.builder()
                .dataType("String")
                .stringValue(event.aggregateType)
                .build()
        )

        val request = PublishRequest.builder()
            .topicArn(properties.messaging.paymentEventsTopicArn)
            .message(event.payload)
            .messageAttributes(attributes)
            .build()

        snsClient.publish(request)
    }
}
