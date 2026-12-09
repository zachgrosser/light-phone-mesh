package com.zachgrosser.mesh

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

// Every Mesh screen starts the shared connection and tells it whether Mesh is on screen,
// so it only posts notifications while Mesh is in the background.
abstract class MeshScreen<R>(sealedActivity: SealedLightActivity) : SimpleLightScreen<R>(sealedActivity) {
    init {
        Mesh.init(lightContext.filesDir)
        val notifications = lightContext.notifications
        Mesh.notifier = { title, text -> if (notifications.canPostNotifications()) notifications.post(title, text) }
    }

    override fun willShow() {
        super.willShow()
        Mesh.foreground = true
    }

    override fun onAppPause() {
        super.onAppPause()
        Mesh.foreground = false
    }
}

@Composable
fun MeshTheme(content: @Composable () -> Unit) {
    val colors by LightThemeController.colors.collectAsState()
    LightTheme(colors = colors) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background),
        ) {
            content()
        }
    }
}

fun backButton(onClick: () -> Unit) = LightBarButton.LightIcon(
    icon = LightIcons.BACK,
    onClick = onClick,
    contentDescription = "Back",
)

@Composable
fun TitledScreen(
    title: String,
    onBack: (() -> Unit)?,
    rightButton: LightBarButton? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = onBack?.let { backButton(it) },
            center = LightTopBarCenter.Text(title),
            rightButton = rightButton,
            modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
        )
        content()
    }
}

@Composable
fun MessageContent(title: String, message: String, onBack: (() -> Unit)? = null) {
    TitledScreen(title, onBack) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 1f.gridUnitsAsDp()),
            contentAlignment = Alignment.Center,
        ) {
            LightText(text = message, variant = LightTextVariant.Copy, align = TextAlign.Center)
        }
    }
}

// Like LightOS's own Settings rows: a small label over the value.
@Composable
fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null, dimmed: Boolean = false) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.lightClickable(onClick = onClick) else Modifier)
            .padding(top = 0.5f.gridUnitsAsDp(), bottom = 0.5f.gridUnitsAsDp(), end = 1f.gridUnitsAsDp()),
    ) {
        LightText(text = label, variant = LightTextVariant.Detail, lighten = true)
        LightText(text = value, variant = LightTextVariant.Copy, lighten = dimmed)
    }
}

@Composable
fun ListRow(
    title: String,
    onClick: (() -> Unit)?,
    detail: String? = null,
    dimmed: Boolean = false,
) {
    val unit = 1f.gridUnitsAsDp()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.lightClickable(onClick = onClick) else Modifier)
            .padding(top = unit * 0.6f, bottom = unit * 0.6f, end = unit),
    ) {
        LightText(
            text = title,
            variant = LightTextVariant.Copy,
            lighten = dimmed,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        detail?.let {
            LightText(text = it, variant = LightTextVariant.Detail, lighten = true, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ListHeading(text: String) {
    val unit = 1f.gridUnitsAsDp()
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        lighten = true,
        modifier = Modifier.padding(top = unit, bottom = unit * 0.25f),
    )
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    LightText(
        text = text,
        variant = LightTextVariant.Paragraph,
        modifier = modifier.padding(end = 1f.gridUnitsAsDp(), bottom = 0.5f.gridUnitsAsDp()),
    )
}

fun linkStatus(link: Link): String = when (link) {
    Link.NoRadio -> "No radio"
    is Link.Connecting -> link.lastError?.let { "Can't reach the radio. $it. Trying again…" } ?: "Connecting to ${link.address}…"
    is Link.Syncing -> "Loading from the radio…"
    is Link.Connected -> "Connected"
}
