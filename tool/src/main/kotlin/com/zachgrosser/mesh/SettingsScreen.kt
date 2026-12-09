package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.asKotlinResult
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
private const val MAX_LONG_NAME_BYTES = 39
private const val MAX_SHORT_NAME_CHARS = 4

class SettingsScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {

    private var note by mutableStateOf<String?>(null)
    private var confirmForget by mutableStateOf(false)

    private fun changed(ok: Boolean, done: String) {
        note = if (ok) done else "Not connected to the radio."
    }

    private fun editName(current: String) {
        editText(title = "Your name", text = current, singleLine = true) { result ->
            val name = (result as? LightTextEditResult.Submitted)?.text?.trim() ?: return@editText
            when {
                name.isEmpty() -> Unit
                name.encodeToByteArray().size > MAX_LONG_NAME_BYTES -> note = "That name is too long."
                else -> changed(Mesh.setOwner(name, null), "Name changed.")
            }
        }
    }

    private fun editShortName(current: String) {
        editText(title = "Short name (up to 4 letters)", text = current, singleLine = true) { result ->
            val name = (result as? LightTextEditResult.Submitted)?.text?.trim() ?: return@editText
            when {
                name.isEmpty() -> Unit
                name.codePointCount(0, name.length) > MAX_SHORT_NAME_CHARS -> note = "Short names are up to 4 letters."
                else -> changed(Mesh.setOwner(null, name), "Short name changed.")
            }
        }
    }

    private fun choose(title: String, explanation: String?, choices: List<Choice>, current: Int?, apply: (Int) -> Boolean) {
        navigateTo({ ChoiceScreen(it, title, explanation, choices, current) }) { value ->
            if (value != current) changed(apply(value), "Saved. The radio is restarting, which takes a moment.")
        }
    }

    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        val settings by Mesh.settings.collectAsState()
        val link by Mesh.link.collectAsState()
        val scope = rememberCoroutineScope()
        val permissions = rememberPermissionRequestLauncher(NOTIFICATIONS)
        val connected = link is Link.Connected
        val me = state.myNode
        val lora = state.lora

        MeshTheme {
            TitledScreen(title = "Settings", onBack = { goBack() }) {
                val unit = 1f.gridUnitsAsDp()
                LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
                    (if (confirmForget) "Forget this radio and delete every message on this phone? Tap again." else note)?.let { Note(it) }

                    InfoRow("Radio address", settings.address ?: "None", onClick = {
                        confirmForget = false
                        askForAddress(settings.address) { note = it }
                    })
                    InfoRow("Status", linkStatus(link), onClick = { Mesh.reconnect() })

                    ListHeading("You")
                    InfoRow("Name", me?.longName ?: "–", dimmed = !connected, onClick = me?.takeIf { connected }?.let { { editName(it.longName) } })
                    InfoRow("Short name", me?.shortName ?: "–", dimmed = !connected, onClick = me?.takeIf { connected }?.let { { editShortName(it.shortName) } })

                    ListHeading("Radio")
                    InfoRow("Role", state.role?.let(Roles::name) ?: "–", dimmed = !connected, onClick = if (connected && state.deviceConfig != null) {
                        { choose("Role", "Most people want Client. The radio restarts after a change.", Roles.choices, state.role, Mesh::setRole) }
                    } else null)
                    InfoRow("Region", lora?.let { Regions.name(it.region) } ?: "–", dimmed = !connected, onClick = if (connected && lora != null) {
                        {
                            choose(
                                "Region",
                                "Choose where you are. Using another region's frequencies may be illegal. The radio restarts after a change.",
                                Regions.choices,
                                lora.region,
                                Mesh::setRegion,
                            )
                        }
                    } else null)
                    InfoRow("Modem preset", lora?.let { if (it.usePreset) Presets.name(it.modemPreset) else "Custom" } ?: "–", dimmed = !connected, onClick = if (connected && lora != null) {
                        {
                            choose(
                                "Modem preset",
                                "Everyone on a mesh needs the same preset. The radio restarts after a change.",
                                Presets.choices,
                                lora.modemPreset.takeIf { lora.usePreset },
                                Mesh::setPreset,
                            )
                        }
                    } else null)
                    InfoRow("Channels", state.activeChannels.size.takeIf { it > 0 }?.let { "$it" } ?: "–", onClick = { navigateTo({ ChannelsScreen(it) }) })
                    InfoRow("Radio details", me?.let { hardwareName(it.user?.hwModel ?: 0) ?: it.id } ?: "–", onClick = { navigateTo({ RadioScreen(it) }) })

                    ListHeading("This phone")
                    InfoRow("Notifications", notifyName(settings.notify), onClick = {
                        navigateTo({
                            ChoiceScreen(
                                it,
                                "Notifications",
                                "While Mesh is in the background and still connected.",
                                NotifyMode.entries.map { mode -> Choice(mode.ordinal, notifyName(mode)) },
                                settings.notify.ordinal,
                            )
                        }) { value ->
                            val mode = NotifyMode.entries[value]
                            Mesh.setNotify(mode)
                            if (mode != NotifyMode.Off) {
                                scope.launch {
                                    val granted = checkPermission(NOTIFICATIONS).asKotlinResult.getOrNull()?.permissionResult ==
                                        LightServiceMethod.GetPermission.Result.Granted
                                    if (!granted) permissions?.launch()
                                }
                            }
                        }
                    })
                    ListRow("Forget radio", detail = "Removes the address and all messages", onClick = {
                        if (confirmForget) {
                            confirmForget = false
                            Mesh.forget()
                            goBack()
                        } else {
                            confirmForget = true
                        }
                    })
                    ListRow("About", detail = "Mesh ${BuildConfig.VERSION_NAME}", onClick = { navigateTo({ AboutScreen(it) }) })
                    Spacer(Modifier.height(unit * 2f))
                }
            }
        }
    }
}

fun notifyName(mode: NotifyMode) = when (mode) {
    NotifyMode.Off -> "Off"
    NotifyMode.Direct -> "Direct messages"
    NotifyMode.All -> "All messages"
}

class ChoiceScreen(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val explanation: String?,
    private val choices: List<Choice>,
    private val current: Int?,
) : MeshScreen<Int>(sealedActivity) {
    @Composable
    override fun Content() {
        MeshTheme { ChoiceContent(title, explanation, choices, current, onBack = { goBack() }, onChoose = { goBack(it) }) }
    }
}

@Composable
internal fun ChoiceContent(
    title: String,
    explanation: String?,
    choices: List<Choice>,
    current: Int?,
    onBack: () -> Unit,
    onChoose: (Int) -> Unit,
) {
    val unit = 1f.gridUnitsAsDp()
    TitledScreen(title = title, onBack = onBack) {
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            explanation?.let { Note(it) }
            choices.forEach { c ->
                ListRow(
                    title = if (c.value == current) "${c.label} (current)" else c.label,
                    detail = c.detail,
                    onClick = { onChoose(c.value) },
                )
            }
            Spacer(Modifier.height(unit * 2f))
        }
    }
}
