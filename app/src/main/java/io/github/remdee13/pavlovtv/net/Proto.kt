package io.github.remdee13.pavlovtv.net

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Just enough of the protobuf wire format for the few small messages of [TvRemote]: whole numbers,
 * bytes, text and nested messages. A full protobuf library would be bigger than the feature.
 */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, value: Int) = apply {
        varint(field shl 3)
        varint(value)
    }

    fun bytes(field: Int, value: ByteArray) = apply {
        varint(field shl 3 or 2)
        varint(value.size)
        out.write(value)
    }

    fun text(field: Int, value: String) = bytes(field, value.toByteArray())

    fun message(field: Int, fill: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(fill).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun varint(value: Int) {
        var rest = value
        while (rest and 0x7F.inv() != 0) {
            out.write(rest and 0x7F or 0x80)
            rest = rest ushr 7
        }
        out.write(rest)
    }

    /** The message with its length in front, as it goes over the wire. */
    fun delimited(): ByteArray = ProtoWriter().also { it.varint(out.size()) }.toByteArray() + toByteArray()
}

/** A received message: its fields by number. Unknown ones are kept and ignored. */
internal class ProtoMessage private constructor(private val ints: Map<Int, Long>, private val blobs: Map<Int, ByteArray>) {
    operator fun contains(field: Int) = field in ints || field in blobs

    fun int(field: Int): Int = ints[field]?.toInt() ?: 0

    fun bytes(field: Int): ByteArray = blobs[field] ?: ByteArray(0)

    fun message(field: Int): ProtoMessage = parse(bytes(field))

    companion object {
        private const val MAX_MESSAGE = 64 * 1024

        fun parse(data: ByteArray): ProtoMessage {
            val ints = mutableMapOf<Int, Long>()
            val blobs = mutableMapOf<Int, ByteArray>()
            var at = 0
            fun varint(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    require(at < data.size && shift < 64) { "bad number" }
                    val b = data[at++].toInt()
                    value = value or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return value
                    shift += 7
                }
            }
            fun take(count: Long): ByteArray {
                require(count >= 0 && count <= data.size - at) { "bad length" }
                return data.copyOfRange(at, at + count.toInt()).also { at += count.toInt() }
            }
            while (at < data.size) {
                val tag = varint()
                val field = (tag ushr 3).toInt()
                when ((tag and 7).toInt()) {
                    0 -> ints[field] = varint()
                    1 -> take(8)
                    2 -> blobs[field] = take(varint())
                    5 -> take(4)
                    else -> throw IllegalArgumentException("bad field")
                }
            }
            return ProtoMessage(ints, blobs)
        }

        /** The next length-prefixed message, or null at the end of the stream. */
        fun read(input: InputStream): ProtoMessage? {
            var length = 0
            var shift = 0
            while (true) {
                val b = input.read()
                if (b < 0) return null
                length = length or (b and 0x7F shl shift)
                if (b and 0x80 == 0) break
                shift += 7
                require(shift < 28) { "bad length" }
            }
            require(length <= MAX_MESSAGE) { "too long" }
            val data = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(data, read, length - read)
                if (n < 0) return null
                read += n
            }
            return parse(data)
        }
    }
}
