package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

class NodesScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        val link by Mesh.link.collectAsState()
        MeshTheme {
            NodesContent(
                state = state,
                status = if (link is Link.Connected) null else linkStatus(link),
                nowSeconds = System.currentTimeMillis() / 1000,
                onBack = { goBack() },
                onOpen = { num -> navigateTo({ NodeScreen(it, num) }) },
            )
        }
    }
}

fun sortedNodes(state: MeshState): List<Node> {
    val me = state.myNodeNum
    return state.nodes.values.sortedWith(
        compareByDescending<Node> { it.num == me }
            .thenByDescending { it.isFavorite }
            .thenBy { it.isIgnored }
            .thenByDescending { it.lastHeard },
    )
}

fun nodeSummary(node: Node, state: MeshState, nowSeconds: Long): String {
    val me = state.myNode
    val distance = if (node.num != me?.num && node.position != null && me?.position != null) {
        Format.distance(distanceMeters(me.position, node.position))
    } else {
        null
    }
    return listOfNotNull(
        if (node.num == state.myNodeNum) "This radio" else Format.ago(node.lastHeard, nowSeconds),
        if (node.num == state.myNodeNum) null else Format.hops(node.hopsAway),
        if (node.viaMqtt) "via internet" else null,
        distance,
        node.deviceMetrics?.batteryLevel?.let { if (it > 100) "Plugged in" else "$it%" },
        if (node.isFavorite) "Favorite" else null,
        if (node.isIgnored) "Ignored" else null,
    ).joinToString(" · ")
}

@Composable
internal fun NodesContent(state: MeshState, status: String?, nowSeconds: Long, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    val nodes = sortedNodes(state)
    TitledScreen(title = if (nodes.isEmpty()) "Nodes" else "${nodes.size} nodes", onBack = onBack) {
        status?.let { Note(it, Modifier.padding(start = unit)) }
        if (nodes.isEmpty()) {
            Note("Radios on your mesh show up here.", Modifier.padding(start = unit))
            return@TitledScreen
        }
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            nodes.forEach { node ->
                ListRow(
                    title = "${node.longName} (${node.shortName})",
                    detail = nodeSummary(node, state, nowSeconds),
                    dimmed = node.isIgnored,
                    onClick = { onOpen(node.num) },
                )
            }
        }
    }
}

class NodeScreen(sealedActivity: SealedLightActivity, private val num: Long) : MeshScreen<Unit>(sealedActivity) {

    private var note by mutableStateOf<String?>(null)
    private var confirmRemove by mutableStateOf(false)

    private fun act(done: String?, action: () -> Boolean) {
        confirmRemove = false
        note = if (action()) done else "Not connected to the radio."
    }

    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        val node = state.nodes[num]
        MeshTheme {
            if (node == null) {
                MessageContent(title = nodeId(num), message = "This node isn't in the radio's list.", onBack = { goBack() })
                return@MeshTheme
            }
            NodeContent(
                node = node,
                state = state,
                nowSeconds = System.currentTimeMillis() / 1000,
                note = if (confirmRemove) "Remove ${node.longName} from the radio's list? Tap again." else note,
                onBack = { goBack() },
                onMessage = { navigateTo({ ConversationScreen(it, Conversations.direct(num)) }) },
                onTraceroute = { act(null) { Mesh.traceroute(num) } },
                onPosition = { act("Asked for its position. It shows here if it answers.") { Mesh.requestPosition(num) } },
                onInfo = { act("Sent your details and asked for theirs.") { Mesh.exchangeInfo(num) } },
                onFavorite = {
                    act(if (node.isFavorite) "Removed from favorites." else "Added to favorites.") { Mesh.setFavorite(num, !node.isFavorite) }
                },
                onIgnore = {
                    act(if (node.isIgnored) "No longer ignored." else "Ignored. Its messages won't show.") { Mesh.setIgnored(num, !node.isIgnored) }
                },
                onRemove = {
                    if (confirmRemove) {
                        confirmRemove = false
                        if (Mesh.removeNode(num)) goBack() else note = "Not connected to the radio."
                    } else {
                        confirmRemove = true
                    }
                },
            )
        }
    }
}

@Composable
internal fun NodeContent(
    node: Node,
    state: MeshState,
    nowSeconds: Long,
    note: String?,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onTraceroute: () -> Unit,
    onPosition: () -> Unit,
    onInfo: () -> Unit,
    onFavorite: () -> Unit,
    onIgnore: () -> Unit,
    onRemove: () -> Unit,
) {
    val unit = 1f.gridUnitsAsDp()
    val isMe = node.num == state.myNodeNum
    val me = state.myNode
    val user = node.user
    TitledScreen(title = node.shortName, onBack = onBack) {
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            LightText(text = node.longName, variant = LightTextVariant.Subheading, modifier = Modifier.padding(end = unit))
            LightText(text = nodeSummary(node, state, nowSeconds), variant = LightTextVariant.Detail, lighten = true, modifier = Modifier.padding(end = unit))
            note?.let { Spacer(Modifier.height(unit * 0.5f)); Note(it) }

            if (!isMe) {
                ListHeading("Actions")
                if (user?.isUnmessagable != true) ListRow("Message", onClick = onMessage)
                ListRow("Trace route", onClick = onTraceroute)
                state.traces[node.num]?.let { TraceView(it, node, state) }
                ListRow("Ask for position", onClick = onPosition)
                ListRow("Exchange details", onClick = onInfo)
                ListRow(if (node.isFavorite) "Remove from favorites" else "Add to favorites", onClick = onFavorite)
                ListRow(if (node.isIgnored) "Stop ignoring" else "Ignore", onClick = onIgnore)
                ListRow("Remove from list", onClick = onRemove)
            }

            ListHeading("Details")
            InfoRow("ID", node.id)
            user?.hwModel?.let(::hardwareName)?.let { InfoRow("Hardware", it) }
            user?.let { InfoRow("Role", Roles.name(it.role)) }
            if (!isMe) {
                InfoRow("Last heard", Format.ago(node.lastHeard, nowSeconds))
                val signal = listOfNotNull(
                    Format.hops(node.hopsAway),
                    node.snr?.takeIf { node.hopsAway == 0 }?.let { "SNR ${Format.snr(it)}" },
                    if (node.viaMqtt) "via internet" else null,
                ).joinToString(" · ")
                if (signal.isNotEmpty()) InfoRow("Signal", signal)
            }
            Format.battery(node.deviceMetrics)?.let { InfoRow("Battery", it) }
            node.deviceMetrics?.let { m ->
                val use = listOfNotNull(
                    m.channelUtilization?.let { "channel ${Format.percent(it)}" },
                    m.airUtilTx?.let { "sending ${Format.percent(it)}" },
                ).joinToString(" · ")
                if (use.isNotEmpty()) InfoRow("Airtime", use)
                m.uptimeSeconds?.let { InfoRow("Up for", Format.duration(it)) }
            }
            node.position?.let { p ->
                InfoRow("Position", Format.coordinates(p))
                p.altitude?.let { InfoRow("Altitude", "$it m") }
                if (!isMe && me?.position != null) InfoRow("Distance", Format.distance(distanceMeters(me.position, p)))
            }
            node.environment?.let { e ->
                e.temperature?.let { InfoRow("Temperature", "%.1f °C".format(it)) }
                e.humidity?.let { InfoRow("Humidity", "%.0f%%".format(it)) }
                e.pressure?.let { InfoRow("Pressure", "%.1f hPa".format(it)) }
            }
            if (!isMe && user != null) {
                InfoRow(
                    "Direct messages",
                    if (user.hasPublicKey && me?.user?.hasPublicKey == true) "End-to-end encrypted" else "Encrypted with the channel key",
                )
            }
            if (user?.isLicensed == true) InfoRow("Licensed", "Amateur radio, unencrypted")
            Spacer(Modifier.height(unit * 2f))
        }
    }
}

@Composable
private fun TraceView(trace: TraceResult, node: Node, state: MeshState) {
    val unit = 1f.gridUnitsAsDp()
    val text = when {
        trace.route != null -> {
            val r = trace.route
            fun path(hops: List<Long>, snrs: List<Float?>, from: String, to: String): String {
                val names = listOf(from) + hops.map { state.shortName(it) } + to
                return names.mapIndexed { i, name ->
                    val snr = if (i > 0) snrs.getOrNull(i - 1)?.let { " (${Format.snr(it)})" } ?: "" else ""
                    name + snr
                }.joinToString(" → ")
            }
            val mine = state.myNode?.shortName ?: "You"
            val there = path(r.towards, r.snrTowards, mine, node.shortName)
            val back = if (r.snrBack.isNotEmpty() || r.back.isNotEmpty()) path(r.back, r.snrBack, node.shortName, mine) else null
            listOfNotNull("There: $there", back?.let { "Back: $it" }).joinToString("\n")
        }
        trace.error != null -> "Trace route: ${trace.error}"
        else -> "Tracing the route. It can take a minute."
    }
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        modifier = Modifier.fillMaxWidth().padding(end = unit, bottom = unit * 0.5f),
    )
}
