package com.minefi.chain

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChainServiceIntegrationTest {

    @Test
    fun `sends and reads a transaction on a configured development chain`() {
        val rpcUrl = System.getenv("MINEFI_TEST_RPC_URL") ?: return
        val privateKey = System.getenv("MINEFI_TEST_PRIVATE_KEY") ?: return
        val chainId = System.getenv("MINEFI_TEST_CHAIN_ID")?.toLongOrNull() ?: return
        val service = ChainService(rpcUrl, chainId)

        try {
            val address = Ethereum.addressFromPrivateKey(privateKey)
            val blockBefore = service.getCurrentBlockNumber()
            val transactionHash = service.sendEth(privateKey, address, BigDecimal.ZERO)
            var receipt: TransactionReceipt? = null
            for (attempt in 1..20) {
                receipt = service.getTransactionReceipt(transactionHash)
                if (receipt != null) break
                Thread.sleep(100)
            }

            val confirmed = assertNotNull(receipt)
            assertEquals("0x1", confirmed.status)
            assertTrue(confirmed.gasUsed.signum() > 0)
            assertTrue(confirmed.blockNumber > blockBefore)
        } finally {
            service.shutdown()
        }
    }
}
