package com.minefi.chain

import kotlin.test.Test
import kotlin.test.assertEquals
import java.math.BigDecimal
import java.math.BigInteger

class EthereumTest {

    @Test
    fun `derives an address from a private key`() {
        val privateKey = "46".repeat(32)

        assertEquals(
            "0x9d8a62f656a8d1615c1294fd71e9cfb3e4855a4f",
            Ethereum.addressFromPrivateKey(privateKey),
        )
    }

    @Test
    fun `signs an EIP-155 legacy transaction`() {
        val signed = Ethereum.signLegacyTransaction(
            privateKey = "46".repeat(32),
            chainId = 1,
            nonce = BigInteger.valueOf(9),
            gasPrice = BigInteger("20000000000"),
            gasLimit = BigInteger.valueOf(21000),
            to = "0x3535353535353535353535353535353535353535",
            value = BigInteger("1000000000000000000"),
        )

        assertEquals(
            "0xf86c098504a817c800825208943535353535353535353535353535353535353535" +
                "880de0b6b3a76400008025a028ef61340bd939bc2195fe537567866003e1a15d3c71" +
                "ff63e1590620aa636276a067cbe9d8997f761aecb703304b3800ccf555c9f3dc6421" +
                "4b297fb1966a3b6d83",
            signed,
        )
    }

    @Test
    fun `encodes selectors and ether values`() {
        assertEquals("0xa9059cbb", Ethereum.functionSelector("transfer(address,uint256)"))
        assertEquals(BigInteger("1250000000000000000"), Ethereum.toWei(BigDecimal("1.25")))
        assertEquals(BigDecimal("1.25"), Ethereum.fromWei(BigInteger("1250000000000000000")))
    }
}
