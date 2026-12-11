# Non-blocking on-chain transfers

## Why the original approach froze the server

Vault's `Economy` interface is synchronous. `withdrawPlayer` and `depositPlayer` return an `EconomyResponse` immediately, and Vault has no asynchronous transfer method or callback. Most consumers invoke those methods on the Minecraft server thread.

A wallet approval cannot complete inside that call safely. It requires a WalletConnect round trip, human interaction, an RPC submission, and transaction confirmation. Waiting for any of those blocks the tick loop. Moving the work to another thread but calling `Future.get()` from `withdrawPlayer` still blocks the tick loop and has the same failure mode.

Vault also represents a payment as separate debit and credit calls. It does not provide a single `(sender, recipient, amount)` transfer operation, so MineFi cannot reliably turn arbitrary Vault activity into one on-chain player-to-player transfer. A credit could be the second half of a purchase, a job reward, an administrative grant, or a refund.

References:

- [Vault Economy interface](https://github.com/MilkBowl/VaultAPI/blob/master/src/main/java/net/milkbowl/vault/economy/Economy.java)
- [Paper scheduler documentation](https://docs.papermc.io/paper/dev/scheduler/)

## Supported design

MineFi should expose two clearly different paths rather than performing network work inside Vault callbacks.

### Fast economy

The existing Vault bridge remains a synchronous local ledger. Shops and other Vault plugins get an immediate success or failure response. No WalletConnect or RPC call runs inside `withdrawPlayer` or `depositPlayer`.

This mode is instant and compatible with existing plugins, but the server operates the ledger. Periodic roots provide evidence and recovery data; they do not make each local transaction trustless.

### Verified transfer

Strict on-chain player-to-player payments use a MineFi-owned asynchronous API instead of Vault:

```text
request transfer
  -> validate and reserve funds locally
  -> return a pending transfer ID immediately
  -> request the sender's EIP-712 signature asynchronously
  -> relay transferWithSig on a worker thread
  -> wait for the receipt on a worker thread
  -> finalize or release the reservation
  -> notify the player/plugin on the server thread
```

The vault contract needs `transferWithSig(from, to, amount, nonce, deadline, signature)`. The signature binds the sender, recipient, exact amount, nonce, deadline, chain ID, and vault address. The contract moves its own per-player balances, so the recipient receives an enforceable withdrawal right and the server cannot forge a transfer.

The Kotlin API should return `CompletableFuture<TransferResult>`. A MineFi-aware shop reserves the item while the future is pending and delivers it only after confirmation. `/wallet pay` and Book GUI payments can use the same service without touching the tick loop.

## Compatibility boundary

An arbitrary Vault shop cannot use strict verified transfers without an integration because its synchronous API has nowhere to represent `pending`. For those plugins, server operators must use the fast economy path.

If instant Vault purchases must later settle on-chain, a third model is possible: the player grants the server a bounded, expiring spending authorization once, local transactions enter a durable settlement queue, and a background worker batches them on-chain. That avoids freezes but is delegated, eventually consistent settlement—not per-transaction wallet approval. It should be labeled accordingly and include spending caps, expiry, revocation, retries, reconciliation, and an operator-funded gas policy.

## Implementation order

1. Add `transferWithSig` and contract tests.
2. Add durable pending-transfer and reservation tables.
3. Implement an asynchronous transfer service with no blocking waits on the server thread.
4. Add `/wallet pay` and Book GUI flows.
5. Publish an API/event for shops that can wait for asynchronous confirmation.
6. Consider delegated batch settlement separately; never silently present it as strict on-chain approval.
