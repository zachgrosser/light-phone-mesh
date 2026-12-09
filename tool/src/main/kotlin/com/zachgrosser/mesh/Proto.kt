package com.zachgrosser.mesh

import java.io.ByteArrayOutputStream

class ProtoException(message: String) : Exception(message)

// Just enough of the protobuf wire format for Meshtastic's messages. Fields we don't know are
// kept, so a radio setting can be changed and sent back without dropping the rest of it.
class Proto private constructor(val fields: List<Field>) {

    class Field(val number: Int, val wireType: Int, val value: Long = 0, val bytes: ByteArray? = null)

    fun has(number: Int): Boolean = fields.any { it.number == number }

    private fun last(number: Int): Field? = fields.lastOrNull { it.number == number }

    fun long(number: Int): Long = last(number)?.value ?: 0L
    fun int(number: Int): Int = long(number).toInt()
    fun uint(number: Int): Long = long(number) and 0xFFFFFFFFL
    fun bool(number: Int): Boolean = long(number) != 0L
    fun float(number: Int): Float = Float.fromBits(long(number).toInt())
    fun sint(number: Int): Int = long(number).let { ((it ushr 1) xor -(it and 1)).toInt() }
    fun bytes(number: Int): ByteArray = last(number)?.bytes ?: ByteArray(0)
    fun string(number: Int): String = last(number)?.bytes?.decodeToString() ?: ""
    fun message(number: Int): Proto? = last(number)?.bytes?.let { parse(it) }
    fun messages(number: Int): List<Proto> = fields.filter { it.number == number && it.bytes != null }.map { parse(it.bytes!!) }

    // Repeated numbers, packed or not.
    fun fixed32s(number: Int): List<Long> = fields.filter { it.number == number }.flatMap { field ->
        val packed = field.bytes ?: return@flatMap listOf(field.value and 0xFFFFFFFFL)
        (0 until packed.size / 4).map { i -> readFixed(packed, i * 4, 4) }
    }

    fun varints(number: Int): List<Long> = fields.filter { it.number == number }.flatMap { field ->
        val packed = field.bytes ?: return@flatMap listOf(field.value)
        val values = mutableListOf<Long>()
        val cursor = Cursor(packed)
        while (cursor.hasMore()) values += cursor.varint()
        values
    }

    fun edit(block: ProtoWriter.() -> Unit): Proto = ProtoWriter(fields.toMutableList()).apply(block).build()

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        for (field in fields) {
            writeVarint(out, (field.number.toLong() shl 3) or field.wireType.toLong())
            when (field.wireType) {
                WIRE_VARINT -> writeVarint(out, field.value)
                WIRE_FIXED64 -> repeat(8) { out.write((field.value ushr (8 * it)).toInt() and 0xFF) }
                WIRE_BYTES -> {
                    val bytes = field.bytes ?: ByteArray(0)
                    writeVarint(out, bytes.size.toLong())
                    out.write(bytes)
                }
                WIRE_FIXED32 -> repeat(4) { out.write((field.value ushr (8 * it)).toInt() and 0xFF) }
            }
        }
        return out.toByteArray()
    }

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_BYTES = 2
        const val WIRE_FIXED32 = 5

        val EMPTY = Proto(emptyList())

        fun parse(bytes: ByteArray): Proto {
            val cursor = Cursor(bytes)
            val fields = mutableListOf<Field>()
            while (cursor.hasMore()) {
                val key = cursor.varint()
                val number = (key ushr 3).toInt()
                val wireType = (key and 7).toInt()
                if (number <= 0) throw ProtoException("bad field number")
                fields += when (wireType) {
                    WIRE_VARINT -> Field(number, wireType, value = cursor.varint())
                    WIRE_FIXED64 -> Field(number, wireType, value = cursor.fixed(8))
                    WIRE_BYTES -> Field(number, wireType, bytes = cursor.take(cursor.varint()))
                    WIRE_FIXED32 -> Field(number, wireType, value = cursor.fixed(4))
                    else -> throw ProtoException("unsupported wire type $wireType")
                }
            }
            return Proto(fields)
        }

        fun build(block: ProtoWriter.() -> Unit): Proto = ProtoWriter(mutableListOf()).apply(block).build()

        internal fun create(fields: List<Field>) = Proto(fields)

        private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }

        private fun readFixed(bytes: ByteArray, offset: Int, size: Int): Long {
            var v = 0L
            for (i in 0 until size) v = v or ((bytes[offset + i].toLong() and 0xFF) shl (8 * i))
            return v
        }
    }

    private class Cursor(val bytes: ByteArray) {
        var position = 0
        fun hasMore() = position < bytes.size

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (position >= bytes.size || shift > 63) throw ProtoException("truncated varint")
                val b = bytes[position++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }

        fun fixed(size: Int): Long {
            if (position + size > bytes.size) throw ProtoException("truncated fixed")
            return readFixed(bytes, position, size).also { position += size }
        }

        fun take(length: Long): ByteArray {
            if (length < 0 || position + length > bytes.size) throw ProtoException("truncated bytes")
            return bytes.copyOfRange(position, position + length.toInt()).also { position += length.toInt() }
        }
    }
}

class ProtoWriter internal constructor(private val fields: MutableList<Proto.Field>) {

    fun remove(number: Int) {
        fields.removeAll { it.number == number }
    }

    // uint32, int32, enums. Negative int32s are sign-extended, as protobuf does.
    fun varint(number: Int, value: Long) {
        fields += Proto.Field(number, Proto.WIRE_VARINT, value = value)
    }

    fun int(number: Int, value: Int) = varint(number, value.toLong())
    fun bool(number: Int, value: Boolean) = varint(number, if (value) 1 else 0)

    fun fixed32(number: Int, value: Long) {
        fields += Proto.Field(number, Proto.WIRE_FIXED32, value = value and 0xFFFFFFFFL)
    }

    fun float(number: Int, value: Float) = fixed32(number, value.toRawBits().toLong())

    fun bytes(number: Int, value: ByteArray) {
        fields += Proto.Field(number, Proto.WIRE_BYTES, bytes = value)
    }

    fun string(number: Int, value: String) = bytes(number, value.encodeToByteArray())
    fun message(number: Int, value: Proto) = bytes(number, value.encode())
    fun message(number: Int, block: ProtoWriter.() -> Unit) = message(number, Proto.build(block))

    fun build(): Proto = Proto.create(fields.toList())
}
