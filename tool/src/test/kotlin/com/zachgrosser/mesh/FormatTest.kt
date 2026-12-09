package com.zachgrosser.mesh

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FormatTest {

    @Test
    fun agoRoundsDown() {
        assertEquals("Never", Format.ago(0, 1000))
        assertEquals("Now", Format.ago(1000, 1030))
        assertEquals("5 min ago", Format.ago(1000, 1000 + 5 * 60 + 59))
        assertEquals("2 h ago", Format.ago(1000, 1000 + 2 * 3600))
        assertEquals("3 d ago", Format.ago(1000, 1000 + 3 * 86_400))
    }

    @Test
    fun distancesInBothUnits() {
        assertEquals("850 m", Format.distance(850.0, imperial = false))
        assertEquals("12.3 km", Format.distance(12_300.0, imperial = false))
        assertEquals("164 ft", Format.distance(50.0, imperial = true))
        assertEquals("1.0 mi", Format.distance(1_609.344, imperial = true))
    }

    @Test
    fun haversineIsAboutRight() {
        val london = Position(51.5074, -0.1278, null, 0)
        val paris = Position(48.8566, 2.3522, null, 0)
        val km = distanceMeters(london, paris) / 1000
        assertTrue(km in 340.0..346.0, "$km")
    }

    @Test
    fun clockShowsDateForOldMessages() {
        val day = 86_400_000L
        val now = 1_800_000_000_000L
        val today = Format.clock(now - 60_000, now, ZoneOffset.UTC)
        val old = Format.clock(now - 30 * day, now, ZoneOffset.UTC)
        assertTrue(today.any { it.isDigit() } && today.length <= 8, today)
        assertTrue(old.length > today.length, old)
    }

    @Test
    fun keysAreDescribed() {
        assertEquals("Default key (public)", keyDescription(byteArrayOf(1)))
        assertEquals("Not encrypted", keyDescription(byteArrayOf(0)))
        assertEquals("Private key, AES-256", keyDescription(ByteArray(32)))
    }

    @Test
    fun trimKeepsTheNewestPerConversation() {
        val many = (1..MeshStore.MAX_PER_CONVERSATION + 10).map {
            Message(it.toLong(), "ch:0", 1, BROADCAST, 0, "m$it", it.toLong(), Delivery.Received)
        }
        val kept = MeshStore.trim(many + Message(0, "dm:1", 1, 2, 0, "dm", 0, Delivery.Received))
        assertEquals(MeshStore.MAX_PER_CONVERSATION + 1, kept.size)
        assertEquals(11L, kept.first { it.conversation == "ch:0" }.id)
    }
}
