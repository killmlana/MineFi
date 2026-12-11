# USDC support

USDC support starts with a separate ERC-20 escrow contract, [`MineFiTokenVault.sol`](../contracts/MineFiTokenVault.sol). Keeping it separate from the native-token vault avoids changing an existing deployment and makes the different gas model explicit.

## Current status

The token vault and the plugin's exact ERC-20 amount model are implemented. WalletConnect approval/deposit transactions, token-specific Merkle publication, commands, and configuration still need to be wired before USDC can be enabled on a server.

## Contract model

One `MineFiTokenVault` deployment holds one ERC-20 token. Pass the official USDC contract address to its constructor. The account that deploys the vault becomes its immutable server account.

Deposits use `deposit(player, amount)`. The player first approves the vault to spend that amount of USDC, then calls `deposit`. The contract uses OpenZeppelin `SafeERC20` and rejects fee-on-transfer behavior so its recorded balance always matches the tokens received.

Withdrawals use the same signed fields as the native vault:

```solidity
Withdraw(address player, uint256 amount, uint256 nonce)
```

The EIP-712 domain name is `MineFiTokenVault`, version `1`. Amounts are token base units; USDC normally uses six decimal places. Unlike native-token withdrawals, the player receives the full signed token amount and the server pays the chain's native gas fee.

Merkle roots and emergency withdrawals follow the native vault format, but balances are expressed in token base units and each token vault has its own root.

## Deployment safety

- Get the token address from Circle's official contract-address list for the selected chain.
- Test the complete flow on the chain's testnet before using mainnet funds.
- Fund the server wallet with the chain's native token so it can relay withdrawals and publish roots.
- Never reuse a Merkle root generated for ETH or another token.

The plugin identifies an ERC-20 asset as `eip155:<chain-id>/erc20:<lowercase-token-address>`, which keeps liabilities for the same symbol on different chains separate.
