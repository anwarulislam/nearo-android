// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.mousepad.MousePadPlugin
import org.kde.kdeconnect.plugins.remotekeyboard.RemoteKeyboardPlugin
import org.kde.kdeconnect.plugins.remotekeyboard.TvKeyChord
import org.kde.kdeconnect.plugins.remotekeyboard.TvTextFocus
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RemoteInputPeerTest {
    private val main = shadowOf(Looper.getMainLooper())

    @Test fun spacesDependOnTheConnectedPeer() {
        val peer = mockk<Device>(relaxed = true)
        val plugin = MousePadPlugin().apply {
            setContext(ApplicationProvider.getApplicationContext<Application>(), peer)
        }
        fun announce(type: DeviceType, focus: Boolean, platform: String? = null): Boolean {
            every { peer.deviceType } returns type
            val packet = NetworkPacket("kdeconnect.mousepad.keyboardstate")
            packet["nearoFocusSupport"] = focus
            if (platform != null) packet["nearoInputPlatform"] = platform
            plugin.onPacketReceived(packet)
            main.idle()
            return plugin.hasMacSpaces
        }
        assertFalse(plugin.hasMacSpaces)
        assertTrue(announce(DeviceType.LAPTOP, true))
        assertFalse(announce(DeviceType.TV, true, "android-tv"))
        assertFalse(announce(DeviceType.PHONE, true))
        assertFalse(announce(DeviceType.DESKTOP, true, "linux"))
        assertFalse(announce(DeviceType.LAPTOP, false))
        assertTrue(announce(DeviceType.DESKTOP, true, "macos"))
        plugin.onDestroy()
        main.idle()
        assertFalse(plugin.hasMacSpaces)
    }

    @Test fun tvFocusReportsTransitionsAndHonorsSessionLifetime() {
        val service = mockk<KdeConnectAccessibilityService>(relaxed = true)
        val root = mockk<AccessibilityNodeInfo>()
        val field = mockk<AccessibilityNodeInfo> { every { isEditable } returns true }
        every { service.rootInActiveWindow } returns root
        every { service.inputMethod } returns null
        var current: AccessibilityNodeInfo? = null
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } answers { current }
        val focus = TvTextFocus(service)
        val peer = RemoteKeyboardPlugin()
        val tokens = mutableListOf<String>()
        focus.watch(peer, "new") { tokens.add(it) }
        main.idle()
        fun update(node: AccessibilityNodeInfo?) {
            current = node
            focus.changed()
            main.idleFor(Duration.ofMillis(100))
        }
        focus.remove(peer, "old")
        main.idle()
        update(field)
        update(field)
        update(null)
        update(field)
        assertEquals(4, tokens.size)
        assertEquals("", tokens[0])
        assertTrue(tokens[1].isNotEmpty())
        assertEquals("", tokens[2])
        assertNotEquals(tokens[1], tokens[3])
        focus.remove(peer, "new")
        main.idle()
        update(null)
        assertEquals(4, tokens.size)
    }

    @Test fun modifiedArrowsKeepEveryModifierOnKeyDownAndKeyUp() {
        val packet = NetworkPacket("kdeconnect.mousepad.request")
        for (name in listOf("super", "ctrl", "alt", "shift")) packet[name] = true
        packet["specialKey"] = 6
        val chord = TvKeyChord.from(packet, TvKeyChord.modifiers(packet), editing = true)!!
        val events = mutableListOf<KeyEvent>()
        chord.send { events.add(it) }
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.action })
        assertTrue(events.all { it.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && it.isMetaPressed &&
            it.isCtrlPressed && it.isAltPressed && it.isShiftPressed })
    }
}
