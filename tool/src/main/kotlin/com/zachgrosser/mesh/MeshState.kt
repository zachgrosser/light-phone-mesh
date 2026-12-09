package com.zachgrosser.mesh

import kotlinx.serialization.Serializable

@Serializable
enum class Delivery { Received, Sending, Sent, Delivered, Failed }

@Serializable
data class Reaction(val from: Long, val emoji: String)

@Serializable
data class Message(
    val id: Long,
    val conversation: String,
    val from: Long,
    val to: Long,
    val channel: Int,
    val text: String,
    val timeMillis: Long,
    val delivery: Delivery,
    val error: String? = null,
    val hops: Int? = null,
    val snr: Float? = null,
    val viaMqtt: Boolean = false,
    val reactions: List<Reaction> = emptyList(),
) {
    val outgoing: Boolean get() = delivery != Delivery.Received
}

// "ch:0" for a channel by index, "dm:<node number>" for direct messages.
object Conversations {
    fun channel(index: Int) = "ch:$index"
    fun direct(num: Long) = "dm:$num"
    fun channelIndex(key: String): Int? = key.removePrefix("ch:").takeIf { key.startsWith("ch:") }?.toIntOrNull()
    fun directNode(key: String): Long? = key.removePrefix("dm:").takeIf { key.startsWith("dm:") }?.toLongOrNull()
}

data class NetworkInfo(val wifiEnabled: Boolean, val ssid: String, val ethernetEnabled: Boolean)

data class TraceResult(val requestId: Long, val startedMillis: Long, val route: Route? = null, val error: String? = null)

data class MeshState(
    val myNodeNum: Long? = null,
    val nodes: Map<Long, Node> = emptyMap(),
    val channels: Map<Int, Channel> = emptyMap(),
    val lora: LoRaSettings? = null,
    val deviceConfig: Proto? = null,
    val network: NetworkInfo? = null,
    val metadata: DeviceMetadata? = null,
    val rebootCount: Int = 0,
    val synced: Boolean = false,
    val passkey: ByteArray? = null,
    val adminReplies: Int = 0,
    val traces: Map<Long, TraceResult> = emptyMap(),
    val notice: String? = null,
) {
    val myNode: Node? get() = myNodeNum?.let { nodes[it] }
    val role: Int? get() = deviceConfig?.int(1)

    val activeChannels: List<Channel>
        get() = channels.values.filter { it.role != ChannelRole.DISABLED }.sortedBy { it.index }

    fun channelName(index: Int): String {
        val channel = channels[index]
        val name = channel?.name.orEmpty()
        return when {
            name.isNotBlank() -> name
            channel?.role == ChannelRole.PRIMARY || index == 0 ->
                lora?.let { if (it.usePreset) Presets.channelName(it.modemPreset) else "Custom" } ?: "Primary"
            else -> "Channel $index"
        }
    }

    fun nodeName(num: Long): String = nodes[num]?.longName ?: nodeId(num)
    fun shortName(num: Long): String = nodes[num]?.shortName ?: nodeId(num).takeLast(4)

    fun conversationName(key: String): String {
        Conversations.channelIndex(key)?.let { return channelName(it) }
        Conversations.directNode(key)?.let { return nodeName(it) }
        return key
    }
}

class Update(val state: MeshState, val messages: List<Message>, val incoming: Message? = null)

object Reducer {

    fun apply(state: MeshState, messages: List<Message>, event: FromRadio, nowMillis: Long): Update = when (event) {
        is FromRadio.MyInfo -> Update(state.copy(myNodeNum = event.myNodeNum, rebootCount = event.rebootCount), messages)
        is FromRadio.NodeInfo -> {
            val old = state.nodes[event.node.num]
            val node = event.node.copy(environment = old?.environment)
            Update(state.copy(nodes = state.nodes + (node.num to node)), messages)
        }
        is FromRadio.Config -> Update(applyConfig(state, event.config), messages)
        is FromRadio.ChannelInfo -> Update(state.copy(channels = state.channels + (event.channel.index to event.channel)), messages)
        is FromRadio.Metadata -> Update(state.copy(metadata = event.metadata), messages)
        is FromRadio.ConfigComplete -> Update(state.copy(synced = true), messages)
        is FromRadio.Notification -> Update(state.copy(notice = event.message.ifBlank { null }), messages)
        is FromRadio.Packet -> applyPacket(state, messages, event.packet, nowMillis)
        is FromRadio.Queue -> {
            // A full or refused queue means the radio dropped what we sent.
            if (event.result != 0 && event.packetId != 0L) {
                Update(state, failMessage(messages, event.packetId, "Radio busy, try again"))
            } else {
                Update(state, messages)
            }
        }
        FromRadio.Rebooted, FromRadio.Other -> Update(state, messages)
    }

    private fun applyConfig(state: MeshState, config: Proto): MeshState {
        config.message(ConfigPart.DEVICE)?.let { return state.copy(deviceConfig = it) }
        config.message(ConfigPart.LORA)?.let { return state.copy(lora = decodeLoRa(it)) }
        config.message(ConfigPart.NETWORK)?.let {
            return state.copy(network = NetworkInfo(it.bool(1), it.string(3), it.bool(6)))
        }
        return state
    }

    private fun applyPacket(state: MeshState, messages: List<Message>, packet: MeshPacket, nowMillis: Long): Update {
        var s = heard(state, packet, nowMillis)
        val data = packet.decoded ?: return Update(s, messages)
        val payload = runCatching { Proto.parse(data.payload) }.getOrNull()

        when (data.portnum) {
            Port.TEXT_MESSAGE -> return applyText(s, messages, packet, data, nowMillis)
            Port.POSITION -> payload?.let { p ->
                decodePosition(p)?.let { position -> s = s.updateNode(packet.from) { it.copy(position = position) } }
            }
            Port.NODEINFO -> payload?.let { p ->
                val user = decodeUser(p)
                if (user.id.isNotEmpty() || user.longName.isNotEmpty()) s = s.updateNode(packet.from) { it.copy(user = user) }
            }
            Port.TELEMETRY -> payload?.let { p ->
                p.message(2)?.let { m -> s = s.updateNode(packet.from) { it.copy(deviceMetrics = decodeDeviceMetrics(m)) } }
                p.message(3)?.let { m -> s = s.updateNode(packet.from) { it.copy(environment = decodeEnvironment(m)) } }
            }
            Port.ROUTING -> payload?.let { p -> return applyRouting(s, messages, packet, data, Routing.errorReason(p)) }
            Port.TRACEROUTE -> payload?.let { p ->
                val trace = s.traces[packet.from]
                if (trace != null && data.requestId == trace.requestId) {
                    s = s.copy(traces = s.traces + (packet.from to trace.copy(route = decodeRoute(p), error = null)))
                }
            }
            Port.ADMIN -> payload?.let { p -> if (packet.from == s.myNodeNum || packet.from == 0L) s = applyAdmin(s, p) }
        }
        return Update(s, messages)
    }

    private fun heard(state: MeshState, packet: MeshPacket, nowMillis: Long): MeshState {
        if (packet.from == 0L || packet.from == state.myNodeNum) return state
        return state.updateNode(packet.from) {
            it.copy(
                lastHeard = if (packet.rxTime > 0) packet.rxTime else nowMillis / 1000,
                snr = if (packet.rxSnr != 0f) packet.rxSnr else it.snr,
                hopsAway = packet.hopsAway ?: it.hopsAway,
                viaMqtt = packet.viaMqtt,
            )
        }
    }

    private fun applyText(state: MeshState, messages: List<Message>, packet: MeshPacket, data: DataPayload, nowMillis: Long): Update {
        val text = data.payload.decodeToString()
        if (state.nodes[packet.from]?.isIgnored == true) return Update(state, messages)

        if (data.emoji && data.replyId != 0L) {
            val updated = messages.map { m ->
                if (m.id == data.replyId && m.reactions.none { it.from == packet.from && it.emoji == text }) {
                    m.copy(reactions = m.reactions + Reaction(packet.from, text))
                } else {
                    m
                }
            }
            return Update(state, updated)
        }

        if (messages.any { it.id == packet.id && it.from == packet.from }) return Update(state, messages)
        val conversation = if (packet.to == BROADCAST) Conversations.channel(packet.channel) else Conversations.direct(packet.from)
        val message = Message(
            id = packet.id,
            conversation = conversation,
            from = packet.from,
            to = packet.to,
            channel = packet.channel,
            text = text,
            timeMillis = if (packet.rxTime > 0) packet.rxTime * 1000 else nowMillis,
            delivery = Delivery.Received,
            hops = packet.hopsAway,
            snr = packet.rxSnr.takeIf { it != 0f },
            viaMqtt = packet.viaMqtt,
        )
        return Update(state, messages + message, incoming = message)
    }

    private fun applyRouting(state: MeshState, messages: List<Message>, packet: MeshPacket, data: DataPayload, error: Int): Update {
        val requestId = data.requestId
        if (requestId == 0L) return Update(state, messages)

        var s = state
        s.traces.entries.firstOrNull { it.value.requestId == requestId }?.let { (num, trace) ->
            if (error != 0) s = s.copy(traces = s.traces + (num to trace.copy(error = Routing.describe(error))))
        }

        val updated = messages.map { m ->
            if (!m.outgoing || m.id != requestId) return@map m
            when {
                error != 0 -> m.copy(delivery = Delivery.Failed, error = Routing.describe(error))
                // Only the recipient's own ack means it arrived; others mean a relay heard it.
                m.to != BROADCAST && packet.from == m.to -> m.copy(delivery = Delivery.Delivered, error = null)
                m.delivery == Delivery.Delivered -> m
                else -> m.copy(delivery = Delivery.Sent, error = null)
            }
        }
        return Update(s, updated)
    }

    private fun applyAdmin(state: MeshState, admin: Proto): MeshState {
        var s = state.copy(adminReplies = state.adminReplies + 1)
        Admin.passkey(admin)?.let { s = s.copy(passkey = it) }
        admin.message(4)?.let { owner ->
            val num = s.myNodeNum
            if (num != null) s = s.updateNode(num) { it.copy(user = decodeUser(owner)) }
        }
        admin.message(13)?.let { s = s.copy(metadata = decodeMetadata(it)) }
        admin.message(6)?.let { s = applyConfig(s, it) }
        return s
    }

    private fun failMessage(messages: List<Message>, id: Long, reason: String) = messages.map { m ->
        if (m.outgoing && m.id == id) m.copy(delivery = Delivery.Failed, error = reason) else m
    }

    private fun MeshState.updateNode(num: Long, change: (Node) -> Node): MeshState {
        val node = change(nodes[num] ?: Node(num))
        return copy(nodes = nodes + (num to node))
    }
}

data class ConversationSummary(
    val key: String,
    val name: String,
    val last: Message?,
    val unread: Int,
)

fun conversations(state: MeshState, messages: List<Message>, lastRead: Map<String, Long>): List<ConversationSummary> {
    val byKey = messages.groupBy { it.conversation }
    fun summary(key: String): ConversationSummary {
        val list = byKey[key].orEmpty()
        val read = lastRead[key] ?: 0L
        return ConversationSummary(
            key = key,
            name = state.conversationName(key),
            last = list.maxByOrNull { it.timeMillis },
            unread = list.count { !it.outgoing && it.timeMillis > read },
        )
    }
    val channelKeys = state.activeChannels.map { Conversations.channel(it.index) }
        .ifEmpty { byKey.keys.filter { it.startsWith("ch:") }.sorted() }
    val channels = channelKeys.map(::summary)
    val directs = byKey.keys.filter { it.startsWith("dm:") }.map(::summary).sortedByDescending { it.last?.timeMillis ?: 0 }
    return channels + directs
}
