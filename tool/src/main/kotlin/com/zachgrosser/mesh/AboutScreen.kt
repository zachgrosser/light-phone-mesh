package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

const val SOURCE_URL = "https://github.com/zachgrosser/light-phone-mesh"

class AboutScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        MeshTheme { AboutContent(onBack = { goBack() }) }
    }
}

@Composable
internal fun AboutContent(onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    TitledScreen(title = "About", onBack = onBack) {
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            Section(
                null,
                "Mesh lets your Light Phone send and read messages on a Meshtastic mesh: off-grid " +
                    "text messaging over LoRa radio, with no cell signal or internet needed.",
            )
            Section(
                "How it connects",
                "Mesh talks to your own Meshtastic radio over Wi‑Fi, using the radio's network API " +
                    "(port 4403). Light Phones don't let tools use Bluetooth or USB, so the radio " +
                    "needs Wi‑Fi turned on and to be on the same network as the phone. Many " +
                    "ESP32-based radios can do this; nRF52 radios such as the RAK4631 or T-Echo " +
                    "can't.\n\nMesh stays connected while it's open. Messages that arrive while it " +
                    "isn't connected may be missed.",
            )
            Section(
                "Privacy",
                "Mesh only talks to the radio at the address you enter. It has no ads, analytics " +
                    "or tracking, and sends nothing to the internet.\n\nMessages and the address are " +
                    "kept in Mesh's private storage on this phone. Forget radio in Settings deletes " +
                    "them.\n\nWhat you send goes out over the radio to everyone on the channel, or to " +
                    "the node you're writing to, encrypted with the channel's key or the node's " +
                    "key. Anyone with the key can read it, and the default channel's key is public.",
            )
            Section(
                "Meshtastic",
                "$NOT_AFFILIATED $TRADEMARK Mesh is an independent app that speaks the same " +
                    "open protocol as the official Meshtastic apps.",
            )
            Section(
                "Open source",
                "Mesh is free and open source under the MIT License: $SOURCE_URL\n\n" +
                    "To report a problem or suggest a change: $SOURCE_URL/issues\n\n" +
                    "Version ${BuildConfig.VERSION_NAME}",
            )
            Spacer(Modifier.height(unit * 2f))
        }
    }
}

@Composable
private fun Section(title: String?, body: String) {
    val unit = 1f.gridUnitsAsDp()
    title?.let {
        LightText(text = it, variant = LightTextVariant.Subheading, modifier = Modifier.padding(top = unit, bottom = unit * 0.25f))
    }
    LightText(text = body, variant = LightTextVariant.Paragraph, modifier = Modifier.padding(end = unit, bottom = unit * 0.5f))
}
