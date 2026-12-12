package com.minefi.relay

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RelayClientIntegrationTest {

    @Test
    fun `receives a subscription from a configured development relay`() {
        val relayUrl = System.getenv("MINEFI_TEST_RELAY_URL") ?: return
        val received = CountDownLatch(1)
        var receivedTopic = ""
        var receivedMessage = ""
        val client = RelayClient("minefi-test", relayUrl, Logger.getAnonymousLogger()) { topic, message ->
            receivedTopic = topic
            receivedMessage = message
            received.countDown()
        }

        try {
            client.connect()
            assertTrue(received.await(10, TimeUnit.SECONDS), "Relay message was not received")
            assertEquals("test-topic", receivedTopic)
            assertEquals("test-message", receivedMessage)
        } finally {
            client.disconnect()
        }
    }
}
