package br.com.kofood.pagamentos.messaging

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sns.SnsClient
import java.net.URI

@Configuration
class AwsMessagingConfig(
    @Value("\${spring.cloud.aws.region.static:us-east-1}") private val region: String,
    @Value("\${spring.cloud.aws.endpoint:}") private val endpoint: String,
    @Value("\${spring.cloud.aws.credentials.access-key:}") private val accessKey: String,
    @Value("\${spring.cloud.aws.credentials.secret-key:}") private val secretKey: String
) {

    @Bean
    @ConditionalOnMissingBean(SnsClient::class)
    fun snsClient(): SnsClient {
        val builder = SnsClient.builder()
            .region(Region.of(region))

        if (endpoint.isNotBlank()) {
            builder.endpointOverride(URI.create(endpoint))
        }

        if (accessKey.isNotBlank() && secretKey.isNotBlank()) {
            builder.credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey))
            )
        } else {
            builder.credentialsProvider(DefaultCredentialsProvider.create())
        }

        return builder.build()
    }
}
