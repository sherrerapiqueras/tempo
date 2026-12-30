package com.mandrecode.tempo.backend.contract

import com.mandrecode.tempo.contract.HttpResponseSnapshot
import com.mandrecode.tempo.contract.OpenApiContractValidator
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders

internal object BackendContractValidator {
    val validator: OpenApiContractValidator by lazy { OpenApiContractValidator.loadDefault() }
}

internal suspend fun HttpResponse.toContractSnapshot(): HttpResponseSnapshot {
    val flattenedHeaders =
        buildMap {
            headers.names().forEach { name ->
                headers[name]?.let { put(name, it) }
            }
        }
    return HttpResponseSnapshot(
        status = status.value,
        headers = flattenedHeaders,
        contentType = headers[HttpHeaders.ContentType],
        body = bodyAsText(),
    )
}
