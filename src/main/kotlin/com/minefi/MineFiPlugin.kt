package com.minefi

import com.minefi.listeners.PlayerListener
import com.minefi.merkle.BalanceLeaf
import com.minefi.merkle.MerkleTree
import com.minefi.merkle.convertUsdLiabilitiesToWei
import com.minefi.price.PriceService
import com.minefi.provider.CryptoProvider
import com.minefi.provider.PaymentProvider
import com.minefi.provider.RazorpayProvider
import com.minefi.provider.StripeProvider
import com.minefi.storage.Database
import com.minefi.vault.MineFiEconomy
import net.milkbowl.vault.economy.Economy
import org.bstats.bukkit.Metrics
import org.bukkit.plugin.ServicePriority
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger

class MineFiPlugin : JavaPlugin() {

    lateinit var db: Database
    val priceService = PriceService()
    val providers = mutableMapOf<String, PaymentProvider>()
    @Volatile var currentMerkleTree: MerkleTree? = null
    @Volatile var currentMerkleBalances: Map<String, BigInteger> = emptyMap()

    override fun onEnable() {
        saveDefaultConfig()
        Metrics(this, 35996)
        logger.info("Anonymous usage metrics are enabled through bStats. Opt out in plugins/bStats/config.yml.")

        db = Database(File(dataFolder, "minefi.db"))
        db.cleanExpiredSessions()

        val providerTypes = mapOf<String, () -> PaymentProvider>(
            "crypto" to { CryptoProvider() },
            "stripe" to { StripeProvider() },
            "razorpay" to { RazorpayProvider() },
        )

        val providersSection = config.getConfigurationSection("providers")
        if (providersSection != null) {
            for (name in providersSection.getKeys(false)) {
                val section = providersSection.getConfigurationSection(name) ?: continue
                if (!section.getBoolean("enabled", false)) continue
                val factory = providerTypes[name]
                if (factory == null) {
                    logger.warning("Unknown provider type: $name")
                    continue
                }
                try {
                    val provider = factory()
                    provider.initialize(this, section)
                    providers[name] = provider
                    logger.info("$name provider enabled")
                } catch (e: Exception) {
                    logger.warning("Failed to initialize $name provider: ${e.message}")
                }
            }
        }

        val walletCommand = com.minefi.commands.WalletCommand(this)
        getCommand("wallet")?.setExecutor(walletCommand)
        getCommand("wallet")?.tabCompleter = walletCommand
        server.pluginManager.registerEvents(PlayerListener(this), this)

        if (config.getBoolean("vault.enabled", true) && server.pluginManager.getPlugin("Vault") != null) {
            val economy = MineFiEconomy(this)
            server.servicesManager.register(Economy::class.java, economy, this, ServicePriority.Normal)
            logger.info("Vault economy provider registered")
        }

        val crypto = providers["crypto"] as? CryptoProvider
        if (crypto != null) {
            val contractAddress = config.getString("providers.crypto.vault.escrow-contract") ?: ""
            val serverKey = config.getString("providers.crypto.vault.server-hot-wallet-key") ?: ""
            val rootInterval = config.getLong("vault.merkle-root-interval-minutes", 60)
            if (contractAddress.isNotBlank() && serverKey.isNotBlank()) {
                server.scheduler.runTaskTimerAsynchronously(this, { ->
                    publishMerkleRoot(crypto, contractAddress, serverKey)
                }, rootInterval * 60 * 20, rootInterval * 60 * 20)
            }
        }

        logger.info("MineFi enabled")
    }

    private fun publishMerkleRoot(crypto: CryptoProvider, contractAddress: String, serverKey: String) {
        try {
            val chain = crypto.currencies.single()
            val cryptoBalances = db.getCryptoWithdrawableByWallet(chain)
            if (cryptoBalances.isEmpty()) return

            val ethUsd = priceService.getEthUsdPrice()
            if (ethUsd <= BigDecimal.ZERO) {
                logger.warning("Skipping Merkle root: ETH/USD price is unavailable")
                return
            }

            val balancesWei = convertUsdLiabilitiesToWei(cryptoBalances, ethUsd)
            val leaves = balancesWei.map { (address, weiBalance) ->
                BalanceLeaf(address, weiBalance)
            }

            if (leaves.isEmpty()) return

            val tree = MerkleTree(leaves)
            val txHash = crypto.chainService.vaultUpdateRoot(serverKey, contractAddress, tree.root)
            currentMerkleBalances = balancesWei
            currentMerkleTree = tree
            logger.info("Merkle root published: ${tree.rootHex()} tx=$txHash")
        } catch (e: Exception) {
            logger.warning("Failed to publish Merkle root: ${e.message}")
        }
    }

    override fun onDisable() {
        providers.values.forEach { it.shutdown() }
        db.close()
        logger.info("MineFi disabled")
    }
}
