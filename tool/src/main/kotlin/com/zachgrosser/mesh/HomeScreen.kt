package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Column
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
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

const val NOT_AFFILIATED = "Mesh is not affiliated with or endorsed by Meshtastic LLC."
const val TRADEMARK = "Meshtastic® is a registered trademark of Meshtastic LLC."

// Asks for the radio's address with Light's keyboard, then connects.
fun SimpleLightScreen<*>.askForAddress(current: String?, onError: (String?) -> Unit) {
    editText(title = "Radio address", text = current.orEmpty(), singleLine = true, autoCapitalize = false, submitLabel = "CONNECT") { result ->
        val typed = (result as? LightTextEditResult.Submitted)?.text?.trim() ?: return@editText
        if (typed.isEmpty()) return@editText
        val address = RadioAddress.parse(typed)
        if (address == null) {
            onError("“$typed” doesn't look like an address. Try something like 192.168.1.20 or meshtastic.local.")
        } else {
            onError(null)
            Mesh.setAddress(address)
        }
    }
}

@InitialScreen
class HomeScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {

    private var error by mutableStateOf<String?>(null)

    @Composable
    override fun Content() {
        val loaded by Mesh.loaded.collectAsState()
        val settings by Mesh.settings.collectAsState()
        val link by Mesh.link.collectAsState()
        val state by Mesh.state.collectAsState()
        val messages by Mesh.messages.collectAsState()

        MeshTheme {
            when {
                !loaded -> Unit
                settings.address == null -> SetupContent(
                    error = error,
                    onAddress = { askForAddress(null) { error = it } },
                    onAbout = { navigateTo({ AboutScreen(it) }) },
                )
                else -> HomeContent(
                    title = state.myNode?.shortName ?: "Mesh",
                    status = if (link is Link.Connected) state.notice else linkStatus(link),
                    conversations = conversations(state, messages, settings.lastRead).map {
                        it.copy(name = Mesh.conversationName(it.key))
                    },
                    senderName = { state.shortName(it) },
                    onOpen = { key -> navigateTo({ ConversationScreen(it, key) }) },
                    onNodes = { navigateTo({ NodesScreen(it) }) },
                    onSettings = { navigateTo({ SettingsScreen(it) }) },
                )
            }
        }
    }
}

@Composable
internal fun SetupContent(error: String?, onAddress: () -> Unit, onAbout: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit * 2f, top = unit * 2f)) {
        LightText(text = "Mesh", variant = LightTextVariant.Subtitle)
        Spacer(Modifier.height(unit))
        Note(
            "Mesh talks to a Meshtastic radio over Wi‑Fi. Light Phones can't use Bluetooth or USB " +
                "radios, so the radio needs Wi‑Fi turned on (in the Meshtastic app, under " +
                "Network) and to be on the same network as this phone.",
        )
        Spacer(Modifier.height(unit))
        LightTextField(
            label = "Radio address",
            value = "",
            placeholder = "Tap to enter",
            onClick = onAddress,
            modifier = Modifier.padding(end = unit * 2f),
        )
        error?.let {
            Spacer(Modifier.height(unit * 0.5f))
            Note(it)
        }
        Spacer(Modifier.height(unit * 1.5f))
        LightText(
            text = "Something like 192.168.1.20. It's on the radio's screen, or in your router's list of devices.",
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(end = unit * 2f),
        )
        Spacer(Modifier.height(unit * 1.5f))
        LightText(
            text = NOT_AFFILIATED,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(end = unit * 2f),
        )
        LightText(
            text = "About Mesh",
            variant = LightTextVariant.Detail,
            underline = true,
            modifier = Modifier
                .lightClickable(onClick = onAbout)
                .padding(top = unit * 0.5f, bottom = unit * 2f),
        )
    }
}

@Composable
internal fun HomeContent(
    title: String,
    status: String?,
    conversations: List<ConversationSummary>,
    senderName: (Long) -> String,
    onOpen: (String) -> Unit,
    onNodes: () -> Unit,
    onSettings: () -> Unit,
) {
    val unit = 1f.gridUnitsAsDp()
    val now = System.currentTimeMillis()
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(icon = LightIcons.CONTACTS, onClick = onNodes, contentDescription = "Nodes"),
            center = LightTopBarCenter.Text(title),
            rightButton = LightBarButton.LightIcon(icon = LightIcons.SETTINGS, onClick = onSettings, contentDescription = "Settings"),
            modifier = Modifier.padding(bottom = unit * 0.5f),
        )
        status?.let {
            LightText(
                text = it,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(start = unit, end = unit, bottom = unit * 0.5f),
            )
        }
        if (conversations.isEmpty()) {
            Note("Channels and messages show up here once the radio is connected.", Modifier.padding(start = unit))
            return@Column
        }
        LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(start = unit)) {
            conversations.forEach { c ->
                val last = c.last
                val preview = last?.let {
                    val who = if (it.outgoing) "You" else if (c.key.startsWith("ch:")) senderName(it.from) else null
                    listOfNotNull(who, it.text).joinToString(": ")
                }
                val detail = listOfNotNull(
                    if (c.unread > 0) "${c.unread} new" else null,
                    last?.let { Format.clock(it.timeMillis, now) },
                    preview,
                ).joinToString(" · ").ifEmpty { if (c.key.startsWith("ch:")) "Channel" else null }
                ListRow(title = c.name, detail = detail, onClick = { onOpen(c.key) })
            }
        }
    }
}
