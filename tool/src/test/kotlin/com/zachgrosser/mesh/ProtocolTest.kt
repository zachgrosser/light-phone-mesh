package com.zachgrosser.mesh

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtocolTest {

    @Test
    fun framesHaveHeaderAndLength() {
        val frame = Frames.encode(byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0, 3, 1, 2, 3), frame)
    }

    @Test
    fun readerSkipsNoiseBetweenFrames() {
        val stream = "boot log\n".encodeToByteArray() + Frames.encode(byteArrayOf(7)) +
            byteArrayOf(0x94.toByte(), 0x00) + Frames.encode(byteArrayOf(8, 9))
        val reader = Frames.Reader()
        val out = stream.toList().mapNotNull { reader.push(it.toInt()) }
        assertEquals(2, out.size)
        assertContentEquals(byteArrayOf(7), out[0])
        assertContentEquals(byteArrayOf(8, 9), out[1])
    }

    @Test
    fun readerDropsOversizedFrames() {
        val reader = Frames.Reader()
        val bogus = byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0x7F, 0x7F)
        assertTrue((bogus + Frames.encode(byteArrayOf(5))).toList().mapNotNull { reader.push(it.toInt()) }.single().contentEquals(byteArrayOf(5)))
    }

    @Test
    fun textPacketMatchesMeshtasticLayout() {
        val bytes = ToRadio.packet(to = BROADCAST, channel = 2, id = 0x12345678, portnum = Port.TEXT_MESSAGE,
            payload = "hi".encodeToByteArray(), wantAck = true)
        val packet = Proto.parse(bytes).message(1)!!
        assertEquals(BROADCAST, packet.uint(2))
        assertEquals(2, packet.int(3))
        assertEquals(0x12345678L, packet.uint(6))
        assertTrue(packet.bool(10))
        val data = packet.message(4)!!
        assertEquals(Port.TEXT_MESSAGE, data.int(1))
        assertEquals("hi", data.string(2))
    }

    @Test
    fun decodesFromRadioVariants() {
        val myInfo = Proto.build { message(3) { varint(1, 0xA1B2C3D4) } }.encode()
        assertEquals(0xA1B2C3D4L, assertIs<FromRadio.MyInfo>(FromRadio.decode(myInfo)).myNodeNum)

        val complete = Proto.build { varint(7, 42) }.encode()
        assertEquals(42L, assertIs<FromRadio.ConfigComplete>(FromRadio.decode(complete)).id)

        val node = Proto.build {
            message(4) {
                varint(1, 0x1234)
                message(2) { string(1, "!00001234"); string(2, "Hilltop"); string(3, "HILL"); varint(5, 43) }
                message(3) { fixed32(1, (47.6 * 1e7).toLong()); fixed32(2, (-122.3 * 1e7).toLong()) }
                fixed32(5, 1_700_000_000)
                message(6) { varint(1, 101); float(2, 4.2f) }
                varint(9, 2)
                bool(10, true)
            }
        }.encode()
        val n = assertIs<FromRadio.NodeInfo>(FromRadio.decode(node)).node
        assertEquals("Hilltop", n.longName)
        assertEquals("HILL", n.shortName)
        assertEquals("HELTEC V3", hardwareName(n.user!!.hwModel))
        assertEquals(-122.3, n.position!!.longitude, 1e-6)
        assertEquals(2, n.hopsAway)
        assertTrue(n.isFavorite)
        assertEquals("Plugged in · 4.20 V", Format.battery(n.deviceMetrics))
    }

    @Test
    fun zeroPositionIsNoFix() {
        assertNull(decodePosition(Proto.build { fixed32(1, 0); fixed32(2, 0) }))
    }

    @Test
    fun routeSnrsAreQuarterDecibels() {
        val route = decodeRoute(Proto.build {
            fixed32(1, 0xAA)
            bytes(2, Proto.build { int(1, 26) }.encode().drop(1).toByteArray())
        })
        assertEquals(listOf(0xAAL), route.towards)
        assertEquals(listOf<Float?>(6.5f), route.snrTowards)
    }

    @Test
    fun defaultChannelUrlMatchesMeshtastic() {
        val state = MeshState(
            channels = mapOf(0 to Channel(0, ChannelRole.PRIMARY, Proto.build { bytes(2, byteArrayOf(1)) })),
            lora = decodeLoRa(Proto.build { bool(1, true); varint(8, 3); bool(9, true) }),
        )
        assertEquals("https://meshtastic.org/e/#CgMSAQESBggBQANIAQ", channelUrl(state))
    }

    @Test
    fun parsesAddresses() {
        assertEquals(RadioAddress("192.168.1.20"), RadioAddress.parse(" 192.168.1.20 "))
        assertEquals(RadioAddress("meshtastic.local", 4403), RadioAddress.parse("meshtastic.local"))
        assertEquals(RadioAddress("10.0.2.2", 4404), RadioAddress.parse("10.0.2.2:4404"))
        assertEquals(RadioAddress("fe80::1", 4403), RadioAddress.parse("[fe80::1]"))
        assertEquals(RadioAddress("radio"), RadioAddress.parse("http://radio/"))
        assertNull(RadioAddress.parse("not an address"))
        assertNull(RadioAddress.parse("host:99999"))
        assertEquals("10.0.2.2:4404", RadioAddress("10.0.2.2", 4404).toString())
    }
}
