package org.example.parcelredirection.infrastructure

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.example.parcelredirection.application.ConfirmResult
import org.example.parcelredirection.application.FindOptionsResult
import org.example.parcelredirection.application.RedirectionError
import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.domain.Receipt

/** Converts operation results to the JSON responses defined by the specification. */
object ResponseJson {

    fun encode(result: FindOptionsResult): String = when (result) {
        is FindOptionsResult.Found -> optionsJson(result.options)
        is FindOptionsResult.Rejected -> errorJson(result.error)
    }.toString()

    fun encode(result: ConfirmResult): String = when (result) {
        is ConfirmResult.Confirmed -> receiptJson(result.receipt)
        is ConfirmResult.Rejected -> errorJson(result.error)
    }.toString()

    private fun optionsJson(options: List<PointOption>): JsonObject = buildJsonObject {
        putJsonArray("options") {
            options.forEach { add(optionJson(it)) }
        }
    }

    private fun optionJson(option: PointOption): JsonObject = buildJsonObject {
        put("pointId", option.pointId)
        put("meters", option.meters)
    }

    private fun receiptJson(receipt: Receipt): JsonObject = buildJsonObject {
        put("confirmationId", receipt.confirmationId)
        put("parcelId", receipt.parcelId)
        put("pointId", receipt.pointId)
    }

    private fun errorJson(error: RedirectionError): JsonObject = buildJsonObject {
        putJsonObject("error") {
            put("code", error.code)
            put("message", error.message)
            if (error is RedirectionError.PointFull) {
                // An explicit null tells the client that no other options remain.
                val alternative: JsonElement = error.alternative?.let(::optionJson) ?: JsonNull
                put("alternative", alternative)
            }
        }
    }
}
