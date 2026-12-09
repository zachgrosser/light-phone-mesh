package com.zachgrosser.mesh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class NotifyMode { Off, Direct, All }

@Serializable
data class MeshSettings(
    val address: String? = null,
    val lastRead: Map<String, Long> = emptyMap(),
    val notify: NotifyMode = NotifyMode.Off,
    // Conversation names from the last time we were connected, for reading offline.
    val names: Map<String, String> = emptyMap(),
)

// Two JSON files in the tool's private storage. Nothing else is kept.
class MeshStore(filesDir: File) {

    private val settingsFile = File(filesDir, "settings.json")
    private val messagesFile = File(filesDir, "messages.json")

    suspend fun loadSettings(): MeshSettings = locked {
        read(settingsFile)?.let { runCatching { json.decodeFromString(MeshSettings.serializer(), it) }.getOrNull() } ?: MeshSettings()
    }

    suspend fun saveSettings(settings: MeshSettings) = locked {
        write(settingsFile, json.encodeToString(MeshSettings.serializer(), settings))
    }

    suspend fun loadMessages(): List<Message> = locked {
        read(messagesFile)?.let { runCatching { json.decodeFromString(MessageList.serializer(), it).messages }.getOrNull() }
            ?: emptyList()
    }

    suspend fun saveMessages(messages: List<Message>) = locked {
        write(messagesFile, json.encodeToString(MessageList.serializer(), MessageList(trim(messages))))
    }

    suspend fun clear() = locked {
        settingsFile.delete()
        messagesFile.delete()
    }

    private fun read(file: File): String? =
        if (file.exists()) runCatching { file.readText() }.getOrNull() else null

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { block() }
    }

    @Serializable
    private class MessageList(val messages: List<Message>)

    companion object {
        const val MAX_PER_CONVERSATION = 500
        private val lock = Mutex()
        private val json = Json { ignoreUnknownKeys = true }

        fun trim(messages: List<Message>): List<Message> = messages
            .groupBy { it.conversation }
            .values
            .flatMap { it.sortedBy { m -> m.timeMillis }.takeLast(MAX_PER_CONVERSATION) }
            .sortedBy { it.timeMillis }
    }
}
