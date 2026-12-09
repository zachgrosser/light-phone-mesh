package com.zachgrosser.mesh

import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// A pretend radio on localhost that answers want_config the way firmware does.
class RadioLinkTest {

    @Test
    fun syncsWithARadio() {
        val server = ServerSocket(0)
        var received: Proto? = null
        val radio = thread {
            server.accept().use { socket ->
                val reader = Frames.Reader()
                val input = socket.getInputStream()
                var request: ByteArray? = null
                while (request == null) request = reader.push(input.read())
                received = Proto.parse(request)
                val nonce = received!!.uint(3)
                val out = socket.getOutputStream()
                listOf(
                    Proto.build { message(3) { varint(1, 0xABCD) } },
                    Proto.build { message(4) { varint(1, 0xABCD); message(2) { string(2, "Base"); string(3, "BASE") } } },
                    Proto.build { message(10) { int(1, 0); varint(3, 1); message(2) { bytes(2, byteArrayOf(1)) } } },
                    Proto.build { message(5) { message(6) { bool(1, true) } } },
                    Proto.build { varint(7, nonce) },
                ).forEach { out.write(Frames.encode(it.encode())) }
                out.flush()
            }
        }

        var state = MeshState()
        var complete = false
        RadioLink(RadioAddress("127.0.0.1", server.localPort)).use { link ->
            link.connect()
            link.send(ToRadio.wantConfig(1234))
            runCatching {
                link.readFrames { bytes ->
                    val event = FromRadio.decode(bytes)
                    state = Reducer.apply(state, emptyList(), event, 0).state
                    if (event is FromRadio.ConfigComplete) complete = event.id == 1234L
                }
            }
        }
        radio.join()
        server.close()

        assertEquals(1234L, received!!.uint(3))
        assertTrue(complete)
        assertEquals("Base", state.myNode!!.longName)
        assertEquals("LongFast", state.channelName(0))
    }
}
