package com.zachgrosser.mesh

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.util.Base64

class ChannelsScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        MeshTheme {
            ChannelsContent(
                state = state,
                onBack = { goBack() },
                onOpen = { index -> navigateTo({ ConversationScreen(it, Conversations.channel(index)) }) },
                onShare = { navigateTo({ ShareScreen(it) }) },
            )
        }
    }
}

fun keyDescription(psk: ByteArray): String = when {
    psk.isEmpty() || (psk.size == 1 && psk[0].toInt() == 0) -> "Not encrypted"
    psk.size == 1 && psk[0].toInt() == 1 -> "Default key (public)"
    psk.size == 1 -> "Default key variant ${psk[0]} (public)"
    psk.size == 16 -> "Private key, AES-128"
    psk.size == 32 -> "Private key, AES-256"
    else -> "Key of ${psk.size} bytes"
}

@Composable
internal fun ChannelsContent(state: MeshState, onBack: () -> Unit, onOpen: (Int) -> Unit, onShare: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    val channels = state.activeChannels
    TitledScreen(title = "Channels", onBack = onBack) {
        if (channels.isEmpty()) {
            Note("Channels show up once the radio is connected.", Modifier.padding(start = unit))
            return@TitledScreen
        }
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            channels.forEach { c ->
                val detail = listOfNotNull(
                    if (c.role == ChannelRole.PRIMARY) "Primary" else "Channel ${c.index}",
                    keyDescription(c.psk),
                    if (c.positionPrecision > 0) "shares position" else null,
                    if (c.uplink || c.downlink) "internet bridge on" else null,
                ).joinToString(" · ")
                ListRow(title = state.channelName(c.index), detail = detail, onClick = { onOpen(c.index) })
            }
            ListHeading("Share")
            ListRow("Show QR code", detail = "For someone to join with the Meshtastic app", onClick = onShare)
            Spacer(Modifier.height(unit * 2f))
        }
    }
}

// The same link the Meshtastic apps share: a ChannelSet, base64url-encoded after the #.
fun channelUrl(state: MeshState): String? {
    val channels = state.activeChannels
    if (channels.isEmpty()) return null
    val set = Proto.build {
        channels.forEach { message(1, it.settings) }
        state.lora?.let { message(2, it.raw) }
    }
    return "https://meshtastic.org/e/#" + Base64.getUrlEncoder().withoutPadding().encodeToString(set.encode())
}

class ShareScreen(sealedActivity: SealedLightActivity) : MeshScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        MeshTheme { ShareContent(url = channelUrl(state), onBack = { goBack() }) }
    }
}

@Composable
internal fun ShareContent(url: String?, onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    TitledScreen(title = "Share channels", onBack = onBack) {
        if (url == null) {
            Note("Channels show up once the radio is connected.", Modifier.padding(start = unit))
            return@TitledScreen
        }
        val matrix = remember(url) {
            runCatching {
                QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
            }.getOrNull()
        }
        LightScrollView(modifier = Modifier.fillMaxSize().padding(start = unit)) {
            Note("Scan with the Meshtastic app to join. Anyone with this code can read and send messages on these channels.")
            matrix?.let { QrCode(it) }
            Spacer(Modifier.height(unit))
            LightText(text = url, variant = LightTextVariant.Detail, lighten = true, modifier = Modifier.padding(end = unit))
            Spacer(Modifier.height(unit * 2f))
        }
    }
}

// Always dark on white: many scanners can't read a light-on-dark code.
@Composable
private fun QrCode(matrix: BitMatrix) {
    BoxWithConstraints(modifier = Modifier.padding(end = 1f.gridUnitsAsDp())) {
        val side = maxWidth.coerceAtMost(18f.gridUnitsAsDp())
        Box(modifier = Modifier.size(side).background(Color.White)) {
            Canvas(modifier = Modifier.size(side)) {
                val cell = size.width / matrix.width
                for (y in 0 until matrix.height) {
                    for (x in 0 until matrix.width) {
                        if (matrix[x, y]) {
                            drawRect(Color.Black, topLeft = Offset(x * cell, y * cell), size = Size(cell + 0.5f, cell + 0.5f))
                        }
                    }
                }
            }
        }
    }
}
