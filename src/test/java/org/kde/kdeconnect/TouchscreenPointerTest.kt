// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.plugins.mousereceiver.TvTapProvider
import org.kde.kdeconnect.plugins.remotekeyboard.RemoteKeyboardPlugin
import org.kde.kdeconnect.plugins.remotekeyboard.SpecialKeys
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class TouchscreenPointerTest {
    private fun assertTouchscreenClick() {
        assertFalse(DeviceHelper.isTv)
        assertFalse(TvTapProvider.isSupported(RuntimeEnvironment.getApplication()))
        val service = spyk(KdeConnectAccessibilityService())
        val gesture = slot<GestureDescription>()
        every { service.dispatchGesture(capture(gesture), null, null) } returns true

        assertTrue(service.click(37, 52))
        assertEquals(1L, gesture.captured.getStroke(0).duration)
        verify(exactly = 0) { service.rootInActiveWindow }
        assertFalse(service.scroll(500, 0))
        assertFalse(service.scroll(0, 32))
    }

    @Test
    @Config(sdk = [34], qualifiers = "normal-port")
    fun phoneKeepsTouchscreenGesturesAndWheelThreshold() = assertTouchscreenClick()

    @Test
    @Config(sdk = [34], qualifiers = "sw720dp-large-land")
    fun tabletKeepsTouchscreenGesturesAndWheelThreshold() = assertTouchscreenClick()

    @Test
    @Config(sdk = [34], qualifiers = "normal-port")
    fun remoteEnterPreservesHandheldEditorBehavior() {
        val service = mockk<KdeConnectAccessibilityService>(relaxed = true)
        val field = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { field.isEditable } returns true
        every { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns field
        mockkObject(KdeConnectAccessibilityService.Companion) {
            every { KdeConnectAccessibilityService.instance } returns service
            val packet = NetworkPacket(RemoteKeyboardPlugin.PACKET_TYPE_MOUSEPAD_REQUEST)
            packet["specialKey"] = SpecialKeys.ENTER.value
            assertTrue(RemoteKeyboardPlugin().onPacketReceived(packet))
            verify(exactly = 1) { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER) }
            verify(exactly = 0) { field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        }
    }
}
