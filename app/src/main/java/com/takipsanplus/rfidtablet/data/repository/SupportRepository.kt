package com.takipsanplus.rfidtablet.data.repository

import com.google.gson.JsonObject
import com.takipsanplus.rfidtablet.data.remote.SupportApiService
import com.takipsanplus.rfidtablet.domain.operation.SupportEndpoint

/** Low level adapter for the remaining documented operations. Callers own field validation. */
class SupportRepository(private val api: SupportApiService) {
    suspend fun execute(
        token: String,
        endpoint: SupportEndpoint,
        parameters: Map<String, String> = emptyMap(),
        body: JsonObject? = null
    ): Result<JsonObject> = runCatching {
        val response = when (endpoint.method) {
            SupportEndpoint.Method.GET -> {
                require(body == null) { "GET body is not supported" }
                api.get(endpoint.path, token.trim(), parameters)
            }
            SupportEndpoint.Method.POST -> api.post(
                endpoint.path, token.trim(), parameters,
                requireNotNull(body) { "POST body required" }
            )
        }
        if (!response.isSuccessful) error("HTTP ${response.code()}: ${response.message()}")
        val root = response.body() ?: error("Boş API yanıtı")
        val status = root.get("status")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        if (status != "success" && status != "1") {
            val message = root.get("errorMessage")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            error(message.ifBlank { "API işlemi başarısız" })
        }
        root
    }
}
