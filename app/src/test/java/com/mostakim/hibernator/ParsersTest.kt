package com.mostakim.hibernator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {
    @Test
    fun `process list keeps packages and joins their parts`() {
        val ps = "NAME\ninit\n[kthreadd]\ncom.example.chat\ncom.example.chat:push\norg.demo.app\n/system/bin/adbd\n"
        assertEquals(setOf("com.example.chat", "org.demo.app"), Parsers.runningPackages(ps))
    }

    @Test
    fun `foreground flag belongs to the record above it`() {
        val dump = """
              * ServiceRecord{1a2b u0 com.example.chat/.PushService}
              * ServiceRecord{3c4d u0 org.demo.music/com.lib.Player c:android}
                isForeground=true foregroundId=1
        """.trimIndent()
        val services = Parsers.services(dump)
        assertEquals(setOf("com.example.chat", "org.demo.music"), services.any)
        assertEquals(setOf("org.demo.music"), services.foreground)
    }

    @Test
    fun `media states are read in the old and new format`() {
        val dump = """
              ownerPid=10, ownerUid=10100, userId=0
              package=com.example.music
              active=true
              state=PlaybackState {state=3, position=10, buffered position=0}
              package=org.demo.video
              active=true
              state=PlaybackState {state=PAUSED(2), position=10}
              package=org.demo.old
              active=false
              state=PlaybackState {state=PLAYING(3), position=10}
        """
        val states = Parsers.mediaStates(dump)
        assertEquals(mapOf("com.example.music" to 3, "org.demo.video" to 2), states)
        assertTrue(Parsers.isPlaying(3))
        assertFalse(Parsers.isPlaying(2))
        assertTrue(Parsers.isPaused(2))
    }

    @Test
    fun `a service is open until its own stop event`() {
        val events = listOf(
            Parsers.ServiceEvent("com.example.music", "Player", true),
            Parsers.ServiceEvent("com.example.music", "Download", true),
            Parsers.ServiceEvent("com.example.music", "Download", false),
            Parsers.ServiceEvent("org.demo.call", "Call", true),
            Parsers.ServiceEvent("org.demo.call", "Call", false),
        )
        assertEquals(setOf("com.example.music"), Parsers.openServices(events))
    }

    @Test
    fun `shell characters are not a package name`() {
        assertTrue(Parsers.isPackageName("com.example.app_2"))
        assertFalse(Parsers.isPackageName("com.example;reboot"))
        assertFalse(Parsers.isPackageName("com.example app"))
        assertFalse(Parsers.isPackageName("android"))
    }
}
