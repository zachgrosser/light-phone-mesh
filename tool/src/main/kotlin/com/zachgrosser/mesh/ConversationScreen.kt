package com.zachgrosser.mesh

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

// Only the latest messages are drawn; older ones stay saved.
private const val SHOWN_MESSAGES = 150

class ConversationScreen(sealedActivity: SealedLightActivity, private val key: String) : MeshScreen<Unit>(sealedActivity) {

    private var note by mutableStateOf<String?>(null)
    private var confirmDelete by mutableStateOf(false)
    private var draft = ""

    private fun write(name: String) {
        editText(title = "To $name", text = draft, submitIcon = LightIcons.SEND) { result ->
            val text = (result as? LightTextEditResult.Submitted)?.text ?: return@editText
            when (val sent = Mesh.sendText(key, text)) {
                SendResult.Sent -> { draft = ""; note = null }
                is SendResult.Refused -> { draft = text; note = sent.reason }
            }
        }
    }

    override fun willShow() {
        super.willShow()
        Mesh.markRead(key)
    }

    @Composable
    override fun Content() {
        val state by Mesh.state.collectAsState()
        val all by Mesh.messages.collectAsState()
        val link by Mesh.link.collectAsState()
        val messages = all.filter { it.conversation == key }
        val name = Mesh.conversationName(key)
        val node = Conversations.directNode(key)

        LaunchedEffect(messages.size) { Mesh.markRead(key) }

        MeshTheme {
            ConversationContent(
                title = name,
                messages = messages,
                isChannel = node == null,
                senderName = { state.nodeName(it) },
                status = note ?: when {
                    confirmDelete -> "Delete all ${messages.size} messages here? Tap the bin again."
                    link !is Link.Connected -> linkStatus(link)
                    else -> null
                },
                onBack = { goBack() },
                onInfo = node?.let { num -> { navigateTo({ NodeScreen(it, num) }) } },
                onWrite = { confirmDelete = false; write(name) },
                onRetry = { Mesh.resend(it) },
                onDelete = {
                    if (confirmDelete) {
                        Mesh.deleteConversation(key)
                        confirmDelete = false
                        if (node != null) goBack()
                    } else if (messages.isNotEmpty()) {
                        confirmDelete = true
                    }
                },
            )
        }
    }
}

@Composable
internal fun ConversationContent(
    title: String,
    messages: List<Message>,
    isChannel: Boolean,
    senderName: (Long) -> String,
    status: String?,
    onBack: () -> Unit,
    onInfo: (() -> Unit)?,
    onWrite: () -> Unit,
    onRetry: (Message) -> Unit,
    onDelete: () -> Unit,
) {
    val unit = 1f.gridUnitsAsDp()
    val scroll = rememberScrollState()
    val now = System.currentTimeMillis()
    val shown = messages.takeLast(SHOWN_MESSAGES)

    LaunchedEffect(shown.size, shown.lastOrNull()?.delivery, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = backButton(onBack),
            center = LightTopBarCenter.Text(title),
            rightButton = onInfo?.let { LightBarButton.LightIcon(icon = LightIcons.CONTACTS, onClick = it, contentDescription = "Node") },
        )
        if (shown.isEmpty()) {
            Note(
                if (isChannel) "No messages yet. Everyone on this channel will see what you write." else "No messages yet.",
                Modifier.padding(start = unit, top = unit).weight(1f),
            )
        } else {
            LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(start = unit), scrollState = scroll) {
                if (messages.size > shown.size) {
                    LightText(
                        text = "Earlier messages are saved but not shown.",
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(bottom = unit * 0.5f),
                    )
                }
                shown.forEach { m -> MessageView(m, isChannel, senderName, now, onRetry) }
            }
        }
        status?.let {
            LightText(
                text = it,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(horizontal = unit, vertical = unit * 0.25f),
            )
        }
        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(icon = LightIcons.TRASH, onClick = onDelete, contentDescription = "Delete messages"),
                LightBarButton.LightIcon(icon = LightIcons.COMPOSE_MESSAGE, onClick = onWrite, contentDescription = "Write"),
            ),
        )
    }
}

@Composable
private fun MessageView(m: Message, isChannel: Boolean, senderName: (Long) -> String, now: Long, onRetry: (Message) -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    val align = if (m.outgoing) TextAlign.End else TextAlign.Start
    val header = listOfNotNull(
        if (m.outgoing) "You" else if (isChannel) senderName(m.from) else null,
        Format.clock(m.timeMillis, now),
        if (m.outgoing) deliveryText(m) else Format.hops(m.hops)?.takeIf { m.hops != 0 },
        if (m.viaMqtt) "via internet" else null,
    ).joinToString(" · ")
    val retry = m.outgoing && m.delivery == Delivery.Failed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (retry) Modifier.lightClickable { onRetry(m) } else Modifier)
            .padding(end = unit, top = unit * 0.4f, bottom = unit * 0.4f),
        horizontalAlignment = if (m.outgoing) Alignment.End else Alignment.Start,
    ) {
        LightText(text = header, variant = LightTextVariant.Detail, lighten = true, align = align)
        LightText(text = m.text, variant = LightTextVariant.Copy, align = align)
        if (m.reactions.isNotEmpty()) {
            val reactions = m.reactions.groupBy { it.emoji }.entries.joinToString("  ") { (emoji, list) ->
                "$emoji ${list.joinToString(", ") { senderName(it.from) }}"
            }
            LightText(text = reactions, variant = LightTextVariant.Detail, lighten = true, align = align)
        }
    }
}

private fun deliveryText(m: Message): String = when (m.delivery) {
    Delivery.Sending -> "Sending…"
    Delivery.Sent -> if (m.to == BROADCAST) "Sent" else "Sent, not confirmed"
    Delivery.Delivered -> "Delivered"
    Delivery.Failed -> "Failed${m.error?.let { ": $it" } ?: ""}. Tap to retry"
    Delivery.Received -> ""
}
