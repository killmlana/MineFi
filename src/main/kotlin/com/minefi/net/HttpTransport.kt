package com.minefi.net

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

data class HttpResult(
    val statusCode: Int,
    val body: String,
) {
    val isSuccessful: Boolean get() = statusCode in 200..299
}

object HttpTransport {

    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .version(HttpClient.Version.HTTP_1_1)
        .build()

    fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResult {
        val request = requestBuilder(url, headers).GET().build()
        return execute(request)
    }

    fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): HttpResult {
        val request = requestBuilder(url, headers)
            .header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
            .build()
        return execute(request)
    }

    fun postForm(
        url: String,
        fields: List<Pair<String, String>>,
        headers: Map<String, String> = emptyMap(),
    ): HttpResult {
        val body = fields.joinToString("&") { (name, value) ->
            "${encode(name)}=${encode(value)}"
        }
        val request = requestBuilder(url, headers)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build()
        return execute(request)
    }

    private fun requestBuilder(url: String, headers: Map<String, String>): HttpRequest.Builder {
        val builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
        headers.forEach { (name, value) -> builder.header(name, value) }
        return builder
    }

    private fun execute(request: HttpRequest): HttpResult {
        val response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        return HttpResult(response.statusCode(), response.body())
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
}
