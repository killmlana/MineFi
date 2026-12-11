package com.minefi.permissions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MineFiPermissionsTest {

    @Test
    fun `public and book aliases use the same permission`() {
        assertEquals(MineFiPermissions.WALLET_CONNECT, MineFiPermissions.forSubcommand("connect"))
        assertEquals(MineFiPermissions.WALLET_CONNECT, MineFiPermissions.forSubcommand("_connect"))
        assertEquals(MineFiPermissions.WALLET_DEPOSIT, MineFiPermissions.forSubcommand("approve"))
        assertEquals(MineFiPermissions.WALLET_DEPOSIT, MineFiPermissions.forSubcommand("_deposit"))
        assertEquals(MineFiPermissions.WALLET_WITHDRAW, MineFiPermissions.forSubcommand("withdraw"))
        assertEquals(MineFiPermissions.WALLET_WITHDRAW, MineFiPermissions.forSubcommand("_withdraw"))
    }

    @Test
    fun `provider permission is normalized`() {
        assertEquals(
            "minefi.command.wallet.deposit.razorpay",
            MineFiPermissions.depositProvider("RazorPay"),
        )
    }

    @Test
    fun `unknown command has no action permission`() {
        assertNull(MineFiPermissions.forSubcommand("unknown"))
    }

    @Test
    fun `every concrete permission is declared in plugin metadata`() {
        val pluginYml = checkNotNull(javaClass.getResourceAsStream("/plugin.yml"))
            .bufferedReader()
            .use { it.readText() }
        val permissions = listOf(
            MineFiPermissions.PLAYER,
            MineFiPermissions.ADMIN,
            MineFiPermissions.WALLET,
            MineFiPermissions.WALLET_CONNECT,
            MineFiPermissions.WALLET_DISCONNECT,
            MineFiPermissions.WALLET_DEPOSIT,
            MineFiPermissions.depositProvider("crypto"),
            MineFiPermissions.depositProvider("stripe"),
            MineFiPermissions.depositProvider("razorpay"),
            MineFiPermissions.WALLET_WITHDRAW,
            MineFiPermissions.WALLET_INFO,
            MineFiPermissions.WALLET_HISTORY,
            MineFiPermissions.WALLET_VERIFY,
            MineFiPermissions.WALLET_SEND,
            MineFiPermissions.WALLET_SIGN,
            MineFiPermissions.WALLET_ITEM,
            MineFiPermissions.WITHDRAW_COOLDOWN_BYPASS,
        )

        permissions.forEach { permission ->
            assertTrue(pluginYml.contains("  $permission:"), "$permission is missing from plugin.yml")
        }
    }
}
