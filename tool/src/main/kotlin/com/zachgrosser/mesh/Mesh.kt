package com.zachgrosser.mesh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random

sealed interface Link {
    data object NoRadio : Link
    data class Connecting(val address: RadioAddress, val lastError: String? = null) : Link
    data class Syncing(val address: RadioAddress) : Link
    data class Connected(val address: RadioAddress) : Link
}

sealed interface SendResult {
    data object Sent : SendResult
    data class Refused(val reason: String) : SendResult
}

// The one connection to the radio, shared by every screen for as long as the tool runs.
@OptIn(FlowPreview::class)
object Mesh {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _link = MutableStateFlow<Link>(Link.NoRadio)
    val link: StateFlow<Link> = _link

    private val _state = MutableStateFlow(MeshState())
    val state: StateFlow<MeshState> = _state

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages

    private val _settings = MutableStateFlow(MeshSettings())
    val settings: StateFlow<MeshSettings> = _settings

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded

    private var store: MeshStore? = null
    private var linkJob: Job? = null
    @Volatile private var radio: RadioLink? = null
    @Volatile private var configNonce = 0L
    @Volatile private var passkeyMillis = 0L

    // Set by the screens: whether Mesh is on screen, and how to post a notification.
    @Volatile var foreground = true
    @Volatile var notifier: ((String, String) -> Unit)? = null

    private val saveMessages = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun init(filesDir: File) {
        synchronized(lock) {
            if (store != null) return
            store = MeshStore(filesDir)
        }
        scope.launch {
            val s = store ?: return@launch
            _settings.value = s.loadSettings()
            _messages.value = s.loadMessages()
            _loaded.value = true
            _settings.value.address?.let(RadioAddress::parse)?.let(::startLink)
        }
        scope.launch {
            saveMessages.debounce(1_000).collect { store?.saveMessages(_messages.value) }
        }
    }

    fun setAddress(address: RadioAddress) {
        updateSettings { it.copy(address = address.toString()) }
        startLink(address)
    }

    fun reconnect() {
        _settings.value.address?.let(RadioAddress::parse)?.let(::startLink)
    }

    // Forget the radio, its messages and all settings.
    fun forget() {
        stopLink()
        synchronized(lock) {
            _state.value = MeshState()
            _messages.value = emptyList()
            _settings.value = MeshSettings()
        }
        scope.launch { store?.clear() }
    }

    private fun stopLink() {
        linkJob?.cancel()
        linkJob = null
        radio?.let { r -> scope.launch { runCatching { r.send(ToRadio.disconnect()) }; r.close() } }
        radio = null
        _link.value = Link.NoRadio
    }

    private fun startLink(address: RadioAddress) {
        stopLink()
        linkJob = scope.launch { runLink(address) }
    }

    private suspend fun runLink(address: RadioAddress) {
        var failures = 0
        var lastError: String? = null
        while (true) {
            _link.value = Link.Connecting(address, lastError)
            val link = RadioLink(address)
            try {
                coroutineScope {
                    launch {
                        try { awaitCancellation() } finally { link.close() }
                    }
                    link.connect()
                    radio = link
                    synchronized(lock) { _state.value = MeshState() }
                    _link.value = Link.Syncing(address)
                    configNonce = Random.nextLong(1, 0xFFFFFFFFL)
                    link.send(ToRadio.wantConfig(configNonce))
                    launch {
                        while (true) {
                            delay(HEARTBEAT_MILLIS)
                            link.send(ToRadio.heartbeat(Random.nextLong(1, 0xFFFFFFFFL)))
                        }
                    }
                    link.readFrames { bytes ->
                        if (handleFrame(bytes, address)) failures = 0
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = describe(e)
            } finally {
                if (radio === link) radio = null
                link.close()
            }
            failures++
            delay(RETRY_MILLIS[(failures - 1).coerceIn(0, RETRY_MILLIS.lastIndex)])
        }
    }

    // True once the radio has finished sending its setup.
    private fun handleFrame(bytes: ByteArray, address: RadioAddress): Boolean {
        val event = runCatching { FromRadio.decode(bytes) }.getOrNull() ?: return false
        val update = synchronized(lock) {
            val before = _messages.value
            val update = Reducer.apply(_state.value, before, event, System.currentTimeMillis())
            _state.value = update.state
            _messages.value = update.messages
            if (update.messages !== before) saveMessages.tryEmit(Unit)
            update
        }
        update.incoming?.let(::maybeNotify)
        if (event is FromRadio.ConfigComplete && event.id == configNonce) {
            _link.value = Link.Connected(address)
            rememberNames()
            scope.launch { sendAdmin(Admin.getOwner(), wantResponse = true) }
            return true
        }
        return false
    }

    private fun rememberNames() {
        val state = _state.value
        val keys = state.activeChannels.map { Conversations.channel(it.index) } +
            _messages.value.map { it.conversation }.filter { it.startsWith("dm:") }.distinct()
        updateSettings { it.copy(names = it.names + keys.associateWith { key -> state.conversationName(key) }) }
    }

    private fun maybeNotify(message: Message) {
        if (foreground) return
        val mode = _settings.value.notify
        val direct = message.conversation.startsWith("dm:")
        if (mode == NotifyMode.Off || (mode == NotifyMode.Direct && !direct)) return
        val state = _state.value
        val sender = state.nodeName(message.from)
        val title = if (direct) sender else "$sender in ${state.conversationName(message.conversation)}"
        runCatching { notifier?.invoke(title, message.text) }
    }

    fun conversationName(key: String): String {
        val state = _state.value
        return if (state.synced) state.conversationName(key) else _settings.value.names[key] ?: state.conversationName(key)
    }

    val isConnected: Boolean get() = _link.value is Link.Connected

    fun sendText(conversation: String, text: String): SendResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return SendResult.Refused("Nothing to send.")
        val size = trimmed.encodeToByteArray().size
        if (size > MAX_TEXT_BYTES) return SendResult.Refused("Too long: $size of $MAX_TEXT_BYTES bytes.")
        val state = _state.value
        val me = state.myNodeNum
        if (!isConnected || me == null) return SendResult.Refused("Not connected to the radio.")

        val (to, channel) = destination(state, conversation) ?: return SendResult.Refused("Unknown conversation.")
        val message = Message(
            id = newPacketId(),
            conversation = conversation,
            from = me,
            to = to,
            channel = channel,
            text = trimmed,
            timeMillis = System.currentTimeMillis(),
            delivery = Delivery.Sending,
        )
        changeMessages { it + message }
        transmit(message)
        return SendResult.Sent
    }

    fun resend(message: Message) {
        if (!message.outgoing || message.delivery != Delivery.Failed) return
        if (!isConnected) return
        val retry = message.copy(id = newPacketId(), delivery = Delivery.Sending, error = null, timeMillis = System.currentTimeMillis())
        changeMessages { list -> list.map { if (it === message || (it.id == message.id && it.outgoing)) retry else it } }
        transmit(retry)
    }

    private fun transmit(message: Message) {
        scope.launch {
            val ok = send(
                ToRadio.packet(
                    to = message.to,
                    channel = message.channel,
                    id = message.id,
                    portnum = Port.TEXT_MESSAGE,
                    payload = message.text.encodeToByteArray(),
                    wantAck = true,
                ),
            )
            if (!ok) {
                changeMessages { list ->
                    list.map { if (it.outgoing && it.id == message.id) it.copy(delivery = Delivery.Failed, error = "Not connected") else it }
                }
            }
        }
    }

    private fun destination(state: MeshState, conversation: String): Pair<Long, Int>? {
        Conversations.channelIndex(conversation)?.let { return BROADCAST to it }
        Conversations.directNode(conversation)?.let { num -> return num to (state.nodes[num]?.channel ?: 0) }
        return null
    }

    fun deleteConversation(conversation: String) = changeMessages { list -> list.filterNot { it.conversation == conversation } }

    // Uses the newest message's time too, since the radio's clock can be ahead of the phone's.
    fun markRead(conversation: String) {
        val newest = _messages.value.filter { it.conversation == conversation }.maxOfOrNull { it.timeMillis } ?: 0L
        val read = maxOf(System.currentTimeMillis(), newest)
        if (_settings.value.lastRead[conversation] == read) return
        updateSettings { it.copy(lastRead = it.lastRead + (conversation to read)) }
    }

    fun setNotify(mode: NotifyMode) = updateSettings { it.copy(notify = mode) }

    private fun changeMessages(change: (List<Message>) -> List<Message>) {
        synchronized(lock) { _messages.value = change(_messages.value) }
        saveMessages.tryEmit(Unit)
    }

    private fun updateSettings(change: (MeshSettings) -> MeshSettings) {
        val updated = synchronized(lock) { change(_settings.value).also { _settings.value = it } }
        scope.launch { store?.saveSettings(updated) }
    }

    private suspend fun send(toRadio: ByteArray): Boolean {
        val r = radio ?: return false
        return runCatching { r.send(toRadio) }.isSuccess
    }

    // Node actions

    fun traceroute(num: Long): Boolean {
        val state = _state.value
        if (!isConnected) return false
        val id = newPacketId()
        synchronized(lock) {
            _state.value = _state.value.copy(traces = _state.value.traces + (num to TraceResult(id, System.currentTimeMillis())))
        }
        scope.launch {
            val ok = send(
                ToRadio.packet(
                    to = num,
                    channel = state.nodes[num]?.channel ?: 0,
                    id = id,
                    portnum = Port.TRACEROUTE,
                    payload = ByteArray(0),
                    wantAck = false,
                    wantResponse = true,
                ),
            )
            if (!ok) setTraceError(num, id, "Not connected") else {
                delay(TRACE_TIMEOUT_MILLIS)
                setTraceError(num, id, "No answer")
            }
        }
        return true
    }

    private fun setTraceError(num: Long, id: Long, error: String) = synchronized(lock) {
        val trace = _state.value.traces[num]
        if (trace != null && trace.requestId == id && trace.route == null && trace.error == null) {
            _state.value = _state.value.copy(traces = _state.value.traces + (num to trace.copy(error = error)))
        }
    }

    fun requestPosition(num: Long): Boolean {
        val state = _state.value
        val mine = state.myNode?.position
        val payload = Proto.build {
            if (mine != null) {
                fixed32(1, (mine.latitude * 1e7).toLong())
                fixed32(2, (mine.longitude * 1e7).toLong())
            }
        }.encode()
        return request(num, Port.POSITION, payload)
    }

    fun exchangeInfo(num: Long): Boolean {
        val user = _state.value.myNode?.user?.raw ?: return false
        return request(num, Port.NODEINFO, user.encode())
    }

    private fun request(num: Long, port: Int, payload: ByteArray): Boolean {
        if (!isConnected) return false
        val channel = _state.value.nodes[num]?.channel ?: 0
        scope.launch { send(ToRadio.packet(num, channel, newPacketId(), port, payload, wantAck = false, wantResponse = true)) }
        return true
    }

    // Changes to our own radio

    fun setFavorite(num: Long, favorite: Boolean) = adminChange(
        { Admin.setFavorite(num, favorite, it) },
        { s -> s.copy(nodes = s.nodes.mapValues { (k, n) -> if (k == num) n.copy(isFavorite = favorite) else n }) },
    )

    fun setIgnored(num: Long, ignored: Boolean) = adminChange(
        { Admin.setIgnored(num, ignored, it) },
        { s -> s.copy(nodes = s.nodes.mapValues { (k, n) -> if (k == num) n.copy(isIgnored = ignored) else n }) },
    )

    fun removeNode(num: Long) = adminChange({ Admin.removeNode(num, it) }, { s -> s.copy(nodes = s.nodes - num) })

    fun setOwner(longName: String?, shortName: String?): Boolean {
        val me = _state.value.myNode ?: return false
        val user = (me.user?.raw ?: Proto.EMPTY).edit {
            longName?.let { remove(2); string(2, it) }
            shortName?.let { remove(3); string(3, it) }
        }
        return adminChange({ Admin.setOwner(user, it) }, { s ->
            s.copy(nodes = s.nodes + (me.num to me.copy(user = decodeUser(user))))
        })
    }

    fun setRegion(region: Int) = changeLoRa { raw -> raw.edit { remove(7); varint(7, region.toLong()) } }

    fun setPreset(preset: Int) = changeLoRa { raw ->
        raw.edit { remove(1); bool(1, true); remove(2); varint(2, preset.toLong()) }
    }

    private fun changeLoRa(change: (Proto) -> Proto): Boolean {
        val lora = _state.value.lora ?: return false
        val raw = change(lora.raw)
        return adminChange(
            { Admin.setConfig(Proto.build { message(ConfigPart.LORA, raw) }, it) },
            { s -> s.copy(lora = decodeLoRa(raw)) },
        )
    }

    fun setRole(role: Int): Boolean {
        val device = _state.value.deviceConfig ?: Proto.EMPTY
        val raw = device.edit { remove(1); varint(1, role.toLong()) }
        return adminChange(
            { Admin.setConfig(Proto.build { message(ConfigPart.DEVICE, raw) }, it) },
            { s -> s.copy(deviceConfig = raw) },
        )
    }

    fun reboot() = adminChange({ Admin.reboot(5, it) }, { it })

    fun resetNodeList() = adminChange({ Admin.resetNodeDb(it) }, { s ->
        s.copy(nodes = s.nodes.filterKeys { it == s.myNodeNum })
    })

    private fun adminChange(build: (ByteArray?) -> Proto, local: (MeshState) -> MeshState): Boolean {
        if (!isConnected) return false
        scope.launch {
            val passkey = freshPasskey()
            if (send(adminPacket(build(passkey), wantResponse = false))) {
                synchronized(lock) { _state.value = local(_state.value) }
            }
        }
        return true
    }

    // The radio only accepts changes with a passkey from the last few minutes.
    private suspend fun freshPasskey(): ByteArray? {
        val current = _state.value.passkey
        if (current != null && System.currentTimeMillis() - passkeyMillis < PASSKEY_MILLIS) return current
        val replies = _state.value.adminReplies
        sendAdmin(Admin.getOwner(), wantResponse = true)
        withTimeoutOrNull(3_000) { _state.first { it.adminReplies > replies } }
        return _state.value.passkey
    }

    private suspend fun sendAdmin(admin: Proto, wantResponse: Boolean) {
        if (admin.has(3)) passkeyMillis = System.currentTimeMillis()
        send(adminPacket(admin, wantResponse))
    }

    private fun adminPacket(admin: Proto, wantResponse: Boolean): ByteArray {
        val me = _state.value.myNodeNum ?: 0L
        return ToRadio.packet(me, 0, newPacketId(), Port.ADMIN, admin.encode(), wantAck = false, wantResponse = wantResponse)
    }

    private fun newPacketId(): Long = Random.nextLong(1, 0xFFFFFFFFL)

    fun describe(e: Throwable): String = when (e) {
        is UnknownHostException -> "Address not found"
        is NoRouteToHostException -> "No route. Is the phone on the same Wi‑Fi?"
        is ConnectException -> "Refused. Is the radio's Wi‑Fi on?"
        is SocketTimeoutException -> "No answer"
        is IOException -> e.message?.takeIf { it.isNotBlank() && !it.contains("Socket closed") } ?: "Connection lost"
        else -> "Something went wrong"
    }

    private const val HEARTBEAT_MILLIS = 60_000L
    private const val TRACE_TIMEOUT_MILLIS = 60_000L
    private const val PASSKEY_MILLIS = 4 * 60_000L
    private val RETRY_MILLIS = longArrayOf(3_000, 5_000, 10_000, 20_000, 30_000)
}
