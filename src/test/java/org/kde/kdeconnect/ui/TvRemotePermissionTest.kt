// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.ui

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Resources
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.kde.kdeconnect.plugins.mousereceiver.ITvTapService
import org.kde.kdeconnect.plugins.mousereceiver.TV_REMOTE_PERMISSION_REQUEST
import org.kde.kdeconnect.plugins.mousereceiver.TvTapConnection
import org.kde.kdeconnect_tp.R
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import rikka.shizuku.Shizuku

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "television")
class TvRemotePermissionTest {
    @Test fun settingsOffersPermissionOnlyWhenShizukuCanPrompt() {
        mockkStatic(Shizuku::class) {
            val app = RuntimeEnvironment.getApplication()
            // The JVM suite runs without packaged Android strings. Keep framework resources for Preference.
            val strings = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
                override fun getString(id: Int): String = id.toString()
            }
            val context = object : ContextThemeWrapper(app, android.R.style.Theme_Material) {
                override fun getResources(): Resources = strings
            }
            val preference = TvRemotePermissionPreference(context)
            val result = slot<Shizuku.OnRequestPermissionResultListener>()
            every { Shizuku.addBinderReceivedListenerSticky(any()) } just Runs
            every { Shizuku.addBinderDeadListener(any()) } just Runs
            every { Shizuku.addRequestPermissionResultListener(capture(result)) } just Runs
            every { Shizuku.pingBinder() } returns false
            every { Shizuku.isPreV11() } returns false
            every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_DENIED
            every { Shizuku.shouldShowRequestPermissionRationale() } returns false
            every { Shizuku.requestPermission(any()) } just Runs

            preference.onAttached()
            try {
                preference.performClick()
                assertEquals(R.string.tv_remote_permission_start.toString(), preference.summary)
                verify(exactly = 0) { Shizuku.requestPermission(any()) }

                every { Shizuku.pingBinder() } returns true
                preference.performClick()
                verify(exactly = 1) { Shizuku.requestPermission(TV_REMOTE_PERMISSION_REQUEST) }
                every { Shizuku.shouldShowRequestPermissionRationale() } returns true
                result.captured.onRequestPermissionResult(TV_REMOTE_PERMISSION_REQUEST, PackageManager.PERMISSION_DENIED)
                assertEquals(R.string.tv_remote_permission_denied.toString(), preference.summary)
                every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_GRANTED
                result.captured.onRequestPermissionResult(TV_REMOTE_PERMISSION_REQUEST, PackageManager.PERMISSION_GRANTED)
                assertEquals(R.string.tv_remote_permission_ready.toString(), preference.summary)
            } finally {
                preference.onDetached()
            }
            verify { Shizuku.removeRequestPermissionResultListener(result.captured) }
        }
    }

    @Test fun grantBindsTheKeyHelperOnAPointerCapableTv() {
        mockkStatic(Shizuku::class) {
            val service = mockk<AccessibilityService>()
            every { service.packageName } returns "com.nearo.connect"
            every { service.packageManager.hasSystemFeature(PackageManager.FEATURE_FAKETOUCH) } returns true
            val result = slot<Shizuku.OnRequestPermissionResultListener>()
            val connection = slot<ServiceConnection>()
            every { Shizuku.addRequestPermissionResultListener(capture(result)) } just Runs
            every { Shizuku.addBinderDeadListener(any()) } just Runs
            every { Shizuku.addBinderReceivedListenerSticky(any()) } answers { firstArg<Shizuku.OnBinderReceivedListener>().onBinderReceived() }
            every { Shizuku.pingBinder() } returns true
            every { Shizuku.isPreV11() } returns false
            every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_DENIED
            every { Shizuku.bindUserService(any(), capture(connection)) } just Runs
            every { Shizuku.unbindUserService(any(), any(), any()) } just Runs

            val helper = requireNotNull(TvTapConnection.forDevice(service))
            try {
                result.captured.onRequestPermissionResult(TV_REMOTE_PERMISSION_REQUEST, PackageManager.PERMISSION_DENIED)
                verify(exactly = 0) { Shizuku.bindUserService(any(), any()) }
                every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_GRANTED
                result.captured.onRequestPermissionResult(TV_REMOTE_PERMISSION_REQUEST, PackageManager.PERMISSION_GRANTED)
                verify(exactly = 1) { Shizuku.bindUserService(any(), any()) }
                val keys = mutableListOf<Int>()
                val binder = object : ITvTapService.Stub() {
                    override fun keyChord(keyCode: Int, metaState: Int) { keys.add(keyCode) }
                    override fun tap(x: Int, y: Int) = error("Use native gestures on this TV")
                    override fun destroy() = Unit
                }
                connection.captured.onServiceConnected(ComponentName(service, "Tap"), binder)
                assertTrue(helper.keyChord(KeyEvent.KEYCODE_CHANNEL_UP, 0))
                assertTrue(helper.keyChord(KeyEvent.KEYCODE_CHANNEL_DOWN, 0))
                assertEquals(listOf(KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN), keys)
                assertFalse(helper.tap(42, 45))
            } finally {
                helper.close()
            }
            verify { Shizuku.removeRequestPermissionResultListener(result.captured) }
        }
    }
}
