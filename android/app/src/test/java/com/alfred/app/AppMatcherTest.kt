package com.alfred.app

import com.alfred.app.AppMatcher.App
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatcherTest {
    private val apps = listOf(
        App("YouTube", "com.google.android.youtube"),
        App("Instagram", "com.instagram.android"),
        App("Spotify", "com.spotify.music"),
        App("Google Pay", "com.google.android.apps.nbu.paisa.user"),
        App("Google Maps", "com.google.android.apps.maps"),
    )

    private fun found(query: String) = AppMatcher.match(query, apps)?.label

    @Test
    fun shortNamesAndSmallSlips() {
        assertEquals("Instagram", found("insta"))
        assertEquals("Spotify", found("spotfy"))
        assertEquals("YouTube", found("the you tube app"))
    }

    @Test
    fun unsureMeansNone() {
        assertNull(found("google"))
        assertNull(found("the door"))
    }
}
