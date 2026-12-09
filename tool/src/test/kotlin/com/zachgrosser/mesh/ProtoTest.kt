package com.zachgrosser.mesh

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtoTest {

    @Test
    fun roundTripsEveryWireType() {
        val p = Proto.build {
            varint(1, 300)
            int(2, -5)
            fixed32(3, 0xFFFFFFFFL)
            float(4, 6.25f)
            string(5, "héllo")
            message(6) { bool(1, true) }
        }
        val back = Proto.parse(p.encode())
        assertEquals(300, back.int(1))
        assertEquals(-5, back.int(2))
        assertEquals(0xFFFFFFFFL, back.uint(3))
        assertEquals(6.25f, back.float(4))
        assertEquals("héllo", back.string(5))
        assertTrue(back.message(6)!!.bool(1))
    }

    @Test
    fun negativeInt32IsTenBytes() {
        // Field 1, then -1 as a 64-bit varint.
        assertEquals(11, Proto.build { int(1, -1) }.encode().size)
    }

    @Test
    fun editKeepsUnknownFields() {
        val original = Proto.build { string(2, "Old"); string(3, "OLD"); varint(99, 7) }
        val edited = Proto.parse(original.encode()).edit { remove(2); string(2, "New") }
        val back = Proto.parse(edited.encode())
        assertEquals("New", back.string(2))
        assertEquals("OLD", back.string(3))
        assertEquals(7, back.int(99))
    }

    @Test
    fun readsPackedAndUnpackedRepeats() {
        val packed = Proto.build { bytes(1, byteArrayOf(1, 0, 0, 0, 2, 0, 0, 0)) }
        assertEquals(listOf(1L, 2L), packed.fixed32s(1))
        val unpacked = Proto.build { fixed32(1, 3); fixed32(1, 4) }
        assertEquals(listOf(3L, 4L), Proto.parse(unpacked.encode()).fixed32s(1))
    }

    @Test
    fun rejectsTruncatedInput() {
        val bytes = Proto.build { string(1, "hello") }.encode()
        assertFailsWith<ProtoException> { Proto.parse(bytes.copyOf(bytes.size - 2)) }
    }

    @Test
    fun missingFieldsAreDefaults() {
        assertEquals(0, Proto.EMPTY.int(1))
        assertEquals("", Proto.EMPTY.string(2))
        assertNull(Proto.EMPTY.message(3))
        assertContentEquals(ByteArray(0), Proto.EMPTY.bytes(4))
    }
}
