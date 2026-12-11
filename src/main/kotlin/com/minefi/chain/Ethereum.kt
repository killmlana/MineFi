package com.minefi.chain

import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import org.bouncycastle.math.ec.ECAlgorithms
import org.bouncycastle.math.ec.ECPoint
import java.math.BigDecimal
import java.math.BigInteger

internal object Ethereum {

    private val curve = CustomNamedCurves.getByName("secp256k1")
    private val domain = ECDomainParameters(curve.curve, curve.g, curve.n, curve.h)
    private val halfCurveOrder = curve.n.shiftRight(1)
    private val weiPerEther = BigDecimal.TEN.pow(18)

    fun toWei(ether: BigDecimal): BigInteger = ether.multiply(weiPerEther).toBigInteger()

    fun fromWei(wei: BigInteger): BigDecimal = BigDecimal(wei).divide(weiPerEther)

    fun functionSelector(signature: String): String = "0x" + keccak256(signature.toByteArray()).toHex().take(8)

    fun addressFromPrivateKey(privateKey: String): String {
        val key = parsePrivateKey(privateKey)
        val publicKey = curve.g.multiply(key).normalize().getEncoded(false).copyOfRange(1, 65)
        return "0x" + keccak256(publicKey).copyOfRange(12, 32).toHex()
    }

    fun signLegacyTransaction(
        privateKey: String,
        chainId: Long,
        nonce: BigInteger,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        to: String,
        value: BigInteger,
        data: String = "0x",
    ): String {
        require(chainId >= 0) { "Chain ID must be non-negative" }
        val key = parsePrivateKey(privateKey)
        val toBytes = if (to.isBlank()) ByteArray(0) else decodeAddress(to)
        val dataBytes = hexToBytes(data)
        val unsignedFields = listOf(
            nonce.toUnsignedBytes(),
            gasPrice.toUnsignedBytes(),
            gasLimit.toUnsignedBytes(),
            toBytes,
            value.toUnsignedBytes(),
            dataBytes,
            BigInteger.valueOf(chainId).toUnsignedBytes(),
            ByteArray(0),
            ByteArray(0),
        )
        val transactionHash = keccak256(rlpList(unsignedFields))
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(key, domain))
        val signature = signer.generateSignature(transactionHash)
        val r = signature[0]
        val s = if (signature[1] > halfCurveOrder) curve.n.subtract(signature[1]) else signature[1]
        val publicKey = curve.g.multiply(key).normalize()
        val recoveryId = (0..3).firstOrNull { recoverPublicKey(it, r, s, transactionHash) == publicKey }
            ?: error("Unable to recover transaction signing key")
        val v = BigInteger.valueOf(recoveryId.toLong() + 35L + chainId * 2L)
        val signedFields = unsignedFields.take(6) + listOf(v.toUnsignedBytes(), r.toUnsignedBytes(), s.toUnsignedBytes())
        return "0x" + rlpList(signedFields).toHex()
    }

    fun keccak256(data: ByteArray): ByteArray {
        val digest = KeccakDigest(256)
        digest.update(data, 0, data.size)
        return ByteArray(32).also { digest.doFinal(it, 0) }
    }

    fun hexToBytes(value: String): ByteArray {
        val hex = value.removePrefix("0x")
        if (hex.isEmpty()) return ByteArray(0)
        require(hex.length % 2 == 0 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            "Invalid hexadecimal value"
        }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    private fun parsePrivateKey(value: String): BigInteger {
        val hex = value.removePrefix("0x")
        require(hex.isNotEmpty() && hex.length <= 64 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            "Invalid private key"
        }
        return BigInteger(hex, 16).also {
            require(it > BigInteger.ZERO && it < curve.n) { "Private key is outside the secp256k1 range" }
        }
    }

    private fun decodeAddress(value: String): ByteArray {
        val bytes = hexToBytes(value)
        require(bytes.size == 20) { "Invalid Ethereum address" }
        return bytes
    }

    private fun recoverPublicKey(recoveryId: Int, r: BigInteger, s: BigInteger, hash: ByteArray): ECPoint? {
        val x = r.add(curve.n.multiply(BigInteger.valueOf((recoveryId / 2).toLong())))
        if (x >= curve.curve.field.characteristic) return null
        val compressed = byteArrayOf((2 + (recoveryId and 1)).toByte()) + x.toFixedBytes(32)
        val point = curve.curve.decodePoint(compressed)
        if (!point.multiply(curve.n).isInfinity) return null

        val e = BigInteger(1, hash)
        val rInverse = r.modInverse(curve.n)
        return ECAlgorithms.sumOfTwoMultiplies(
            curve.g,
            e.negate().mod(curve.n).multiply(rInverse).mod(curve.n),
            point,
            s.multiply(rInverse).mod(curve.n),
        ).normalize()
    }

    private fun rlpList(values: List<ByteArray>): ByteArray {
        val payload = values.fold(ByteArray(0)) { result, value -> result + rlpBytes(value) }
        return rlpPrefix(payload.size, 0xc0, 0xf7) + payload
    }

    private fun rlpBytes(value: ByteArray): ByteArray {
        if (value.size == 1 && (value[0].toInt() and 0xff) < 0x80) return value
        return rlpPrefix(value.size, 0x80, 0xb7) + value
    }

    private fun rlpPrefix(length: Int, shortOffset: Int, longOffset: Int): ByteArray {
        if (length <= 55) return byteArrayOf((shortOffset + length).toByte())
        val lengthBytes = BigInteger.valueOf(length.toLong()).toUnsignedBytes()
        return byteArrayOf((longOffset + lengthBytes.size).toByte()) + lengthBytes
    }

    private fun BigInteger.toUnsignedBytes(): ByteArray {
        if (this == BigInteger.ZERO) return ByteArray(0)
        val bytes = toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private fun BigInteger.toFixedBytes(size: Int): ByteArray {
        val bytes = toUnsignedBytes()
        require(bytes.size <= size) { "Value does not fit in $size bytes" }
        return ByteArray(size - bytes.size) + bytes
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
