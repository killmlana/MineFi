package com.minefi.permissions

import java.util.Locale

object MineFiPermissions {
    const val PLAYER = "minefi.player"
    const val ADMIN = "minefi.admin"

    const val WALLET = "minefi.command.wallet"
    const val WALLET_CONNECT = "minefi.command.wallet.connect"
    const val WALLET_DISCONNECT = "minefi.command.wallet.disconnect"
    const val WALLET_DEPOSIT = "minefi.command.wallet.deposit"
    const val WALLET_WITHDRAW = "minefi.command.wallet.withdraw"
    const val WALLET_INFO = "minefi.command.wallet.info"
    const val WALLET_HISTORY = "minefi.command.wallet.history"
    const val WALLET_VERIFY = "minefi.command.wallet.verify"
    const val WALLET_SEND = "minefi.command.wallet.send"
    const val WALLET_SIGN = "minefi.command.wallet.sign"

    const val WALLET_ITEM = "minefi.item.wallet"
    const val WITHDRAW_COOLDOWN_BYPASS = "minefi.bypass.withdraw-cooldown"

    fun forSubcommand(subcommand: String): String? = when (subcommand.lowercase()) {
        "connect", "_connect" -> WALLET_CONNECT
        "disconnect" -> WALLET_DISCONNECT
        "_deposit_menu", "_deposit", "approve" -> WALLET_DEPOSIT
        "_withdraw_menu", "_withdraw", "withdraw" -> WALLET_WITHDRAW
        "info", "_info" -> WALLET_INFO
        "history", "_history" -> WALLET_HISTORY
        "verify", "_verify" -> WALLET_VERIFY
        "send" -> WALLET_SEND
        "sign" -> WALLET_SIGN
        else -> null
    }

    fun depositProvider(provider: String): String =
        "$WALLET_DEPOSIT.${provider.lowercase(Locale.ROOT)}"
}
