// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.content.Context
import android.media.AudioManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.KdeConnectAccessibilityService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.remotekeyboard.TvKeyChord

@RunWith(AndroidJUnit4::class)
class TvRemoteTest {
    private val service = mockk<KdeConnectAccessibilityService>(relaxed = true)
    private val pm = mockk<PackageManager>(relaxed = true)

    private fun request(action: String, pkg: String = "") = NetworkPacket(TvRemote.REQUEST).apply {
        this["requestId"] = "test"
        this["action"] = action
        this["package"] = pkg
    }

    private fun launcher(pkg: String, screen: String, visible: Boolean = true) = ResolveInfo().apply {
        nonLocalizedLabel = pkg
        activityInfo = ActivityInfo().apply {
            packageName = pkg
            name = screen
            exported = visible
            enabled = true
        }
    }

    @Test
    fun prefersTvEntryAndIncludesSideloadedLaunchers() {
        every { service.packageManager } returns pm
        every { pm.queryIntentActivities(any<Intent>(), 0) } answers {
            if (firstArg<Intent>().hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
                listOf(launcher("Player", "TvScreen"), launcher("Private", "Hidden", false))
            else listOf(launcher("Player", "PhoneScreen"), launcher("Music", "Home"))
        }
        val listed = TvRemote.reply(service, request(TvRemote.LIST))
        val packages = listed.getJsonArray("apps")!!.map { it.jsonObject["package"]!!.jsonPrimitive.content }
        assertEquals(listOf("Music", "Player"), packages)
        val intent = slot<Intent>()
        every { service.startActivity(capture(intent)) } returns Unit
        assertTrue(TvRemote.reply(service, request(TvRemote.OPEN, "Player")).getBoolean("ok"))
        assertEquals("TvScreen", intent.captured.component!!.className)
        assertTrue(intent.captured.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
        assertFalse(TvRemote.reply(service, request(TvRemote.OPEN, "Private")).getBoolean("ok"))
        verify(exactly = 1) { service.startActivity(any()) }
    }

    @Test
    fun sendsBothMediaKeyEventsToTheActivePlayer() {
        val audio = mockk<AudioManager>(relaxed = true)
        every { service.getSystemService(Context.AUDIO_SERVICE) } returns audio
        val keys = mapOf(TvRemote.PLAY_PAUSE to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, TvRemote.NEXT to KeyEvent.KEYCODE_MEDIA_NEXT,
            TvRemote.PREVIOUS to KeyEvent.KEYCODE_MEDIA_PREVIOUS, TvRemote.REWIND to KeyEvent.KEYCODE_MEDIA_REWIND,
            TvRemote.FAST_FORWARD to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        for ((action, key) in keys) {
            assertTrue(TvRemote.reply(service, request(action)).getBoolean("ok"))
            verify { audio.dispatchMediaKeyEvent(match { it.keyCode == key && it.action == KeyEvent.ACTION_DOWN }) }
            verify { audio.dispatchMediaKeyEvent(match { it.keyCode == key && it.action == KeyEvent.ACTION_UP }) }
        }
    }

    @Test
    fun emitsMatchingRemoteKeysAndCorrelatesReplies() {
        val keys = mapOf(TvRemote.MUTE to KeyEvent.KEYCODE_VOLUME_MUTE, TvRemote.VOLUME_UP to KeyEvent.KEYCODE_VOLUME_UP, TvRemote.VOLUME_DOWN to KeyEvent.KEYCODE_VOLUME_DOWN,
            TvRemote.CHANNEL_UP to KeyEvent.KEYCODE_CHANNEL_UP, TvRemote.CHANNEL_DOWN to KeyEvent.KEYCODE_CHANNEL_DOWN)
        for ((action, code) in keys) {
            val key = TvKeyChord(code, 0)
            every { service.sendTvKeyChord(key) } returns true
            val reply = TvRemote.reply(service, request(action))
            assertTrue(reply.getBoolean("ok"))
            assertEquals("test", reply.getString("requestId"))
            verify(exactly = 1) { service.sendTvKeyChord(key) }
        }
        assertFalse(TvRemote.reply(null, request(TvRemote.CHANNEL_UP)).getBoolean("ok"))
    }
}
