package com.minefi.relay

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger

class RelayClient(
    private val projectId: String,
    private val relayUrl: String,
    private val logger: Logger,
    private val onMessage: (topic: String, message: String) -> Unit,
) {

    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val gson = Gson()
    private var ws: WebSocket? = null
    private val subscriptions = ConcurrentHashMap<String, String>()
    private val reconnectScheduled = AtomicBoolean(false)
    private val connectionGeneration = AtomicLong()
    private var reconnectAttempts = 0
    private val maxReconnectAttempts = 10
    @Volatile private var running = false

    fun connect() {
        running = true
        reconnectScheduled.set(false)
        val generation = connectionGeneration.incrementAndGet()
        ws?.sendClose(WebSocket.NORMAL_CLOSURE, "Reconnecting")
        ws = null
        val auth = RelayAuth.generateAuthJwt(relayUrl)
        val url = "$relayUrl/?auth=$auth&projectId=$projectId"
        val textBuffer = StringBuilder()
        client.newWebSocketBuilder().buildAsync(URI.create(url), object : WebSocket.Listener {
            override fun onOpen(webSocket: WebSocket) {
                if (!running || generation != connectionGeneration.get()) {
                    webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Stale connection")
                    return
                }
                ws = webSocket
                logger.info("Connected to WalletConnect relay")
                reconnectAttempts = 0
                resubscribeAll()
                webSocket.request(1)
            }

            override fun onText(
                webSocket: WebSocket,
                data: CharSequence,
                last: Boolean,
            ): java.util.concurrent.CompletionStage<*>? {
                textBuffer.append(data)
                if (last) {
                    val message = textBuffer.toString()
                    textBuffer.setLength(0)
                    handleMessage(message)
                }
                webSocket.request(1)
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                logger.warning("Relay connection failed: ${error.message}")
                if (running) scheduleReconnect(generation)
            }

            override fun onClose(
                webSocket: WebSocket,
                statusCode: Int,
                reason: String,
            ): java.util.concurrent.CompletionStage<*>? {
                logger.info("Relay connection closed: $reason")
                if (generation == connectionGeneration.get()) ws = null
                if (running) scheduleReconnect(generation)
                return null
            }
        }).whenComplete { _, error ->
            if (error != null) {
                logger.warning("Relay connection failed: ${error.message}")
                if (running) scheduleReconnect(generation)
            }
        }
    }

    fun disconnect() {
        running = false
        connectionGeneration.incrementAndGet()
        reconnectScheduled.set(false)
        ws?.sendClose(WebSocket.NORMAL_CLOSURE, "Plugin shutdown")
        ws = null
    }

    fun subscribe(topic: String) {
        val id = JsonRpc.nextId()
        val msg = gson.toJson(JsonRpc.subscribeRequest(id, topic))
        ws?.sendText(msg, true)
    }

    fun publish(topic: String, message: String, tag: Int, ttl: Int = 300) {
        val id = JsonRpc.nextId()
        val msg = gson.toJson(JsonRpc.publishRequest(id, topic, message, ttl, tag))
        logger.info("Publishing to topic ${topic.take(8)}... tag=$tag")
        ws?.sendText(msg, true)
    }

    private fun handleMessage(text: String) {
        val msg = JsonRpc.parseRelayMessage(text) ?: return

        if (msg.method == "irn_subscription") {
            val params = msg.params ?: return
            val data = params.getAsJsonObject("data") ?: return
            val topic = data.get("topic")?.asString ?: return
            val message = data.get("message")?.asString ?: return
            onMessage(topic, message)
        }
    }

    private fun resubscribeAll() {
        subscriptions.keys.forEach { subscribe(it) }
    }

    private fun scheduleReconnect(generation: Long) {
        if (generation != connectionGeneration.get()) return
        if (!reconnectScheduled.compareAndSet(false, true)) return
        if (reconnectAttempts >= maxReconnectAttempts) {
            logger.severe("Max reconnect attempts reached")
            reconnectScheduled.set(false)
            return
        }
        reconnectAttempts++
        val delay = minOf(1000L * (1 shl reconnectAttempts), 60_000L)
        logger.info("Reconnecting in ${delay}ms (attempt $reconnectAttempts)")
        CompletableFuture.runAsync(
            { if (running && generation == connectionGeneration.get()) connect() },
            CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS),
        )
    }

    fun addSubscription(topic: String) {
        subscriptions[topic] = ""
        subscribe(topic)
    }

    fun removeSubscription(topic: String) {
        subscriptions.remove(topic)
    }
}
