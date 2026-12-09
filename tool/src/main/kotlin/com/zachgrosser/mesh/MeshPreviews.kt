package com.zachgrosser.mesh

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

// Light Phone III is 1080x1240, Light Flip is 480x640 (dp size is a rough guess).

@Preview(name = "Light Phone III", widthDp = 360, heightDp = 413, showBackground = true, backgroundColor = 0xFF000000)
@Preview(name = "Light Flip", widthDp = 274, heightDp = 366, showBackground = true, backgroundColor = 0xFF000000)
annotation class LightDevicePreviews

private const val NOW = 1_800_000_000_000L
private const val ME = 0x100L
private const val ANN = 0x200L
private const val RIDGE = 0x300L

private val SAMPLE = MeshState(
    myNodeNum = ME,
    synced = true,
    nodes = mapOf(
        ME to Node(ME, User(longName = "Base Camp", shortName = "BASE", hwModel = 43), position = Position(47.62, -122.35, 40, 0),
            deviceMetrics = DeviceMetrics(batteryLevel = 101)),
        ANN to Node(ANN, User(longName = "Ann's T-Echo", shortName = "ANN", hwModel = 7, hasPublicKey = true), position = Position(47.60, -122.33, null, 0),
            lastHeard = NOW / 1000 - 600, hopsAway = 1, isFavorite = true, deviceMetrics = DeviceMetrics(batteryLevel = 64, voltage = 3.9f)),
        RIDGE to Node(RIDGE, User(longName = "Ridge Relay", shortName = "RDGE", hwModel = 9, role = 2), lastHeard = NOW / 1000 - 30, hopsAway = 0, snr = 6.25f),
    ),
    channels = mapOf(
        0 to Channel(0, ChannelRole.PRIMARY, Proto.build { bytes(2, byteArrayOf(1)) }),
        1 to Channel(1, ChannelRole.SECONDARY, Proto.build { bytes(2, ByteArray(32)); string(3, "Friends") }),
    ),
    lora = decodeLoRa(Proto.build { bool(1, true); varint(7, 1); varint(8, 3); bool(9, true) }),
    traces = mapOf(RIDGE to TraceResult(1, NOW, Route(emptyList(), listOf(6.25f), emptyList(), listOf(5.5f)))),
)

private val MESSAGES = listOf(
    Message(1, "ch:0", RIDGE, BROADCAST, 0, "Anyone out on the ridge?", NOW - 600_000, Delivery.Received, hops = 0,
        reactions = listOf(Reaction(ANN, "👍"))),
    Message(2, "ch:0", ME, BROADCAST, 0, "Heading up now, see you at the top.", NOW - 300_000, Delivery.Sent),
    Message(3, "ch:0", ANN, BROADCAST, 0, "Coffee at base in 10.", NOW - 60_000, Delivery.Received, hops = 1),
    Message(4, "ch:0", ME, BROADCAST, 0, "Save me one", NOW - 30_000, Delivery.Failed, error = "No route"),
    Message(5, "dm:$ANN", ANN, ME, 0, "Are you on the trail?", NOW - 120_000, Delivery.Received),
)

@LightDevicePreviews
@Composable
private fun SetupPreview() = MeshTheme { SetupContent(error = null, onAddress = {}, onAbout = {}) }

@LightDevicePreviews
@Composable
private fun HomePreview() = MeshTheme {
    HomeContent(
        title = "BASE",
        status = null,
        conversations = conversations(SAMPLE, MESSAGES, mapOf("ch:0" to NOW - 100_000)),
        senderName = { SAMPLE.shortName(it) },
        onOpen = {}, onNodes = {}, onSettings = {},
    )
}

@LightDevicePreviews
@Composable
private fun HomeOfflinePreview() = MeshTheme {
    HomeContent(
        title = "Mesh",
        status = linkStatus(Link.Connecting(RadioAddress("192.168.1.20"), "Refused. Is the radio's Wi‑Fi on?")),
        conversations = conversations(MeshState(), MESSAGES, emptyMap()).map { it.copy(name = if (it.key == "ch:0") "LongFast" else "Ann's T-Echo") },
        senderName = { SAMPLE.shortName(it) },
        onOpen = {}, onNodes = {}, onSettings = {},
    )
}

@LightDevicePreviews
@Composable
private fun ConversationPreview() = MeshTheme {
    ConversationContent(
        title = "LongFast",
        messages = MESSAGES.filter { it.conversation == "ch:0" },
        isChannel = true,
        senderName = { SAMPLE.nodeName(it) },
        status = null,
        onBack = {}, onInfo = null, onWrite = {}, onRetry = {}, onDelete = {},
    )
}

@LightDevicePreviews
@Composable
private fun NodesPreview() = MeshTheme { NodesContent(SAMPLE, status = null, nowSeconds = NOW / 1000, onBack = {}, onOpen = {}) }

@LightDevicePreviews
@Composable
private fun NodePreview() = MeshTheme {
    NodeContent(
        node = SAMPLE.nodes.getValue(RIDGE), state = SAMPLE, nowSeconds = NOW / 1000, note = null,
        onBack = {}, onMessage = {}, onTraceroute = {}, onPosition = {}, onInfo = {}, onFavorite = {}, onIgnore = {}, onRemove = {},
    )
}

@LightDevicePreviews
@Composable
private fun ChannelsPreview() = MeshTheme { ChannelsContent(SAMPLE, onBack = {}, onOpen = {}, onShare = {}) }

@LightDevicePreviews
@Composable
private fun SharePreview() = MeshTheme { ShareContent(channelUrl(SAMPLE), onBack = {}) }

@LightDevicePreviews
@Composable
private fun RegionPreview() = MeshTheme {
    ChoiceContent("Region", "Choose where you are.", Regions.choices, current = 1, onBack = {}, onChoose = {})
}

@LightDevicePreviews
@Composable
private fun RadioPreview() = MeshTheme { RadioContent(SAMPLE, connected = true, note = null, onBack = {}, onRestart = {}, onClearNodes = {}) }

@LightDevicePreviews
@Composable
private fun AboutPreview() = MeshTheme { AboutContent(onBack = {}) }
