package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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

private enum class Pending { Restart, ClearNodes }

class RadioScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {

    private var pending by mutableStateOf<Pending?>(null)
    private var note by mutableStateOf<String?>(null)

    private fun confirm(action: Pending, run: () -> Boolean, done: String) {
        if (pending != action) {
            pending = action
            note = null
            return
        }
        pending = null
        note = if (run()) done else "Not connected to the radio."
    }

    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        val link by Mesh.link.collectAsState()
        MeshTheme {
            RadioContent(
                state = state,
                connected = link is Link.Connected,
                note = when (pending) {
                    Pending.Restart -> "Restart the radio? Tap again."
                    Pending.ClearNodes -> "Clear the radio's list of nodes? It fills up again as it hears them. Tap again."
                    null -> note
                },
                onBack = { goBack() },
                onRestart = { confirm(Pending.Restart, Mesh::reboot, "Restarting. Mesh reconnects when it's back.") },
                onClearNodes = { confirm(Pending.ClearNodes, Mesh::resetNodeList, "Node list cleared. The radio restarts.") },
            )
        }
    }
}

@Composable
internal fun RadioContent(
    state: MeshState,
    connected: Boolean,
    note: String?,
    onBack: () -> Unit,
    onRestart: () -> Unit,
    onClearNodes: () -> Unit,
) {
    val unit = 1f.gridUnitsAsDp()
    val me = state.myNode
    TitledScreen(title = "Radio", onBack = onBack) {
        if (me == null) {
            Note("Details show up once the radio is connected.", Modifier.padding(start = unit))
            return@TitledScreen
        }
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            LightText(text = me.longName, variant = LightTextVariant.Subheading, modifier = Modifier.padding(end = unit))
            note?.let { Spacer(Modifier.height(unit * 0.5f)); Note(it) }
            InfoRow("ID", me.id)
            (me.user?.hwModel ?: state.metadata?.hwModel)?.let(::hardwareName)?.let { InfoRow("Hardware", it) }
            state.metadata?.firmwareVersion?.takeIf { it.isNotBlank() }?.let { InfoRow("Firmware", it) }
            state.role?.let { InfoRow("Role", Roles.name(it)) }
            state.lora?.let { l ->
                InfoRow("Region", Regions.name(l.region))
                InfoRow("Modem preset", if (l.usePreset) Presets.name(l.modemPreset) else "Custom")
                InfoRow("Hop limit", "${l.hopLimit}")
                if (!l.txEnabled) InfoRow("Transmit", "Off")
            }
            state.network?.let { n ->
                InfoRow("Wi‑Fi", if (n.wifiEnabled) n.ssid.ifBlank { "On" } else "Off")
                if (n.ethernetEnabled) InfoRow("Ethernet", "On")
            }
            Format.battery(me.deviceMetrics)?.let { InfoRow("Battery", it) }
            me.deviceMetrics?.uptimeSeconds?.let { InfoRow("Up for", Format.duration(it)) }
            InfoRow("Nodes known", "${state.nodes.size}")
            if (state.rebootCount > 0) InfoRow("Restarts", "${state.rebootCount}")

            if (connected) {
                ListHeading("Actions")
                ListRow("Restart radio", onClick = onRestart)
                ListRow("Clear node list", onClick = onClearNodes)
            }
            Spacer(Modifier.height(unit * 2f))
        }
    }
}
