package com.zachgrosser.mesh

import java.io.ByteArrayOutputStream

// Meshtastic's client API, from meshtastic/protobufs: ToRadio and FromRadio messages, sent over
// TCP (port 4403) in the same frames as the serial API.

object Port {
    const val TEXT_MESSAGE = 1
    const val POSITION = 3
    const val NODEINFO = 4
    const val ROUTING = 5
    const val ADMIN = 6
    const val TELEMETRY = 67
    const val TRACEROUTE = 70
}

const val BROADCAST: Long = 0xFFFFFFFFL
const val DEFAULT_PORT = 4403

// Most firmware rejects longer text payloads.
const val MAX_TEXT_BYTES = 200

object Frames {
    private const val START1 = 0x94
    private const val START2 = 0xC3
    const val MAX_PAYLOAD = 512

    // The serial API's wake-up bytes. TCP doesn't need them; the Python client sends them anyway.
    val WAKE = ByteArray(32) { START2.toByte() }

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size <= MAX_PAYLOAD) { "packet too large" }
        return ByteArrayOutputStream().apply {
            write(START1)
            write(START2)
            write(payload.size shr 8)
            write(payload.size and 0xFF)
            write(payload)
        }.toByteArray()
    }

    // Splits a byte stream into payloads, skipping anything between frames (debug text, noise).
    class Reader {
        private var state = 0
        private var length = 0
        private var buffer = ByteArray(0)
        private var filled = 0

        fun push(byte: Int): ByteArray? {
            val b = byte and 0xFF
            when (state) {
                0 -> if (b == START1) state = 1
                1 -> state = if (b == START2) 2 else if (b == START1) 1 else 0
                2 -> { length = b shl 8; state = 3 }
                3 -> {
                    length = length or b
                    if (length > MAX_PAYLOAD) {
                        state = 0
                    } else if (length == 0) {
                        state = 0
                        return ByteArray(0)
                    } else {
                        buffer = ByteArray(length)
                        filled = 0
                        state = 4
                    }
                }
                4 -> {
                    buffer[filled++] = b.toByte()
                    if (filled == length) {
                        state = 0
                        return buffer
                    }
                }
            }
            return null
        }
    }
}

data class DataPayload(
    val portnum: Int,
    val payload: ByteArray,
    val wantResponse: Boolean = false,
    val requestId: Long = 0,
    val replyId: Long = 0,
    val emoji: Boolean = false,
)

data class MeshPacket(
    val from: Long,
    val to: Long,
    val channel: Int,
    val id: Long,
    val rxTime: Long = 0,
    val rxSnr: Float = 0f,
    val rxRssi: Int? = null,
    val hopLimit: Int = 0,
    val hopStart: Int = 0,
    val viaMqtt: Boolean = false,
    val pkiEncrypted: Boolean = false,
    val decoded: DataPayload? = null,
) {
    val hopsAway: Int? get() = if (hopStart > 0 && hopStart >= hopLimit) hopStart - hopLimit else null
}

sealed interface FromRadio {
    data class Packet(val packet: MeshPacket) : FromRadio
    data class MyInfo(val myNodeNum: Long, val rebootCount: Int) : FromRadio
    data class NodeInfo(val node: Node) : FromRadio
    data class Config(val config: Proto) : FromRadio
    data class ChannelInfo(val channel: Channel) : FromRadio
    data class ConfigComplete(val id: Long) : FromRadio
    data object Rebooted : FromRadio
    data class Queue(val free: Int, val maxLength: Int, val packetId: Long, val result: Int) : FromRadio
    data class Metadata(val metadata: DeviceMetadata) : FromRadio
    data class Notification(val message: String) : FromRadio
    data object Other : FromRadio

    companion object {
        fun decode(bytes: ByteArray): FromRadio {
            val p = Proto.parse(bytes)
            p.message(2)?.let { return Packet(decodePacket(it)) }
            p.message(3)?.let { return MyInfo(it.uint(1), it.int(8)) }
            p.message(4)?.let { return NodeInfo(decodeNodeInfo(it)) }
            p.message(5)?.let { return Config(it) }
            if (p.has(7)) return ConfigComplete(p.uint(7))
            if (p.has(8)) return Rebooted
            p.message(10)?.let { return ChannelInfo(decodeChannel(it)) }
            p.message(11)?.let { return Queue(it.int(2), it.int(3), it.uint(4), it.int(1)) }
            p.message(13)?.let { return Metadata(decodeMetadata(it)) }
            p.message(16)?.let { return Notification(it.string(4)) }
            return Other
        }
    }
}

object ToRadio {
    fun wantConfig(nonce: Long): ByteArray = Proto.build { varint(3, nonce) }.encode()
    fun heartbeat(nonce: Long): ByteArray = Proto.build { message(7) { varint(1, nonce) } }.encode()
    fun disconnect(): ByteArray = Proto.build { bool(4, true) }.encode()

    fun packet(
        to: Long,
        channel: Int,
        id: Long,
        portnum: Int,
        payload: ByteArray,
        wantAck: Boolean,
        wantResponse: Boolean = false,
        replyId: Long = 0,
        emoji: Boolean = false,
    ): ByteArray = Proto.build {
        message(1) {
            fixed32(2, to)
            if (channel != 0) varint(3, channel.toLong())
            message(4) {
                varint(1, portnum.toLong())
                bytes(2, payload)
                if (wantResponse) bool(3, true)
                if (replyId != 0L) fixed32(7, replyId)
                if (emoji) fixed32(8, 1)
            }
            fixed32(6, id)
            if (wantAck) bool(10, true)
        }
    }.encode()
}

fun decodePacket(p: Proto): MeshPacket = MeshPacket(
    from = p.uint(1),
    to = p.uint(2),
    channel = p.int(3),
    id = p.uint(6),
    rxTime = p.uint(7),
    rxSnr = p.float(8),
    rxRssi = if (p.has(12)) p.int(12) else null,
    hopLimit = p.int(9),
    hopStart = p.int(15),
    viaMqtt = p.bool(14),
    pkiEncrypted = p.bool(17),
    decoded = p.message(4)?.let { d ->
        DataPayload(
            portnum = d.int(1),
            payload = d.bytes(2),
            wantResponse = d.bool(3),
            requestId = d.uint(6),
            replyId = d.uint(7),
            emoji = d.uint(8) != 0L,
        )
    },
)

data class User(
    val id: String = "",
    val longName: String = "",
    val shortName: String = "",
    val hwModel: Int = 0,
    val role: Int = 0,
    val isLicensed: Boolean = false,
    val isUnmessagable: Boolean = false,
    val hasPublicKey: Boolean = false,
    val raw: Proto = Proto.EMPTY,
)

fun decodeUser(p: Proto) = User(
    id = p.string(1),
    longName = p.string(2),
    shortName = p.string(3),
    hwModel = p.int(5),
    role = p.int(7),
    isLicensed = p.bool(6),
    isUnmessagable = p.bool(9),
    hasPublicKey = p.bytes(8).isNotEmpty(),
    raw = p,
)

data class Position(val latitude: Double, val longitude: Double, val altitude: Int?, val time: Long)

fun decodePosition(p: Proto): Position? {
    if (!p.has(1) || !p.has(2)) return null
    val lat = p.int(1) * 1e-7
    val lon = p.int(2) * 1e-7
    // 0,0 is what radios without a fix send.
    if (lat == 0.0 && lon == 0.0) return null
    return Position(lat, lon, if (p.has(3)) p.int(3) else null, p.uint(4).takeIf { it != 0L } ?: p.uint(7))
}

data class DeviceMetrics(
    val batteryLevel: Int? = null,
    val voltage: Float? = null,
    val channelUtilization: Float? = null,
    val airUtilTx: Float? = null,
    val uptimeSeconds: Long? = null,
)

fun decodeDeviceMetrics(p: Proto) = DeviceMetrics(
    batteryLevel = if (p.has(1)) p.int(1) else null,
    voltage = if (p.has(2)) p.float(2) else null,
    channelUtilization = if (p.has(3)) p.float(3) else null,
    airUtilTx = if (p.has(4)) p.float(4) else null,
    uptimeSeconds = if (p.has(5)) p.uint(5) else null,
)

data class Environment(val temperature: Float? = null, val humidity: Float? = null, val pressure: Float? = null)

fun decodeEnvironment(p: Proto) = Environment(
    temperature = if (p.has(1)) p.float(1) else null,
    humidity = if (p.has(2)) p.float(2) else null,
    pressure = if (p.has(3)) p.float(3) else null,
)

data class Node(
    val num: Long,
    val user: User? = null,
    val position: Position? = null,
    val snr: Float? = null,
    val lastHeard: Long = 0,
    val deviceMetrics: DeviceMetrics? = null,
    val environment: Environment? = null,
    val channel: Int = 0,
    val viaMqtt: Boolean = false,
    val hopsAway: Int? = null,
    val isFavorite: Boolean = false,
    val isIgnored: Boolean = false,
) {
    val id: String get() = nodeId(num)
    val longName: String get() = user?.longName?.takeIf { it.isNotBlank() } ?: "Meshtastic ${id.takeLast(4)}"
    val shortName: String get() = user?.shortName?.takeIf { it.isNotBlank() } ?: id.takeLast(4)
}

fun nodeId(num: Long): String = "!%08x".format(num and 0xFFFFFFFFL)

fun decodeNodeInfo(p: Proto) = Node(
    num = p.uint(1),
    user = p.message(2)?.let(::decodeUser),
    position = p.message(3)?.let(::decodePosition),
    snr = if (p.has(4)) p.float(4) else null,
    lastHeard = p.uint(5),
    deviceMetrics = p.message(6)?.let(::decodeDeviceMetrics),
    channel = p.int(7),
    viaMqtt = p.bool(8),
    hopsAway = if (p.has(9)) p.int(9) else null,
    isFavorite = p.bool(10),
    isIgnored = p.bool(11),
)

object ChannelRole {
    const val DISABLED = 0
    const val PRIMARY = 1
    const val SECONDARY = 2
}

data class Channel(val index: Int, val role: Int, val settings: Proto) {
    val name: String get() = settings.string(3)
    val psk: ByteArray get() = settings.bytes(2)
    val uplink: Boolean get() = settings.bool(5)
    val downlink: Boolean get() = settings.bool(6)
    val positionPrecision: Int get() = settings.message(7)?.int(1) ?: 0
}

fun decodeChannel(p: Proto) = Channel(index = p.int(1), role = p.int(3), settings = p.message(2) ?: Proto.EMPTY)

data class DeviceMetadata(
    val firmwareVersion: String,
    val hasWifi: Boolean,
    val hasBluetooth: Boolean,
    val hasEthernet: Boolean,
    val role: Int,
    val hwModel: Int,
    val canShutdown: Boolean,
)

fun decodeMetadata(p: Proto) = DeviceMetadata(
    firmwareVersion = p.string(1),
    hasWifi = p.bool(4),
    hasBluetooth = p.bool(5),
    hasEthernet = p.bool(6),
    role = p.int(7),
    hwModel = p.int(9),
    canShutdown = p.bool(3),
)

data class Route(val towards: List<Long>, val snrTowards: List<Float?>, val back: List<Long>, val snrBack: List<Float?>)

// SNRs come as quarter-dB; -128 means unknown.
fun decodeRoute(p: Proto): Route {
    fun snrs(n: Int) = p.varints(n).map { v -> v.toInt().takeIf { it != -128 }?.let { it / 4f } }
    return Route(p.fixed32s(1), snrs(2), p.fixed32s(3), snrs(4))
}

object Routing {
    fun errorReason(p: Proto): Int = p.int(3)

    fun describe(error: Int): String = when (error) {
        1 -> "No route"
        2 -> "Refused"
        3 -> "Timed out"
        4 -> "No interface"
        5 -> "No answer"
        6 -> "Channel not found"
        7 -> "Too long"
        8 -> "No response"
        9 -> "Duty cycle limit, try later"
        32 -> "Bad request"
        33 -> "Not authorized"
        34, 39 -> "Encryption failed"
        35 -> "Unknown key"
        36 -> "Session expired"
        37 -> "Admin key not allowed"
        38 -> "Rate limited, try later"
        else -> "Error $error"
    }
}

// Admin messages to our own radio. Set_ messages carry the session passkey from a recent reply.
object Admin {
    fun getMetadata(): Proto = Proto.build { bool(12, true) }
    fun getOwner(): Proto = Proto.build { bool(3, true) }

    private fun withPasskey(passkey: ByteArray?, block: ProtoWriter.() -> Unit) = Proto.build {
        block()
        if (passkey != null && passkey.isNotEmpty()) bytes(101, passkey)
    }

    fun setOwner(user: Proto, passkey: ByteArray?) = withPasskey(passkey) { message(32, user) }
    fun setConfig(config: Proto, passkey: ByteArray?) = withPasskey(passkey) { message(34, config) }
    fun setFavorite(num: Long, favorite: Boolean, passkey: ByteArray?) =
        withPasskey(passkey) { varint(if (favorite) 39 else 40, num) }
    fun setIgnored(num: Long, ignored: Boolean, passkey: ByteArray?) =
        withPasskey(passkey) { varint(if (ignored) 47 else 48, num) }
    fun removeNode(num: Long, passkey: ByteArray?) = withPasskey(passkey) { varint(38, num) }
    fun reboot(seconds: Int, passkey: ByteArray?) = withPasskey(passkey) { int(97, seconds) }
    fun resetNodeDb(passkey: ByteArray?) = withPasskey(passkey) { bool(100, true) }

    fun passkey(reply: Proto): ByteArray? = reply.bytes(101).takeIf { it.isNotEmpty() }
}

// Config is a oneof; each part is a separate message.
object ConfigPart {
    const val DEVICE = 1
    const val POSITION = 2
    const val NETWORK = 4
    const val LORA = 6
}
