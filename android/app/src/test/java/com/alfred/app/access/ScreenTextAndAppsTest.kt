package com.alfred.app.access

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextAndAppsTest {
    @Test
    fun linesAreNumberedWithRolesAndFlags() {
        val v = ScreenText.format(
            listOf(
                ScreenElement("Search", "input", clickable = true, editable = true, focused = true),
                ScreenElement("Dark mode", "switch", clickable = true, checked = false),
                ScreenElement("Hello\nthere", "text"),
            ),
        )
        assertEquals(
            "[0] input \"Search\" (tap, type, focused)\n[1] switch \"Dark mode\" (tap, off)\n[2] text \"Hello there\"",
            v.text,
        )
        assertTrue(v.readable)
    }

    @Test
    fun longScreensAreCutOff() {
        val many = List(500) { ScreenElement("Item number $it", "text") }
        val v = ScreenText.format(many, maxChars = 600)
        assertTrue(v.text.length < 750)
        assertTrue(v.text.endsWith("scroll to reach them)"))
    }

    @Test
    fun sameScreenSameFingerprint() {
        val a = ScreenText.format(listOf(ScreenElement("x", "text")))
        val b = ScreenText.format(listOf(ScreenElement("x", "text")))
        val c = ScreenText.format(listOf(ScreenElement("y", "text")))
        assertEquals(a.fingerprint, b.fingerprint)
        assertTrue(a.fingerprint != c.fingerprint)
    }

    @Test
    fun rolesFromClassNames() {
        assertEquals("input", ScreenText.roleOf("android.widget.EditText", false, false, false))
        assertEquals("button", ScreenText.roleOf("android.widget.Button", false, false, false))
        assertEquals("switch", ScreenText.roleOf("android.widget.Switch", false, true, false))
        assertEquals("text", ScreenText.roleOf("android.widget.TextView", false, false, false))
        assertEquals("list", ScreenText.roleOf("androidx.recyclerview.widget.RecyclerView", false, false, true))
        assertEquals("item", ScreenText.roleOf(null, false, false, false))
    }

    private val apps = listOf(
        AppEntry("WhatsApp", "com.whatsapp"),
        AppEntry("WhatsApp Business", "com.whatsapp.w4b"),
        AppEntry("YouTube", "com.google.android.youtube"),
        AppEntry("YouTube Music", "com.google.android.apps.youtube.music"),
        AppEntry("Instagram", "com.instagram.android"),
        AppEntry("Settings", "com.android.settings"),
        AppEntry("Spotify", "com.spotify.music"),
        AppEntry("Camera", "com.motorola.camera3"),
    )

    @Test
    fun exactAndSpokenVariants() {
        assertEquals("com.whatsapp", AppMatcher.best("WhatsApp", apps)?.packageName)
        assertEquals("com.whatsapp", AppMatcher.best("whats app", apps)?.packageName)
        assertEquals("com.google.android.youtube", AppMatcher.best("youtube", apps)?.packageName)
        assertEquals("com.google.android.youtube", AppMatcher.best("yt", apps)?.packageName)
        assertEquals("com.instagram.android", AppMatcher.best("insta", apps)?.packageName)
        assertEquals("com.android.settings", AppMatcher.best("the settings app", apps)?.packageName)
    }

    @Test
    fun partialAndMisheardNames() {
        assertEquals("com.google.android.apps.youtube.music", AppMatcher.best("youtube music", apps)?.packageName)
        assertEquals("com.spotify.music", AppMatcher.best("spotifi", apps)?.packageName)
    }

    @Test
    fun noMatchIsNull() {
        assertNull(AppMatcher.best("Zorgblatt", apps))
        assertNull(AppMatcher.best("", apps))
    }
}
