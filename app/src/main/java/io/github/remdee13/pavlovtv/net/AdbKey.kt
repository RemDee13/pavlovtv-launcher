package io.github.remdee13.pavlovtv.net

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher

/**
 * Who PavlovTV is to the TV's debugging: a key made on this TV the first time it is needed and
 * kept in the app's private folder, out of any backup. The TV asks the user about it once.
 */
internal class AdbKey private constructor(private val key: PrivateKey) {
    /** What the TV is given to remember: the public half the way adb writes it, and a name. */
    val introduction: ByteArray = "${encode((key as RSAPrivateKey).modulus)} PavlovTV@tv\u0000".toByteArray()

    /** Proof that we hold the key: the TV's random token, signed as if it were a SHA-1 hash. */
    fun sign(token: ByteArray): ByteArray = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, key)
        doFinal(SHA1_PREFIX + token)
    }

    companion object {
        private const val BITS = 2048
        private const val BYTES = BITS / 8
        private val EXPONENT = RSAKeyGenParameterSpec.F4

        /** How a signature says that a SHA-1 hash follows. */
        private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14)

        fun loadOrCreate(file: File): AdbKey {
            runCatching { return AdbKey(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(file.readBytes()))) }
            val made = KeyPairGenerator.getInstance("RSA").apply { initialize(RSAKeyGenParameterSpec(BITS, EXPONENT)) }.generateKeyPair().private
            file.parentFile?.mkdirs()
            file.writeBytes(made.encoded)
            return AdbKey(made)
        }

        /**
         * adb's own form of a public key: its length in words, two numbers that make checking
         * signatures quick (-1/n mod 2^32 and 2^4096 mod n), the exponent; little-endian, in Base64.
         */
        fun encode(modulus: BigInteger): String {
            val word = BigInteger.ONE.shiftLeft(32)
            val out = ByteBuffer.allocate(4 + 4 + BYTES + BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(BYTES / 4)
            out.putInt(word.subtract(modulus.modInverse(word)).toInt())
            out.put(littleEndian(modulus))
            out.put(littleEndian(BigInteger.ONE.shiftLeft(BITS * 2).mod(modulus)))
            out.putInt(EXPONENT.toInt())
            return Base64.getEncoder().encodeToString(out.array())
        }

        private fun littleEndian(value: BigInteger): ByteArray {
            val big = value.toByteArray()
            return ByteArray(BYTES) { i -> if (i < big.size) big[big.size - 1 - i] else 0 }
        }
    }
}
