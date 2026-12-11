package com.minefi.storage

import java.io.File
import java.math.BigDecimal
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID

data class PlayerRecord(
    val uuid: UUID,
    val walletAddress: String,
    val chainId: Int,
    val connectedAt: Long,
)

data class SessionRecord(
    val uuid: UUID,
    val topic: String,
    val symmetricKey: ByteArray,
    val expiry: Long,
)

data class DepositRecord(
    val id: Long,
    val playerUuid: UUID,
    val provider: String,
    val chain: String,
    val walletAddress: String?,
    val amount: BigDecimal,
    val remaining: BigDecimal,
    val txRef: String,
    val timestamp: Long,
)

data class SpendAllocation(
    val depositId: Long,
    val amount: BigDecimal,
)

data class SpendResult(
    val amount: BigDecimal,
    val newBalance: BigDecimal,
    val allocations: List<SpendAllocation>,
)

data class TransactionRecord(
    val txHash: String,
    val playerUuid: UUID,
    val fromAddress: String,
    val toAddress: String,
    val amount: String,
    val blockNumber: Long,
    val gasUsed: Long,
    val status: Boolean,
    val timestamp: Long,
)

class Database(file: File) {

    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")

    init {
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS players (
                player_uuid TEXT PRIMARY KEY,
                wallet_address TEXT NOT NULL,
                chain_id INTEGER NOT NULL,
                connected_at INTEGER NOT NULL
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS sessions (
                player_uuid TEXT PRIMARY KEY,
                session_topic TEXT NOT NULL,
                symmetric_key BLOB NOT NULL,
                expiry INTEGER NOT NULL
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS pending_payments (
                session_id TEXT PRIMARY KEY,
                player_uuid TEXT NOT NULL,
                provider TEXT NOT NULL,
                amount TEXT NOT NULL,
                currency TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS balances (
                player_uuid TEXT PRIMARY KEY,
                approved_balance TEXT NOT NULL DEFAULT '0'
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS transactions (
                tx_hash TEXT PRIMARY KEY,
                player_uuid TEXT NOT NULL,
                from_address TEXT NOT NULL,
                to_address TEXT NOT NULL,
                amount TEXT NOT NULL,
                block_number INTEGER NOT NULL,
                gas_used INTEGER NOT NULL,
                status INTEGER NOT NULL,
                timestamp INTEGER NOT NULL
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS deposits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                player_uuid TEXT NOT NULL,
                provider TEXT NOT NULL,
                chain TEXT NOT NULL,
                wallet_address TEXT,
                amount TEXT NOT NULL,
                remaining TEXT NOT NULL,
                tx_ref TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
        """)
        conn.createStatement().executeUpdate("""
            CREATE TABLE IF NOT EXISTS processed_payments (
                provider TEXT NOT NULL,
                tx_ref TEXT NOT NULL,
                processed_at INTEGER NOT NULL,
                PRIMARY KEY (provider, tx_ref)
            )
        """)
        try {
            conn.createStatement().executeUpdate("ALTER TABLE deposits ADD COLUMN wallet_address TEXT")
        } catch (_: Exception) {}
        conn.createStatement().executeUpdate("""
            INSERT OR IGNORE INTO processed_payments (provider, tx_ref, processed_at)
            SELECT provider, tx_ref, timestamp FROM deposits WHERE tx_ref != ''
        """)
    }

    @Synchronized
    fun savePlayer(uuid: UUID, walletAddress: String, chainId: Int) {
        val stmt = conn.prepareStatement("""
            INSERT OR REPLACE INTO players (player_uuid, wallet_address, chain_id, connected_at)
            VALUES (?, ?, ?, ?)
        """)
        stmt.setString(1, uuid.toString())
        stmt.setString(2, walletAddress)
        stmt.setInt(3, chainId)
        stmt.setLong(4, System.currentTimeMillis() / 1000)
        stmt.executeUpdate()
    }

    @Synchronized
    fun getPlayer(uuid: UUID): PlayerRecord? {
        val stmt = conn.prepareStatement("SELECT * FROM players WHERE player_uuid = ?")
        stmt.setString(1, uuid.toString())
        val rs = stmt.executeQuery()
        if (!rs.next()) return null
        return PlayerRecord(
            uuid = UUID.fromString(rs.getString("player_uuid")),
            walletAddress = rs.getString("wallet_address"),
            chainId = rs.getInt("chain_id"),
            connectedAt = rs.getLong("connected_at"),
        )
    }

    @Synchronized
    fun deletePlayer(uuid: UUID) {
        val stmt = conn.prepareStatement("DELETE FROM players WHERE player_uuid = ?")
        stmt.setString(1, uuid.toString())
        stmt.executeUpdate()
        deleteSession(uuid)
    }

    @Synchronized
    fun saveSession(uuid: UUID, topic: String, symmetricKey: ByteArray, expiry: Long) {
        val stmt = conn.prepareStatement("""
            INSERT OR REPLACE INTO sessions (player_uuid, session_topic, symmetric_key, expiry)
            VALUES (?, ?, ?, ?)
        """)
        stmt.setString(1, uuid.toString())
        stmt.setString(2, topic)
        stmt.setBytes(3, symmetricKey)
        stmt.setLong(4, expiry)
        stmt.executeUpdate()
    }

    @Synchronized
    fun getSession(uuid: UUID): SessionRecord? {
        val stmt = conn.prepareStatement("SELECT * FROM sessions WHERE player_uuid = ?")
        stmt.setString(1, uuid.toString())
        val rs = stmt.executeQuery()
        if (!rs.next()) return null
        return SessionRecord(
            uuid = UUID.fromString(rs.getString("player_uuid")),
            topic = rs.getString("session_topic"),
            symmetricKey = rs.getBytes("symmetric_key"),
            expiry = rs.getLong("expiry"),
        )
    }

    @Synchronized
    fun deleteSession(uuid: UUID) {
        val stmt = conn.prepareStatement("DELETE FROM sessions WHERE player_uuid = ?")
        stmt.setString(1, uuid.toString())
        stmt.executeUpdate()
    }

    @Synchronized
    fun cleanExpiredSessions() {
        val now = System.currentTimeMillis() / 1000
        conn.prepareStatement("DELETE FROM sessions WHERE expiry < ?").apply {
            setLong(1, now)
            executeUpdate()
        }
    }

    @Synchronized
    fun getAllActiveSessions(): List<SessionRecord> {
        val now = System.currentTimeMillis() / 1000
        val rs = conn.prepareStatement("SELECT * FROM sessions WHERE expiry >= ?").apply {
            setLong(1, now)
        }.executeQuery()
        val results = mutableListOf<SessionRecord>()
        while (rs.next()) {
            results.add(SessionRecord(
                uuid = UUID.fromString(rs.getString("player_uuid")),
                topic = rs.getString("session_topic"),
                symmetricKey = rs.getBytes("symmetric_key"),
                expiry = rs.getLong("expiry"),
            ))
        }
        return results
    }

    @Synchronized
    fun saveTransaction(tx: TransactionRecord) {
        val stmt = conn.prepareStatement("""
            INSERT OR REPLACE INTO transactions (tx_hash, player_uuid, from_address, to_address, amount, block_number, gas_used, status, timestamp)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """)
        stmt.setString(1, tx.txHash)
        stmt.setString(2, tx.playerUuid.toString())
        stmt.setString(3, tx.fromAddress)
        stmt.setString(4, tx.toAddress)
        stmt.setString(5, tx.amount)
        stmt.setLong(6, tx.blockNumber)
        stmt.setLong(7, tx.gasUsed)
        stmt.setInt(8, if (tx.status) 1 else 0)
        stmt.setLong(9, tx.timestamp)
        stmt.executeUpdate()
    }

    @Synchronized
    fun getTransactions(uuid: UUID, limit: Int = 50): List<TransactionRecord> {
        val rs = conn.prepareStatement(
            "SELECT * FROM transactions WHERE player_uuid = ? ORDER BY timestamp DESC LIMIT ?"
        ).apply {
            setString(1, uuid.toString())
            setInt(2, limit)
        }.executeQuery()
        val results = mutableListOf<TransactionRecord>()
        while (rs.next()) {
            results.add(TransactionRecord(
                txHash = rs.getString("tx_hash"),
                playerUuid = UUID.fromString(rs.getString("player_uuid")),
                fromAddress = rs.getString("from_address"),
                toAddress = rs.getString("to_address"),
                amount = rs.getString("amount"),
                blockNumber = rs.getLong("block_number"),
                gasUsed = rs.getLong("gas_used"),
                status = rs.getInt("status") == 1,
                timestamp = rs.getLong("timestamp"),
            ))
        }
        return results
    }

    private fun insertDeposit(
        uuid: UUID,
        provider: String,
        chain: String,
        amount: BigDecimal,
        txRef: String,
        walletAddress: String?,
    ) {
        val stmt = conn.prepareStatement("""
            INSERT INTO deposits (player_uuid, provider, chain, wallet_address, amount, remaining, tx_ref, timestamp)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """)
        stmt.setString(1, uuid.toString())
        stmt.setString(2, provider)
        stmt.setString(3, chain)
        stmt.setString(4, walletAddress)
        stmt.setString(5, amount.toPlainString())
        stmt.setString(6, amount.toPlainString())
        stmt.setString(7, txRef)
        stmt.setLong(8, System.currentTimeMillis() / 1000)
        stmt.executeUpdate()
    }

    @Synchronized
    fun saveDeposit(
        uuid: UUID,
        provider: String,
        chain: String,
        amount: BigDecimal,
        txRef: String,
        walletAddress: String? = null,
    ) {
        require(amount > BigDecimal.ZERO) { "Deposit amount must be positive" }
        insertDeposit(uuid, provider, chain, amount, txRef, walletAddress)
        if (txRef.isNotBlank()) {
            conn.prepareStatement("""
                INSERT OR IGNORE INTO processed_payments (provider, tx_ref, processed_at)
                VALUES (?, ?, ?)
            """).apply {
                setString(1, provider)
                setString(2, txRef)
                setLong(3, System.currentTimeMillis() / 1000)
                executeUpdate()
            }
        }
    }

    /**
     * Credits a provider deposit exactly once. The idempotency marker, source
     * ledger row, and spendable balance are committed in one transaction.
     * Returns the new balance, or null when the provider transaction was
     * already processed.
     */
    @Synchronized
    fun creditDepositIfNew(
        uuid: UUID,
        provider: String,
        chain: String,
        amount: BigDecimal,
        txRef: String,
        walletAddress: String? = null,
    ): BigDecimal? {
        require(amount > BigDecimal.ZERO) { "Deposit amount must be positive" }
        require(txRef.isNotBlank()) { "Provider transaction reference is required" }

        try {
            conn.autoCommit = false
            val inserted = conn.prepareStatement("""
                INSERT OR IGNORE INTO processed_payments (provider, tx_ref, processed_at)
                VALUES (?, ?, ?)
            """).apply {
                setString(1, provider)
                setString(2, txRef)
                setLong(3, System.currentTimeMillis() / 1000)
            }.executeUpdate()

            if (inserted == 0) {
                conn.rollback()
                return null
            }

            insertDeposit(uuid, provider, chain, amount, txRef, walletAddress)
            val newBalance = getApprovedBalance(uuid) + amount
            setApprovedBalance(uuid, newBalance)
            conn.commit()
            return newBalance
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    @Synchronized
    fun isPaymentProcessed(provider: String, txRef: String): Boolean {
        val rs = conn.prepareStatement("""
            SELECT 1 FROM processed_payments WHERE provider = ? AND tx_ref = ?
        """).apply {
            setString(1, provider)
            setString(2, txRef)
        }.executeQuery()
        return rs.next()
    }

    @Synchronized
    fun getDeposits(uuid: UUID): List<DepositRecord> {
        val rs = conn.prepareStatement(
            "SELECT * FROM deposits WHERE player_uuid = ? ORDER BY timestamp ASC, id ASC"
        ).apply { setString(1, uuid.toString()) }.executeQuery()
        val results = mutableListOf<DepositRecord>()
        while (rs.next()) {
            results.add(DepositRecord(
                id = rs.getLong("id"),
                playerUuid = UUID.fromString(rs.getString("player_uuid")),
                provider = rs.getString("provider"),
                chain = rs.getString("chain"),
                walletAddress = rs.getString("wallet_address"),
                amount = BigDecimal(rs.getString("amount")),
                remaining = BigDecimal(rs.getString("remaining")),
                txRef = rs.getString("tx_ref"),
                timestamp = rs.getLong("timestamp"),
            ))
        }
        return results
    }

    @Synchronized
    fun fifoSpend(uuid: UUID, amount: BigDecimal) {
        require(amount > BigDecimal.ZERO) { "Spend amount must be positive" }
        try {
            conn.autoCommit = false
            val deposits = getDeposits(uuid).filter { it.remaining > BigDecimal.ZERO }
            val allocations = allocateSpend(deposits, amount)
                ?: throw IllegalStateException("Deposit ledger has insufficient funds")
            applySpendAllocations(deposits.associateBy { it.id }, allocations)
            conn.commit()
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    @Synchronized
    fun trySpend(uuid: UUID, amount: BigDecimal): SpendResult? =
        trySpend(uuid, amount) { true }

    @Synchronized
    fun trySpendCrypto(
        uuid: UUID,
        amount: BigDecimal,
        chain: String,
        walletAddress: String,
    ): SpendResult? = trySpend(uuid, amount) { deposit ->
        deposit.provider == "crypto" &&
            deposit.chain == chain &&
            (deposit.walletAddress == null || deposit.walletAddress.equals(walletAddress, ignoreCase = true))
    }

    private fun trySpend(
        uuid: UUID,
        amount: BigDecimal,
        eligible: (DepositRecord) -> Boolean,
    ): SpendResult? {
        require(amount > BigDecimal.ZERO) { "Spend amount must be positive" }
        try {
            conn.autoCommit = false
            val current = getApprovedBalance(uuid)
            if (current < amount) {
                conn.rollback()
                return null
            }

            val deposits = getDeposits(uuid)
                .filter { it.remaining > BigDecimal.ZERO && eligible(it) }
            val allocations = allocateSpend(deposits, amount)
            if (allocations == null) {
                conn.rollback()
                return null
            }

            applySpendAllocations(deposits.associateBy { it.id }, allocations)
            val newBalance = current - amount
            setApprovedBalance(uuid, newBalance)
            conn.commit()
            return SpendResult(amount, newBalance, allocations)
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    @Synchronized
    fun refundSpend(uuid: UUID, spend: SpendResult): BigDecimal {
        require(spend.amount > BigDecimal.ZERO) { "Refund amount must be positive" }
        require(spend.allocations.fold(BigDecimal.ZERO) { total, it -> total + it.amount }
            .compareTo(spend.amount) == 0) { "Refund allocations do not match spend amount" }

        try {
            conn.autoCommit = false
            for (allocation in spend.allocations) {
                val rs = conn.prepareStatement(
                    "SELECT amount, remaining FROM deposits WHERE id = ? AND player_uuid = ?"
                ).apply {
                    setLong(1, allocation.depositId)
                    setString(2, uuid.toString())
                }.executeQuery()
                if (!rs.next()) throw IllegalStateException("Deposit ${allocation.depositId} no longer exists")

                val original = BigDecimal(rs.getString("amount"))
                val remaining = BigDecimal(rs.getString("remaining"))
                val restored = remaining + allocation.amount
                if (restored > original) {
                    throw IllegalStateException("Spend has already been refunded")
                }
                conn.prepareStatement("UPDATE deposits SET remaining = ? WHERE id = ?").apply {
                    setString(1, restored.toPlainString())
                    setLong(2, allocation.depositId)
                    executeUpdate()
                }
            }

            val newBalance = getApprovedBalance(uuid) + spend.amount
            setApprovedBalance(uuid, newBalance)
            conn.commit()
            return newBalance
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    private fun allocateSpend(
        deposits: List<DepositRecord>,
        amount: BigDecimal,
    ): List<SpendAllocation>? {
        var left = amount
        val allocations = mutableListOf<SpendAllocation>()
        for (deposit in deposits) {
            if (left <= BigDecimal.ZERO) break
            val deduction = left.min(deposit.remaining)
            allocations += SpendAllocation(deposit.id, deduction)
            left -= deduction
        }
        return if (left.compareTo(BigDecimal.ZERO) == 0) allocations else null
    }

    private fun applySpendAllocations(
        depositsById: Map<Long, DepositRecord>,
        allocations: List<SpendAllocation>,
    ) {
        for (allocation in allocations) {
            val deposit = depositsById[allocation.depositId]
                ?: throw IllegalStateException("Unknown deposit ${allocation.depositId}")
            val newRemaining = deposit.remaining - allocation.amount
            conn.prepareStatement("UPDATE deposits SET remaining = ? WHERE id = ?").apply {
                setString(1, newRemaining.toPlainString())
                setLong(2, deposit.id)
                executeUpdate()
            }
        }
    }

    @Synchronized
    fun getWithdrawableByChain(uuid: UUID, walletAddress: String? = null): Map<String, BigDecimal> {
        val sql = if (walletAddress != null) """
            SELECT chain, remaining FROM deposits
            WHERE player_uuid = ? AND (wallet_address = ? OR wallet_address IS NULL)
            ORDER BY timestamp ASC, id ASC
        """ else """
            SELECT chain, remaining FROM deposits
            WHERE player_uuid = ? ORDER BY timestamp ASC, id ASC
        """
        val stmt = conn.prepareStatement(sql)
        stmt.setString(1, uuid.toString())
        if (walletAddress != null) stmt.setString(2, walletAddress)
        val rs = stmt.executeQuery()
        val results = mutableMapOf<String, BigDecimal>()
        while (rs.next()) {
            val remaining = BigDecimal(rs.getString("remaining"))
            if (remaining > BigDecimal.ZERO) {
                val chain = rs.getString("chain")
                results[chain] = (results[chain] ?: BigDecimal.ZERO) + remaining
            }
        }
        return results
    }

    @Synchronized
    fun getCryptoWithdrawableByWallet(chain: String): Map<String, BigDecimal> {
        val rs = conn.prepareStatement("""
            SELECT wallet_address, remaining FROM deposits
            WHERE provider = 'crypto' AND chain = ? AND wallet_address IS NOT NULL
            ORDER BY timestamp ASC, id ASC
        """).apply { setString(1, chain) }.executeQuery()

        val results = mutableMapOf<String, BigDecimal>()
        while (rs.next()) {
            val remaining = BigDecimal(rs.getString("remaining"))
            if (remaining > BigDecimal.ZERO) {
                val address = rs.getString("wallet_address").lowercase()
                results[address] = (results[address] ?: BigDecimal.ZERO) + remaining
            }
        }
        return results
    }

    @Synchronized
    fun getApprovedBalance(uuid: UUID): BigDecimal {
        val stmt = conn.prepareStatement("SELECT approved_balance FROM balances WHERE player_uuid = ?")
        stmt.setString(1, uuid.toString())
        val rs = stmt.executeQuery()
        if (!rs.next()) return BigDecimal.ZERO
        return BigDecimal(rs.getString("approved_balance"))
    }

    private fun setApprovedBalance(uuid: UUID, balance: BigDecimal) {
        val stmt = conn.prepareStatement("""
            INSERT OR REPLACE INTO balances (player_uuid, approved_balance)
            VALUES (?, ?)
        """)
        stmt.setString(1, uuid.toString())
        stmt.setString(2, balance.toPlainString())
        stmt.executeUpdate()
    }

    @Synchronized
    fun getAllBalances(): Map<UUID, BigDecimal> {
        val rs = conn.prepareStatement("SELECT player_uuid, approved_balance FROM balances WHERE approved_balance != '0'")
            .executeQuery()
        val results = mutableMapOf<UUID, BigDecimal>()
        while (rs.next()) {
            results[UUID.fromString(rs.getString("player_uuid"))] = BigDecimal(rs.getString("approved_balance"))
        }
        return results
    }

    @Synchronized
    fun adjustApprovedBalance(uuid: UUID, delta: BigDecimal): BigDecimal {
        try {
            conn.autoCommit = false
            val current = getApprovedBalance(uuid)
            val newBalance = (current + delta).coerceAtLeast(BigDecimal.ZERO)
            setApprovedBalance(uuid, newBalance)
            conn.commit()
            return newBalance
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    @Synchronized
    fun tryDeduct(uuid: UUID, amount: BigDecimal): BigDecimal? {
        try {
            conn.autoCommit = false
            val current = getApprovedBalance(uuid)
            if (current < amount) {
                conn.rollback()
                return null
            }
            val newBalance = current - amount
            setApprovedBalance(uuid, newBalance)
            conn.commit()
            return newBalance
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = true
        }
    }

    data class PendingPayment(
        val sessionId: String,
        val playerUuid: UUID,
        val provider: String,
        val amount: BigDecimal,
        val currency: String,
        val createdAt: Long,
    )

    @Synchronized
    fun savePendingPayment(sessionId: String, uuid: UUID, provider: String, amount: BigDecimal, currency: String) {
        val stmt = conn.prepareStatement("""
            INSERT OR REPLACE INTO pending_payments (session_id, player_uuid, provider, amount, currency, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
        """)
        stmt.setString(1, sessionId)
        stmt.setString(2, uuid.toString())
        stmt.setString(3, provider)
        stmt.setString(4, amount.toPlainString())
        stmt.setString(5, currency)
        stmt.setLong(6, System.currentTimeMillis() / 1000)
        stmt.executeUpdate()
    }

    @Synchronized
    fun getPendingPayments(provider: String): List<PendingPayment> {
        val rs = conn.prepareStatement(
            "SELECT * FROM pending_payments WHERE provider = ?"
        ).apply { setString(1, provider) }.executeQuery()
        val results = mutableListOf<PendingPayment>()
        while (rs.next()) {
            results.add(PendingPayment(
                sessionId = rs.getString("session_id"),
                playerUuid = UUID.fromString(rs.getString("player_uuid")),
                provider = rs.getString("provider"),
                amount = BigDecimal(rs.getString("amount")),
                currency = rs.getString("currency"),
                createdAt = rs.getLong("created_at"),
            ))
        }
        return results
    }

    @Synchronized
    fun deletePendingPayment(sessionId: String) {
        conn.prepareStatement("DELETE FROM pending_payments WHERE session_id = ?")
            .apply { setString(1, sessionId); executeUpdate() }
    }

    @Synchronized
    fun cleanExpiredPendingPayments(maxAgeSeconds: Long = 86400) {
        val cutoff = System.currentTimeMillis() / 1000 - maxAgeSeconds
        conn.prepareStatement("DELETE FROM pending_payments WHERE created_at < ?")
            .apply { setLong(1, cutoff); executeUpdate() }
    }

    @Synchronized
    fun close() {
        conn.close()
    }
}
