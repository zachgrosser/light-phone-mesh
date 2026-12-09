package com.zachgrosser.mesh

import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

data class RadioAddress(val host: String, val port: Int = DEFAULT_PORT) {
    override fun toString() = if (port == DEFAULT_PORT) host else "$host:$port"

    companion object {
        // Accepts "192.168.1.20", "meshtastic.local", "host:4403" or "[fe80::1]:4403".
        fun parse(text: String): RadioAddress? {
            val t = text.trim().removePrefix("tcp://").removePrefix("http://").trimEnd('/')
            if (t.isEmpty() || t.any { it.isWhitespace() }) return null
            val (host, port) = when {
                t.startsWith("[") -> {
                    val end = t.indexOf(']')
                    if (end < 0) return null
                    val rest = t.substring(end + 1)
                    t.substring(1, end) to if (rest.startsWith(":")) rest.drop(1).toIntOrNull() ?: return null else DEFAULT_PORT
                }
                t.count { it == ':' } == 1 -> t.substringBefore(':') to (t.substringAfter(':').toIntOrNull() ?: return null)
                else -> t to DEFAULT_PORT
            }
            if (host.isEmpty() || port !in 1..65535) return null
            if (!host.all { it.isLetterOrDigit() || it in ".-_:%" }) return null
            return RadioAddress(host, port)
        }
    }
}

// One TCP connection to a radio's client API. Blocking; run it on Dispatchers.IO.
class RadioLink(private val address: RadioAddress) : AutoCloseable {

    private val socket = Socket()
    private var output: OutputStream? = null
    private val writeLock = Any()

    fun connect(timeoutMillis: Int = 10_000) {
        socket.connect(InetSocketAddress(address.host, address.port), timeoutMillis)
        socket.tcpNoDelay = true
        // Quiet meshes can go a while without traffic; heartbeats keep this from firing.
        socket.soTimeout = 10 * 60_000
        output = socket.getOutputStream()
        synchronized(writeLock) { output?.write(Frames.WAKE) }
    }

    fun send(toRadio: ByteArray) {
        val out = output ?: throw IOException("Not connected")
        synchronized(writeLock) {
            out.write(Frames.encode(toRadio))
            out.flush()
        }
    }

    // Calls onFrame for each payload until the connection closes.
    fun readFrames(onFrame: (ByteArray) -> Unit) {
        val input = socket.getInputStream()
        val reader = Frames.Reader()
        val buffer = ByteArray(1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) throw IOException("The radio closed the connection")
            for (i in 0 until n) reader.push(buffer[i].toInt())?.let(onFrame)
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
