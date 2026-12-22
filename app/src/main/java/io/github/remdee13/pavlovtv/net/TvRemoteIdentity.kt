package io.github.remdee13.pavlovtv.net

import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Who PavlovTV is to the TV's own remote service: a key and a self-signed certificate, made on
 * this TV the first time and kept in the app's private folder, out of any backup. The service
 * remembers the certificate when the user pairs the two, and knows PavlovTV by it from then on.
 */
internal class TvRemoteIdentity private constructor(val key: PrivateKey, val certificate: X509Certificate) {
    companion object {
        private const val KEY_FILE = "key.der"
        private const val CERTIFICATE_FILE = "certificate.der"

        fun loadOrCreate(dir: File): TvRemoteIdentity = load(dir) ?: create().also { made ->
            dir.mkdirs()
            File(dir, KEY_FILE).writeBytes(made.key.encoded)
            File(dir, CERTIFICATE_FILE).writeBytes(made.certificate.encoded)
        }

        private fun load(dir: File): TvRemoteIdentity? = runCatching {
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(File(dir, KEY_FILE).readBytes()))
            TvRemoteIdentity(key, certificate(File(dir, CERTIFICATE_FILE).readBytes()))
        }.getOrNull()

        fun create(name: String = "PavlovTV"): TvRemoteIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val sha256WithRsa = sequence(SHA256_WITH_RSA, byteArrayOf(5, 0))
            val who = sequence(tagged(0x31, sequence(COMMON_NAME, tagged(0x0C, name.toByteArray()))))
            val certified = sequence(
                tagged(0xA0, integer(BigInteger.valueOf(2))),
                integer(BigInteger(63, SecureRandom()).add(BigInteger.ONE)),
                sha256WithRsa,
                who,
                // Fixed dates: a TV's clock can be years off right after it is plugged in.
                sequence(tagged(0x17, "200101000000Z".toByteArray()), tagged(0x17, "491231235959Z".toByteArray())),
                who,
                pair.public.encoded,
                tagged(0xA3, sequence(sequence(BASIC_CONSTRAINTS, tagged(0x04, sequence(byteArrayOf(1, 1, -1)))))),
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(pair.private)
                update(certified)
                sign()
            }
            return TvRemoteIdentity(pair.private, certificate(sequence(certified, sha256WithRsa, tagged(0x03, byteArrayOf(0) + signature))))
        }

        private fun certificate(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        // DER, the format certificates are written in: a tag, a length, the content.
        private val SHA256_WITH_RSA = byteArrayOf(6, 9, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 1, 1, 11)
        private val COMMON_NAME = byteArrayOf(6, 3, 0x55, 4, 3)
        private val BASIC_CONSTRAINTS = byteArrayOf(6, 3, 0x55, 0x1D, 0x13)

        private fun tagged(tag: Int, content: ByteArray): ByteArray {
            val length = when {
                content.size < 0x80 -> byteArrayOf(content.size.toByte())
                content.size < 0x100 -> byteArrayOf(0x81.toByte(), content.size.toByte())
                else -> byteArrayOf(0x82.toByte(), (content.size shr 8).toByte(), content.size.toByte())
            }
            return byteArrayOf(tag.toByte()) + length + content
        }

        private fun sequence(vararg parts: ByteArray) = tagged(0x30, parts.fold(ByteArray(0)) { all, part -> all + part })

        private fun integer(value: BigInteger) = tagged(0x02, value.toByteArray())
    }
}
