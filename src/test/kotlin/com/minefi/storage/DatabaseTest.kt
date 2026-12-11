package com.minefi.storage

import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DatabaseTest {

    private lateinit var db: Database
    private val testFile = File("build/test-minefi.db")

    @BeforeEach
    fun setUp() {
        testFile.delete()
        db = Database(testFile)
    }

    @AfterEach
    fun tearDown() {
        db.close()
        testFile.delete()
    }

    @Test
    fun `savePlayer and getPlayer roundtrip`() {
        val uuid = UUID.randomUUID()
        db.savePlayer(uuid, "0xABCDEF1234567890abcdef1234567890ABCDEF12", 1)

        val player = db.getPlayer(uuid)
        assertNotNull(player)
        assertEquals("0xABCDEF1234567890abcdef1234567890ABCDEF12", player!!.walletAddress)
        assertEquals(1, player.chainId)
    }

    @Test
    fun `getPlayer returns null for unknown UUID`() {
        assertNull(db.getPlayer(UUID.randomUUID()))
    }

    @Test
    fun `deletePlayer removes record`() {
        val uuid = UUID.randomUUID()
        db.savePlayer(uuid, "0x1234", 1)
        db.deletePlayer(uuid)
        assertNull(db.getPlayer(uuid))
    }

    @Test
    fun `saveSession and getSession roundtrip`() {
        val uuid = UUID.randomUUID()
        val key = "symmetric-key-bytes".toByteArray()
        db.saveSession(uuid, "topic123", key, System.currentTimeMillis() / 1000 + 3600)

        val session = db.getSession(uuid)
        assertNotNull(session)
        assertEquals("topic123", session!!.topic)
        assertArrayEquals(key, session.symmetricKey)
    }

    @Test
    fun `cleanExpiredSessions removes old sessions`() {
        val uuid = UUID.randomUUID()
        db.saveSession(uuid, "old-topic", byteArrayOf(1, 2, 3), 1000)
        db.cleanExpiredSessions()
        assertNull(db.getSession(uuid))
    }

    @Test
    fun `saveDeposit and getDeposits roundtrip`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("5.0"), "0xabc123")
        val deposits = db.getDeposits(uuid)
        assertEquals(1, deposits.size)
        assertEquals("crypto", deposits[0].provider)
        assertEquals("eip155:1", deposits[0].chain)
        assertEquals(BigDecimal("5.0").compareTo(deposits[0].remaining), 0)
    }

    @Test
    fun `fifoSpend deducts from oldest deposit first`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("3.0"), "tx1")
        db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("5.0"), "pi_123")
        db.trySpend(uuid, BigDecimal("4.0"))
        val deposits = db.getDeposits(uuid)
        assertEquals(BigDecimal("0.0").compareTo(deposits[0].remaining), 0)
        assertEquals(BigDecimal("4.0").compareTo(deposits[1].remaining), 0)
    }

    @Test
    fun `getWithdrawableByChain returns remaining per chain`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("5.0"), "tx1")
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("3.0"), "tx2")
        db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("10.0"), "pi_1")
        val byChain = db.getWithdrawableByChain(uuid)
        assertEquals(BigDecimal("8.0").compareTo(byChain["eip155:1"]), 0)
        assertEquals(BigDecimal("10.0").compareTo(byChain["stripe_usd"]), 0)
    }

    @Test
    fun `creditDepositIfNew credits a provider transaction exactly once`() {
        val uuid = UUID.randomUUID()

        val firstBalance = db.creditDepositIfNew(
            uuid, "stripe", "stripe_usd", BigDecimal("12.34"), "pi_unique",
        )
        val duplicateBalance = db.creditDepositIfNew(
            uuid, "stripe", "stripe_usd", BigDecimal("12.34"), "pi_unique",
        )

        assertEquals(0, BigDecimal("12.34").compareTo(firstBalance))
        assertNull(duplicateBalance)
        assertEquals(0, BigDecimal("12.34").compareTo(db.getApprovedBalance(uuid)))
        assertEquals(1, db.getDeposits(uuid).size)
    }

    @Test
    fun `trySpend updates balance and FIFO ledger atomically`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("3.00"), "tx1", "0xabc")
        db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("5.00"), "tx2")

        val spend = db.trySpend(uuid, BigDecimal("4.00"))

        assertNotNull(spend)
        assertEquals(0, BigDecimal("4.00").compareTo(spend!!.newBalance))
        val deposits = db.getDeposits(uuid)
        assertEquals(0, BigDecimal.ZERO.compareTo(deposits[0].remaining))
        assertEquals(0, BigDecimal("4.00").compareTo(deposits[1].remaining))
    }

    @Test
    fun `crypto spend cannot consume fiat or another wallet deposits`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("5.00"), "tx1", "0xaaa")
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("7.00"), "tx2", "0xbbb")
        db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("20.00"), "pi_1")

        assertNull(db.trySpendCrypto(uuid, BigDecimal("6.00"), "eip155:1", "0xaaa"))
        assertEquals(0, BigDecimal("32.00").compareTo(db.getApprovedBalance(uuid)))

        val spend = db.trySpendCrypto(uuid, BigDecimal("4.00"), "eip155:1", "0xAaA")
        assertNotNull(spend)
        assertEquals(0, BigDecimal("28.00").compareTo(db.getApprovedBalance(uuid)))
        val deposits = db.getDeposits(uuid)
        assertEquals(0, BigDecimal("1.00").compareTo(deposits[0].remaining))
        assertEquals(0, BigDecimal("7.00").compareTo(deposits[1].remaining))
        assertEquals(0, BigDecimal("20.00").compareTo(deposits[2].remaining))
    }

    @Test
    fun `refundSpend restores the exact source allocations`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("2.00"), "tx1", "0xabc")
        db.creditDepositIfNew(uuid, "crypto", "eip155:1", BigDecimal("3.00"), "tx2", "0xabc")
        val spend = db.trySpendCrypto(uuid, BigDecimal("4.00"), "eip155:1", "0xabc")!!

        val restoredBalance = db.refundSpend(uuid, spend)

        assertEquals(0, BigDecimal("5.00").compareTo(restoredBalance))
        val deposits = db.getDeposits(uuid)
        assertEquals(0, BigDecimal("2.00").compareTo(deposits[0].remaining))
        assertEquals(0, BigDecimal("3.00").compareTo(deposits[1].remaining))
        assertThrows<IllegalStateException> { db.refundSpend(uuid, spend) }
    }

    @Test
    fun `crypto liabilities are grouped exactly by wallet and exclude fiat`() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        db.creditDepositIfNew(first, "crypto", "eip155:1", BigDecimal("0.10"), "tx1", "0xABC")
        db.creditDepositIfNew(second, "crypto", "eip155:1", BigDecimal("0.20"), "tx2", "0xabc")
        db.creditDepositIfNew(first, "crypto", "eip155:137", BigDecimal("9.00"), "tx3", "0xabc")
        db.creditDepositIfNew(first, "stripe", "stripe_usd", BigDecimal("50.00"), "pi_1")

        val liabilities = db.getCryptoWithdrawableByWallet("eip155:1")

        assertEquals(1, liabilities.size)
        assertEquals(0, BigDecimal("0.30").compareTo(liabilities["0xabc"]))
    }

    @Test
    fun `concurrent retries credit a provider transaction once`() {
        val uuid = UUID.randomUUID()
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val futures = (1..16).map {
            executor.submit<BigDecimal?> {
                start.await()
                db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("10.00"), "pi_retry")
            }
        }

        start.countDown()
        val credited = futures.map { it.get(5, TimeUnit.SECONDS) }.count { it != null }
        executor.shutdownNow()

        assertEquals(1, credited)
        assertEquals(0, BigDecimal("10.00").compareTo(db.getApprovedBalance(uuid)))
        assertEquals(1, db.getDeposits(uuid).size)
    }

    @Test
    fun `concurrent spends cannot overdraw the ledger`() {
        val uuid = UUID.randomUUID()
        db.creditDepositIfNew(uuid, "stripe", "stripe_usd", BigDecimal("100.00"), "pi_balance")
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val futures = (1..20).map {
            executor.submit<SpendResult?> {
                start.await()
                db.trySpend(uuid, BigDecimal("10.00"))
            }
        }

        start.countDown()
        val successful = futures.map { it.get(5, TimeUnit.SECONDS) }.count { it != null }
        executor.shutdownNow()

        assertEquals(10, successful)
        assertEquals(0, BigDecimal.ZERO.compareTo(db.getApprovedBalance(uuid)))
        assertEquals(0, BigDecimal.ZERO.compareTo(db.getDeposits(uuid).single().remaining))
    }
}
