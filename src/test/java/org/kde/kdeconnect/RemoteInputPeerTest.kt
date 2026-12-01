// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect

import android.app.Application
import android.os.Looper
import android.accessibilityservice.AccessibilityService
import android.view.View
import android.view.inputmethod.InputConnection
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.mousereceiver.MouseReceiverPlugin
import org.kde.kdeconnect.plugins.mousereceiver.TvRemote
import org.kde.kdeconnect.plugins.remotekeyboardime.RemoteKeyboardIMEPlugin
import org.kde.kdeconnect.plugins.remotekeyboardime.RemoteKeyboardService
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
        val field = mockk<AccessibilityNodeInfo>(relaxed = true) { every { isEditable } returns true }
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

    @Test fun resumingTheSameTvEditorPreservesItsDismissalToken() {
        val service = mockk<KdeConnectAccessibilityService>(relaxed = true)
        val root = mockk<AccessibilityNodeInfo>()
        val view = View(ApplicationProvider.getApplicationContext<Application>())
        fun snapshot(virtualId: Int) = AccessibilityNodeInfo.obtain(view, virtualId).apply {
            isEditable = true
            packageName = "org.example.editor"
        }
        every { service.rootInActiveWindow } returns root
        every { service.inputMethod } returns null
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returnsMany listOf(snapshot(1), snapshot(1), snapshot(2))
        val focus = TvTextFocus(service)
        val peer = RemoteKeyboardPlugin()
        val tokens = mutableListOf<String>()
        for (session in listOf("before pause", "resume", "different editor")) {
            focus.watch(peer, session) { tokens.add(it) }
            main.idle()
            focus.remove(peer, session)
            main.idle()
        }
        assertTrue(tokens.first().isNotEmpty())
        assertEquals(tokens[0], tokens[1])
        assertNotEquals(tokens[1], tokens[2])
    }

    @Test
    @Config(qualifiers = "television", sdk = [34])
    fun backNavigatesExactlyOnceWithTheImeVisibleAndEscapeStillReachesTheEditor() {
        val peer = mockk<Device>(relaxed = true)
        every { peer.deviceType } returns DeviceType.TV
        every { peer.deviceInfo.incomingCapabilities } returns setOf(TvRemote.REQUEST)
        val packet = slot<NetworkPacket>()
        every { peer.sendPacket(capture(packet)) } returns Unit
        val sender = MousePadPlugin().apply {
            setContext(ApplicationProvider.getApplicationContext<Application>(), peer)
        }
        val service = mockk<KdeConnectAccessibilityService>(relaxed = true)
        val input = mockk<InputConnection>(relaxed = true)
        val previous = RemoteKeyboardService.instance
        RemoteKeyboardService.instance = object : RemoteKeyboardService() {
            override fun getCurrentInputConnection() = input
        }.apply { visible = true }
        try {
            mockkObject(KdeConnectAccessibilityService.Companion) {
                every { KdeConnectAccessibilityService.instance } returns service
                val receiver = MouseReceiverPlugin()
                val ime = RemoteKeyboardIMEPlugin()
                val keyboard = RemoteKeyboardPlugin()
                sender.sendBack()
                assertTrue(receiver.onPacketReceived(packet.captured))
                assertFalse(ime.onPacketReceived(packet.captured))
                assertFalse(keyboard.onPacketReceived(packet.captured))
                verify(exactly = 1) { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
                verify(exactly = 0) { input.sendKeyEvent(any()) }

                val escape = NetworkPacket(MousePadPlugin.PACKET_TYPE_MOUSEPAD_REQUEST).apply { this["specialKey"] = 14 }
                assertFalse(receiver.onPacketReceived(escape))
                assertFalse(keyboard.onPacketReceived(escape))
                assertTrue(ime.onPacketReceived(escape))
                verify(exactly = 2) { input.sendKeyEvent(match { it.keyCode == KeyEvent.KEYCODE_ESCAPE }) }

                every { peer.deviceInfo.incomingCapabilities } returns null
                sender.sendBack()
                assertEquals(14, packet.captured.getInt("specialKey"))
            }
        } finally {
            RemoteKeyboardService.instance = previous
        }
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
