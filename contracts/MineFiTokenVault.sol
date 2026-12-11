// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "@openzeppelin/contracts/token/ERC20/IERC20.sol";
import "@openzeppelin/contracts/token/ERC20/utils/SafeERC20.sol";
import "@openzeppelin/contracts/utils/ReentrancyGuard.sol";
import "@openzeppelin/contracts/utils/cryptography/EIP712.sol";
import "@openzeppelin/contracts/utils/cryptography/ECDSA.sol";
import "@openzeppelin/contracts/utils/cryptography/MerkleProof.sol";
import "@openzeppelin/contracts/utils/Nonces.sol";

contract MineFiTokenVault is EIP712, Nonces, ReentrancyGuard {
    using ECDSA for bytes32;
    using SafeERC20 for IERC20;

    bytes32 private constant WITHDRAW_TYPEHASH =
        keccak256("Withdraw(address player,uint256 amount,uint256 nonce)");

    IERC20 public immutable token;
    address public immutable server;

    mapping(address => uint256) public balances;
    bytes32 public balanceRoot;
    uint256 public lastRootUpdate;

    event Deposited(address indexed player, address indexed payer, uint256 amount);
    event Withdrawn(address indexed player, uint256 amount);
    event BalanceRootUpdated(bytes32 root, uint256 timestamp);
    event DisputeWithdrawal(address indexed player, uint256 amount);

    constructor(IERC20 token_) EIP712("MineFiTokenVault", "1") {
        require(address(token_) != address(0), "zero token");
        token = token_;
        server = msg.sender;
    }

    function deposit(address player, uint256 amount) external nonReentrant {
        require(player != address(0), "zero player");
        require(amount > 0, "zero deposit");

        uint256 balanceBefore = token.balanceOf(address(this));
        token.safeTransferFrom(msg.sender, address(this), amount);
        require(
            token.balanceOf(address(this)) - balanceBefore == amount,
            "unsupported token fee"
        );

        balances[player] += amount;
        emit Deposited(player, msg.sender, amount);
    }

    function withdraw(
        address player,
        uint256 amount,
        bytes calldata signature
    ) external nonReentrant {
        require(msg.sender == server, "only server");
        require(amount > 0, "zero withdrawal");
        require(balances[player] >= amount, "insufficient balance");

        uint256 nonce = _useNonce(player);
        bytes32 structHash = keccak256(
            abi.encode(WITHDRAW_TYPEHASH, player, amount, nonce)
        );
        address signer = _hashTypedDataV4(structHash).recover(signature);
        require(signer == player, "invalid signature");

        balances[player] -= amount;
        token.safeTransfer(player, amount);

        emit Withdrawn(player, amount);
    }

    function updateBalanceRoot(bytes32 root) external {
        require(msg.sender == server, "only server");
        balanceRoot = root;
        lastRootUpdate = block.timestamp;
        emit BalanceRootUpdated(root, block.timestamp);
    }

    function verifyBalance(
        address player,
        uint256 claimedBalance,
        bytes32[] calldata proof
    ) external view returns (bool) {
        bytes32 leaf = keccak256(
            bytes.concat(keccak256(abi.encode(player, claimedBalance)))
        );
        return MerkleProof.verify(proof, balanceRoot, leaf);
    }

    function emergencyWithdraw(
        uint256 claimedBalance,
        bytes32[] calldata proof
    ) external nonReentrant {
        require(balanceRoot != bytes32(0), "no root published");
        require(
            block.timestamp > lastRootUpdate + 1 hours,
            "dispute period not elapsed"
        );

        bytes32 leaf = keccak256(
            bytes.concat(keccak256(abi.encode(msg.sender, claimedBalance)))
        );
        require(MerkleProof.verify(proof, balanceRoot, leaf), "invalid proof");

        uint256 amount = claimedBalance;
        if (amount > balances[msg.sender]) {
            amount = balances[msg.sender];
        }
        require(amount > 0, "nothing to withdraw");

        balances[msg.sender] -= amount;
        token.safeTransfer(msg.sender, amount);

        emit DisputeWithdrawal(msg.sender, amount);
    }

    function balanceOf(address player) external view returns (uint256) {
        return balances[player];
    }

    function getNonce(address player) external view returns (uint256) {
        return nonces(player);
    }
}
