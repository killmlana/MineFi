package com.minefi.chain

import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale

data class Erc20Asset(
    val chainId: Long,
    val symbol: String,
    val tokenContract: String,
    val vaultContract: String,
    val decimals: Int,
) {
    init {
        require(chainId > 0) { "chain ID must be positive" }
        require(symbol.isNotBlank()) { "symbol cannot be blank" }
        require(isAddress(tokenContract)) { "invalid token contract" }
        require(isAddress(vaultContract)) { "invalid vault contract" }
        require(decimals in 0..36) { "decimals must be between 0 and 36" }
    }

    val currencyId: String =
        "eip155:$chainId/erc20:${tokenContract.lowercase(Locale.ROOT)}"

    fun toBaseUnits(amount: BigDecimal): BigInteger {
        require(amount.signum() >= 0) { "amount cannot be negative" }
        return try {
            amount.movePointRight(decimals).toBigIntegerExact()
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("$symbol supports at most $decimals decimal places")
        }
    }

    fun fromBaseUnits(amount: BigInteger): BigDecimal {
        require(amount.signum() >= 0) { "amount cannot be negative" }
        return BigDecimal(amount, decimals)
    }

    private fun isAddress(value: String): Boolean =
        EVM_ADDRESS.matches(value)

    private companion object {
        val EVM_ADDRESS = Regex("^0x[0-9a-fA-F]{40}$")
    }
}
