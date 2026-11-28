package br.com.kofood.pagamentos.dto

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import java.math.BigDecimal

data class PaymentRequest(
    @field:NotNull
    @field:Positive
    @JsonProperty("valor")
    val value: BigDecimal,

    @field:NotBlank
    @field:Size(max = 169)
    @JsonProperty("nome")
    val name: String,

    @field:NotBlank
    @field:Size(max = 19)
    @JsonProperty("numero")
    val number: String,

    @field:NotBlank
    @field:Size(max = 7)
    @JsonProperty("data_expiracao")
    val expirationDate: String,

    @field:NotBlank
    @field:Size(min = 3, max = 3)
    @JsonProperty("codigo")
    val code: String,

    @field:NotNull
    @field:Positive
    @JsonProperty("pedido_id")
    val orderId: Long,

    @field:NotNull
    @field:Positive
    @JsonProperty("metodo_pagamento_id")
    val paymentMethodId: Long
)
