// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.verify
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.mousereceiver.TvTapConnection
import org.kde.kdeconnect.plugins.remotekeyboard.RemoteKeyboardPlugin
import org.kde.kdeconnect.plugins.remotekeyboard.SpecialKeys
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "television")
class TvPointerTest {
    private val service = spyk(KdeConnectAccessibilityService())

    private fun node(bounds: Rect, vararg actions: AccessibilityAction): AccessibilityNodeInfo =
        mockk<AccessibilityNodeInfo>(relaxed = true) {
            every { isVisibleToUser } returns true
            every { isEnabled } returns true
            every { childCount } returns 0
            every { parent } returns null
            every { actionList } returns actions.toList()
            every { getBoundsInScreen(any()) } answers { firstArg<Rect>().set(bounds) }
            every { performAction(any()) } returns true
        }

    @Test
    fun clickUsesButtonContainingThePointEvenOverItsLabel() {
        val click = AccessibilityAction.ACTION_CLICK
        val left = node(Rect(0, 0, 100, 100), click)
        val right = node(Rect(100, 0, 200, 100), click)
        val label = node(Rect(110, 10, 190, 90))
        val root = node(Rect(0, 0, 200, 100))
        every { root.childCount } returns 2
        every { root.getChild(0) } returns left
        every { root.getChild(1) } returns right
        every { right.childCount } returns 1
        every { right.getChild(0) } returns label
        every { label.parent } returns right
        every { service.rootInActiveWindow } returns root

        assertTrue(service.click(130, 50))
        verify(exactly = 1) { right.performAction(click.id) }
        verify(exactly = 0) { left.performAction(any()) }
    }

    @Test
    fun surfaceWithoutButtonsSendsTheCursorCoordinatesToTheTvHelper() {
        val helper = mockk<TvTapConnection>()
        ReflectionHelpers.setField(service, "tvTaps", helper)
        ReflectionHelpers.setField(service, "screenWidth", 1920)
        ReflectionHelpers.setField(service, "screenHeight", 1080)
        every { service.rootInActiveWindow } returns node(Rect(0, 0, 1920, 1080))
        every { helper.tap(any(), any()) } returns true

        assertTrue(service.click(505, 102))
        assertTrue(service.click(1920, 1080))
        verify(exactly = 1) { helper.tap(505, 102) }
        verify(exactly = 1) { helper.tap(1919, 1079) }
    }

    @Test
    fun horizontalWheelTargetsInnerRowAndVerticalWheelTargetsOuterList() {
        val right = AccessibilityAction.ACTION_SCROLL_RIGHT
        val down = AccessibilityAction.ACTION_SCROLL_DOWN
        val forward = AccessibilityAction.ACTION_SCROLL_FORWARD
        val bounds = Rect(0, 0, 200, 100)
        val list = node(bounds, down, forward)
        val row = node(bounds, right, forward)
        every { list.childCount } returns 1
        every { list.getChild(0) } returns row
        every { row.parent } returns list
        every { service.rootInActiveWindow } returns list

        assertTrue(service.scroll(80, 0))
        assertTrue(service.scroll(0, 80))
        verify(exactly = 1) { row.performAction(right.id) }
        verify(exactly = 1) { list.performAction(down.id) }
        verify(exactly = 0) { row.performAction(forward.id) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "television")
    fun remoteEnterActivatesFocusedButtonAndArrowWorksWithoutFocus() {
        val button = node(Rect(0, 0, 200, 100), AccessibilityAction.ACTION_CLICK)
        val keyboard = RemoteKeyboardPlugin()
        mockkObject(KdeConnectAccessibilityService.Companion) {
            every { KdeConnectAccessibilityService.instance } returns service
            every { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns button andThen null
            every { service.performGlobalAction(any()) } returns true
            for (key in listOf(SpecialKeys.ENTER, SpecialKeys.DPAD_RIGHT)) {
                val packet = NetworkPacket(RemoteKeyboardPlugin.PACKET_TYPE_MOUSEPAD_REQUEST)
                packet["specialKey"] = key.value
                assertTrue(keyboard.onPacketReceived(packet))
            }
            verify(exactly = 1) { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER) }
            verify(exactly = 1) { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT) }
        }
    }
}
