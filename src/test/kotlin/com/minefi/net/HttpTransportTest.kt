package com.minefi.net

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals

class HttpTransportTest {

    @Test
    fun `sends get json and form requests`() {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/get") { exchange ->
            assertEquals("GET", exchange.requestMethod)
            assertEquals("test-token", exchange.requestHeaders.getFirst("X-Test"))
            exchange.respond(200, "get-ok")
        }
        server.createContext("/json") { exchange ->
            assertEquals("POST", exchange.requestMethod)
            assertEquals("application/json; charset=utf-8", exchange.requestHeaders.getFirst("Content-Type"))
            exchange.respond(201, exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8))
        }
        server.createContext("/form") { exchange ->
            assertEquals("application/x-www-form-urlencoded", exchange.requestHeaders.getFirst("Content-Type"))
            exchange.respond(200, exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8))
        }
        server.start()

        try {
            val baseUrl = "http://${server.address.hostString}:${server.address.port}"
            val get = HttpTransport.get("$baseUrl/get", mapOf("X-Test" to "test-token"))
            val json = HttpTransport.postJson("$baseUrl/json", "{\"ok\":true}")
            val form = HttpTransport.postForm(
                "$baseUrl/form",
                listOf("name" to "MineFi Server", "symbol" to "a+b"),
            )

            assertEquals(200, get.statusCode)
            assertEquals("get-ok", get.body)
            assertEquals(201, json.statusCode)
            assertEquals("{\"ok\":true}", json.body)
            assertEquals("name=MineFi+Server&symbol=a%2Bb", form.body)
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.respond(status: Int, response: String) {
        val bytes = response.toByteArray(StandardCharsets.UTF_8)
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
