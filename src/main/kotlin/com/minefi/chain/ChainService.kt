package com.minefi.chain

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicLong

data class TransactionReceipt(
    val transactionHash: String?,
    val blockNumber: BigInteger,
    val gasUsed: BigInteger,
    val status: String?,
)

class ChainService(private val rpcUrl: String, private val chainId: Long = 31337) {

    private val client = OkHttpClient()
    private val requestIds = AtomicLong(1)

    fun getBalanceWei(address: String): BigInteger {
        return rpcQuantity("eth_getBalance", address, "latest")
    }

    fun getBalanceEther(address: String): BigDecimal = Ethereum.fromWei(getBalanceWei(address))

    fun getTokenBalance(tokenContract: String, walletAddress: String): BigInteger {
        val data = "0x70a08231000000000000000000000000${walletAddress.removePrefix("0x")}"
        return callContract(walletAddress, tokenContract, data)
    }

    fun getTransactionReceipt(txHash: String): TransactionReceipt? {
        val result = rpc("eth_getTransactionReceipt", txHash)
        if (result is JsonNull) return null
        val receipt = result.asJsonObject
        return TransactionReceipt(
            transactionHash = receipt.stringOrNull("transactionHash"),
            blockNumber = receipt.quantity("blockNumber"),
            gasUsed = receipt.quantity("gasUsed"),
            status = receipt.stringOrNull("status"),
        )
    }

    fun estimateTransferGasEther(): BigDecimal {
        val gasCostWei = rpcQuantity("eth_gasPrice").multiply(BigInteger.valueOf(21000))
        val buffered = gasCostWei.multiply(BigInteger.valueOf(110)).divide(BigInteger.valueOf(100))
        return Ethereum.fromWei(buffered)
    }

    fun sendEth(privateKey: String, to: String, amountEther: BigDecimal): String {
        return sendTransaction(
            privateKey = privateKey,
            to = to,
            value = Ethereum.toWei(amountEther),
            gasLimit = BigInteger.valueOf(21000),
            failurePrefix = "Send failed",
        )
    }

    fun vaultDeposit(
        privateKey: String,
        contractAddress: String,
        playerAddress: String,
        amountWei: BigInteger,
    ): String {
        val paddedAddress = playerAddress.removePrefix("0x").padStart(64, '0')
        return sendTransaction(
            privateKey = privateKey,
            to = contractAddress,
            value = amountWei,
            data = "0xf340fa01$paddedAddress",
            gasLimit = BigInteger.valueOf(100000),
            failurePrefix = "Deposit failed",
        )
    }

    fun vaultWithdraw(
        privateKey: String,
        contractAddress: String,
        playerAddress: String,
        amountWei: BigInteger,
        signature: ByteArray,
    ): String {
        val paddedPlayer = playerAddress.removePrefix("0x").padStart(64, '0')
        val paddedAmount = amountWei.toString(16).padStart(64, '0')
        val signatureHex = signature.toHex()
        val signatureLength = signature.size.toString(16).padStart(64, '0')
        val paddedSignature = signatureHex.padEnd(((signature.size + 31) / 32) * 64, '0')
        val offset = "60".padStart(64, '0')
        val data = "${Ethereum.functionSelector("withdraw(address,uint256,bytes)")}" +
            "$paddedPlayer$paddedAmount$offset$signatureLength$paddedSignature"

        return sendTransaction(
            privateKey = privateKey,
            to = contractAddress,
            value = BigInteger.ZERO,
            data = data,
            gasLimit = BigInteger.valueOf(150000),
            failurePrefix = "Withdraw failed",
        )
    }

    fun vaultBalanceOf(contractAddress: String, playerAddress: String): BigInteger {
        val paddedAddress = playerAddress.removePrefix("0x").padStart(64, '0')
        return callContract(playerAddress, contractAddress, "0xe3d670d7$paddedAddress")
    }

    fun vaultGetNonce(contractAddress: String, playerAddress: String): BigInteger {
        val paddedAddress = playerAddress.removePrefix("0x").padStart(64, '0')
        return callContract(playerAddress, contractAddress, "0x7ecebe00$paddedAddress")
    }

    fun vaultUpdateRoot(
        privateKey: String,
        contractAddress: String,
        rootBytes: ByteArray,
    ): String {
        require(rootBytes.size == 32) { "Merkle root must be 32 bytes" }
        val data = Ethereum.functionSelector("updateBalanceRoot(bytes32)") + rootBytes.toHex()
        return sendTransaction(
            privateKey = privateKey,
            to = contractAddress,
            value = BigInteger.ZERO,
            data = data,
            gasLimit = BigInteger.valueOf(100000),
            failurePrefix = "Root update failed",
        )
    }

    fun getCurrentBlockNumber(): BigInteger = rpcQuantity("eth_blockNumber")

    fun shutdown() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        client.cache?.close()
    }

    private fun sendTransaction(
        privateKey: String,
        to: String,
        value: BigInteger,
        data: String = "0x",
        gasLimit: BigInteger,
        failurePrefix: String,
    ): String {
        val sender = Ethereum.addressFromPrivateKey(privateKey)
        val nonce = rpcQuantity("eth_getTransactionCount", sender, "pending")
        val gasPrice = rpcQuantity("eth_gasPrice")
        val signed = Ethereum.signLegacyTransaction(
            privateKey = privateKey,
            chainId = chainId,
            nonce = nonce,
            gasPrice = gasPrice,
            gasLimit = gasLimit,
            to = to,
            value = value,
            data = data,
        )
        return try {
            rpc("eth_sendRawTransaction", signed).asString
        } catch (e: RuntimeException) {
            throw RuntimeException("$failurePrefix: ${e.message}", e)
        }
    }

    private fun callContract(from: String, to: String, data: String): BigInteger {
        val transaction = JsonObject().apply {
            addProperty("from", from)
            addProperty("to", to)
            addProperty("data", data)
        }
        return rpc("eth_call", transaction, "latest").asString.hexQuantity()
    }

    private fun rpcQuantity(method: String, vararg params: Any): BigInteger {
        return rpc(method, *params).asString.hexQuantity()
    }

    private fun rpc(method: String, vararg params: Any): JsonElement {
        require(rpcUrl.isNotBlank()) { "RPC URL is not configured" }
        val body = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("id", requestIds.getAndIncrement())
            addProperty("method", method)
            add("params", JsonArray().apply { params.forEach { add(it.toJson()) } })
        }
        val request = Request.Builder()
            .url(rpcUrl)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string()
                ?: throw RuntimeException("RPC returned an empty response")
            if (!response.isSuccessful) {
                throw RuntimeException("RPC HTTP ${response.code}: ${responseBody.take(300)}")
            }
            val payload = JsonParser.parseString(responseBody).asJsonObject
            val error = payload.getAsJsonObject("error")
            if (error != null) {
                val code = error.get("code")?.asInt
                val message = error.get("message")?.asString ?: "Unknown RPC error"
                throw RuntimeException(if (code == null) message else "$message ($code)")
            }
            return payload.get("result") ?: JsonNull.INSTANCE
        }
    }

    private fun Any.toJson(): JsonElement = when (this) {
        is JsonElement -> this
        is String -> com.google.gson.JsonPrimitive(this)
        is Number -> com.google.gson.JsonPrimitive(this)
        is Boolean -> com.google.gson.JsonPrimitive(this)
        else -> throw IllegalArgumentException("Unsupported JSON-RPC parameter type: ${this::class.java.name}")
    }

    private fun JsonObject.stringOrNull(name: String): String? {
        val value = get(name)
        return if (value == null || value.isJsonNull) null else value.asString
    }

    private fun JsonObject.quantity(name: String): BigInteger = stringOrNull(name)?.hexQuantity() ?: BigInteger.ZERO

    private fun String.hexQuantity(): BigInteger {
        val value = removePrefix("0x")
        return if (value.isEmpty()) BigInteger.ZERO else BigInteger(value, 16)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
