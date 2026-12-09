package com.zachgrosser.mesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val ME = 0x100L
private const val ANN = 0x200L
private const val BOB = 0x300L
private const val NOW = 1_800_000_000_000L

class ReducerTest {

    private val base = MeshState(
        myNodeNum = ME,
        nodes = mapOf(
            ME to Node(ME, User(longName = "Me", shortName = "ME")),
            ANN to Node(ANN, User(longName = "Ann", shortName = "ANN")),
        ),
        channels = mapOf(
            0 to Channel(0, ChannelRole.PRIMARY, Proto.EMPTY),
            1 to Channel(1, ChannelRole.SECONDARY, Proto.build { string(3, "Friends") }),
            2 to Channel(2, ChannelRole.DISABLED, Proto.EMPTY),
        ),
        lora = decodeLoRa(Proto.build { bool(1, true); varint(2, 0) }),
    )

    private fun packet(from: Long, to: Long, port: Int, payload: ByteArray, channel: Int = 0, id: Long = 1,
                       requestId: Long = 0, replyId: Long = 0, emoji: Boolean = false) =
        FromRadio.Packet(
            MeshPacket(from = from, to = to, channel = channel, id = id, rxSnr = 5.5f, hopLimit = 2, hopStart = 3,
                decoded = DataPayload(port, payload, requestId = requestId, replyId = replyId, emoji = emoji)),
        )

    private fun apply(event: FromRadio, messages: List<Message> = emptyList(), state: MeshState = base) =
        Reducer.apply(state, messages, event, NOW)

    @Test
    fun channelTextGoesToItsChannel() {
        val u = apply(packet(ANN, BROADCAST, Port.TEXT_MESSAGE, "hello".encodeToByteArray(), channel = 1))
        val m = assertNotNull(u.incoming)
        assertEquals("ch:1", m.conversation)
        assertEquals("hello", m.text)
        assertEquals(1, m.hops)
        assertEquals(NOW / 1000, u.state.nodes[ANN]!!.lastHeard)
        assertEquals("Friends", u.state.conversationName(m.conversation))
    }

    @Test
    fun directTextGoesToTheSender() {
        val u = apply(packet(ANN, ME, Port.TEXT_MESSAGE, "psst".encodeToByteArray()))
        assertEquals("dm:$ANN", u.incoming!!.conversation)
        assertEquals("Ann", u.state.conversationName("dm:$ANN"))
    }

    @Test
    fun duplicatesAreDropped() {
        val first = apply(packet(ANN, BROADCAST, Port.TEXT_MESSAGE, "x".encodeToByteArray(), id = 9))
        val again = apply(packet(ANN, BROADCAST, Port.TEXT_MESSAGE, "x".encodeToByteArray(), id = 9), first.messages)
        assertEquals(1, again.messages.size)
        assertNull(again.incoming)
    }

    @Test
    fun ignoredNodesAreSilent() {
        val state = base.copy(nodes = base.nodes + (ANN to base.nodes[ANN]!!.copy(isIgnored = true)))
        val u = apply(packet(ANN, BROADCAST, Port.TEXT_MESSAGE, "spam".encodeToByteArray()), state = state)
        assertEquals(0, u.messages.size)
    }

    @Test
    fun reactionsAttachToTheirMessage() {
        val first = apply(packet(ANN, BROADCAST, Port.TEXT_MESSAGE, "lunch?".encodeToByteArray(), id = 5))
        val u = apply(packet(BOB, BROADCAST, Port.TEXT_MESSAGE, "👍".encodeToByteArray(), id = 6, replyId = 5, emoji = true), first.messages)
        assertEquals(1, u.messages.size)
        assertEquals(listOf(Reaction(BOB, "👍")), u.messages.single().reactions)
    }

    private fun sent(to: Long, id: Long = 77) =
        Message(id, if (to == BROADCAST) "ch:0" else "dm:$to", ME, to, 0, "hi", NOW, Delivery.Sending)

    private fun routing(from: Long, requestId: Long, error: Int) =
        packet(from, ME, Port.ROUTING, Proto.build { varint(3, error.toLong()) }.encode(), requestId = requestId)

    @Test
    fun directAckFromRecipientIsDelivered() {
        val relayed = apply(routing(BOB, 77, 0), listOf(sent(ANN)))
        assertEquals(Delivery.Sent, relayed.messages.single().delivery)
        val delivered = apply(routing(ANN, 77, 0), relayed.messages)
        assertEquals(Delivery.Delivered, delivered.messages.single().delivery)
    }

    @Test
    fun broadcastAckMeansSent() {
        assertEquals(Delivery.Sent, apply(routing(ME, 77, 0), listOf(sent(BROADCAST))).messages.single().delivery)
    }

    @Test
    fun routingErrorFails() {
        val m = apply(routing(ME, 77, 5), listOf(sent(ANN))).messages.single()
        assertEquals(Delivery.Failed, m.delivery)
        assertEquals("No answer", m.error)
    }

    @Test
    fun tracerouteReplyFillsTheRoute() {
        val state = base.copy(traces = mapOf(ANN to TraceResult(requestId = 42, startedMillis = NOW)))
        val reply = Proto.build { fixed32(1, BOB); bytes(2, byteArrayOf(24)); bytes(4, byteArrayOf(20, 16)) }
        val u = apply(packet(ANN, ME, Port.TRACEROUTE, reply.encode(), requestId = 42), state = state)
        val route = u.state.traces[ANN]!!.route!!
        assertEquals(listOf(BOB), route.towards)
        assertEquals(listOf<Float?>(6f), route.snrTowards)
        assertEquals(listOf<Float?>(5f, 4f), route.snrBack)
    }

    @Test
    fun telemetryAndPositionUpdateTheNode() {
        val telemetry = Proto.build { message(2) { varint(1, 77) }; }
        val withMetrics = apply(packet(ANN, BROADCAST, Port.TELEMETRY, telemetry.encode()))
        assertEquals(77, withMetrics.state.nodes[ANN]!!.deviceMetrics!!.batteryLevel)

        val position = Proto.build { fixed32(1, 515_000_000); fixed32(2, (-1_200_000).toLong()) }
        val moved = apply(packet(ANN, BROADCAST, Port.POSITION, position.encode()), state = withMetrics.state)
        assertEquals(51.5, moved.state.nodes[ANN]!!.position!!.latitude, 1e-6)
        assertEquals(-0.12, moved.state.nodes[ANN]!!.position!!.longitude, 1e-6)
    }

    @Test
    fun adminReplyCarriesPasskeyAndOwner() {
        val reply = Proto.build { message(4) { string(2, "Renamed"); string(3, "RN") }; bytes(101, byteArrayOf(1, 2, 3)) }
        val u = apply(packet(ME, ME, Port.ADMIN, reply.encode()))
        assertEquals("Renamed", u.state.myNode!!.longName)
        assertEquals(3, u.state.passkey!!.size)
        assertEquals(1, u.state.adminReplies)
    }

    @Test
    fun primaryChannelIsNamedAfterItsPreset() {
        assertEquals("LongFast", base.channelName(0))
        assertEquals(listOf(0, 1), base.activeChannels.map { it.index })
    }

    @Test
    fun conversationsListChannelsThenRecentDirects() {
        val messages = listOf(
            Message(1, "dm:$ANN", ANN, ME, 0, "a", 1_000, Delivery.Received),
            Message(2, "dm:$BOB", BOB, ME, 0, "b", 2_000, Delivery.Received),
            Message(3, "ch:0", ANN, BROADCAST, 0, "c", 3_000, Delivery.Received),
        )
        val list = conversations(base, messages, lastRead = mapOf("dm:$ANN" to 5_000))
        assertEquals(listOf("ch:0", "ch:1", "dm:$BOB", "dm:$ANN"), list.map { it.key })
        assertEquals(0, list.last().unread)
        assertEquals(1, list[2].unread)
    }
}
