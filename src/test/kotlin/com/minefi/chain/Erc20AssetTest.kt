package com.minefi.chain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger

class Erc20AssetTest {

    private val usdc = Erc20Asset(
        chainId = 8453,
        symbol = "USDC",
        tokenContract = "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913",
        vaultContract = "0x1111111111111111111111111111111111111111",
        decimals = 6,
    )

    @Test
    fun `uses a chain and contract scoped currency ID`() {
        assertEquals(
            "eip155:8453/erc20:0x833589fcd6edb6e08f4c7c32d4f71b54bda02913",
            usdc.currencyId,
        )
    }

    @Test
    fun `converts USDC to exact base units`() {
        assertEquals(BigInteger("12345678"), usdc.toBaseUnits(BigDecimal("12.345678")))
        assertEquals(BigDecimal("12.345678"), usdc.fromBaseUnits(BigInteger("12345678")))
    }

    @Test
    fun `rejects values smaller than one token unit`() {
        assertThrows(IllegalArgumentException::class.java) {
            usdc.toBaseUnits(BigDecimal("0.0000001"))
        }
    }

    @Test
    fun `rejects invalid addresses and negative values`() {
        assertThrows(IllegalArgumentException::class.java) {
            usdc.copy(tokenContract = "not-an-address")
        }
        assertThrows(IllegalArgumentException::class.java) {
            usdc.toBaseUnits(BigDecimal("-1"))
        }
    }
}
