/*
 * SPDX-FileCopyrightText: 2014 Ahmed I. Khalil <ahmedibrahimkhali@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mousepad

import android.Manifest
import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.kde.kdeconnect.plugins.mousereceiver.TvRemote
import android.app.Activity
import android.content.Intent
import android.view.KeyEvent
import org.kde.kdeconnect.DeviceType
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect.ui.PluginSettingsFragment
import org.kde.kdeconnect_tp.R

@LoadablePlugin
class MousePadPlugin : Plugin() {
    var isKeyboardEnabled: Boolean = true
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    var hasMacSpaces = false
        private set
    var onRemoteControlsChanged: (() -> Unit)? = null
    private var supportsFocus = false
    private var sessionId = ""
    private var focusListener: ((String) -> Unit)? = null

    fun startTextFocus(listener: (String) -> Unit) {
        sessionId = UUID.randomUUID().toString()
        focusListener = listener
        requestFocusUpdates(true)
    }

    fun stopTextFocus() {
        requestFocusUpdates(false)
        sessionId = ""
        focusListener = null
    }

    private fun requestFocusUpdates(enabled: Boolean) {
        if ((!supportsFocus && device.deviceType != DeviceType.TV) || sessionId.isEmpty() || !device.isReachable) return
        val request = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        request["nearoWatchTextFocus"] = enabled
        request["nearoSession"] = sessionId
        device.sendPacket(request)
    }

    private val tvRequests = ConcurrentHashMap<String, CompletableDeferred<NetworkPacket?>>()

    internal suspend fun requestTv(action: String, packageName: String? = null): NetworkPacket? {
        if (!device.isReachable || !device.supportsPacketType(TvRemote.REQUEST)) return null
        val id = UUID.randomUUID().toString()
        val reply = CompletableDeferred<NetworkPacket?>()
        tvRequests[id] = reply
        try {
            val packet = NetworkPacket(TvRemote.REQUEST)
            packet["requestId"] = id
            packet["action"] = action
            if (packageName != null) packet["package"] = packageName
            device.sendPacket(packet)
            return withTimeoutOrNull(8000) { reply.await() }
        } finally {
            tvRequests.remove(id)
        }
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.type == TvRemote.RESPONSE) {
            tvRequests[np.getString("requestId", "")]?.complete(np)
            return true
        }
        mainHandler.post {
            if (np.has("state")) isKeyboardEnabled = np.getBoolean("state", true)
            if (np.has("nearoFocusSupport")) {
                supportsFocus = np.getBoolean("nearoFocusSupport", false)
                // The original Nearo Mac receiver announced only its focus extension.
                // New receivers identify their platform in the same handshake.
                val computer = device.deviceType == DeviceType.LAPTOP || device.deviceType == DeviceType.DESKTOP
                val platform = np.getString("nearoInputPlatform", "")
                hasMacSpaces = computer && (platform == "macos" || (platform.isEmpty() && supportsFocus))
                onRemoteControlsChanged?.invoke()
                if (focusListener != null && supportsFocus) requestFocusUpdates(true)
            }
            if (np.has("nearoFocusToken") && np.getString("nearoSession", "") == sessionId && isKeyboardEnabled) {
                focusListener?.invoke(np.getString("nearoFocusToken", ""))
            }
        }
        return true
    }

    override fun onDestroy() {
        tvRequests.values.forEach { it.complete(null) }
        mainHandler.post {
            hasMacSpaces = false
            supportsFocus = false
            onRemoteControlsChanged?.invoke()
        }
    }

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_mousepad)

    override fun getUiButtons(): List<PluginUiButton> {
        val mouseAndKeyboardInput = PluginUiButton(
            context.getString(R.string.open_mousepad),
            R.drawable.touchpad_plugin_action_24dp
        ) { parentActivity ->
            val intent = Intent(parentActivity, MousePadActivity::class.java)
            intent.putExtra(MousePadActivity.EXTRA_DEVICE_ID, device.deviceId)
            parentActivity.startActivity(intent)
        }
        return if (device.deviceType == DeviceType.TV) {
            val tvInput = PluginUiButton(
                context.getString(R.string.open_mousepad_tv),
                R.drawable.tv_remote_24px
            ) { parentActivity ->
                val intent = Intent(parentActivity, BigscreenActivity::class.java)
                intent.putExtra(BigscreenActivity.EXTRA_DEVICE_ID, device.deviceId)
                parentActivity.startActivity(intent)
            }
            if (preferences.getBoolean(context.getString(R.string.pref_bigscreen_hide_mouse_input), false)) {
                listOf(tvInput)
            } else {
                listOf(mouseAndKeyboardInput, tvInput)
            }
        } else {
            listOf(mouseAndKeyboardInput)
        }
    }


    override val description: String
        get() = context.getString(R.string.pref_plugin_mousepad_desc_nontv)

    override val hasSettings: Boolean = true

    override val keepAliveWhenUnreachable: Boolean = true

    override val settingsScope = SettingsScope.APP_WIDE

    override fun getSettingsFragment(activity: Activity): PluginSettingsFragment {
        return if (device.deviceType == DeviceType.TV) {
            PluginSettingsFragment.newInstance(pluginKey, device.deviceId, R.xml.mousepadplugin_preferences, R.xml.mousepadplugin_preferences_tv)
        } else {
            PluginSettingsFragment.newInstance(pluginKey, device.deviceId, R.xml.mousepadplugin_preferences)
        }
    }

    fun sendMouseDelta(dx: Float, dy: Float) {
        if (!device.isReachable) return // Called continuously while moving, don't spam failures
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["dx"] = dx.toDouble()
        np["dy"] = dy.toDouble()
        sendPacket(np)
    }

    fun hasMicPermission(): Boolean {
        return isPermissionGranted(Manifest.permission.RECORD_AUDIO)
    }

    fun sendLeftClick() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["singleclick"] = true
        sendPacket(np)
    }

    fun sendDoubleClick() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["doubleclick"] = true
        sendPacket(np)
    }

    fun sendMiddleClick() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["middleclick"] = true
        sendPacket(np)
    }

    fun sendRightClick() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["rightclick"] = true
        sendPacket(np)
    }

    fun sendSingleHold() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["singlehold"] = true
        sendPacket(np)
    }

    fun sendSingleRelease() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["singlerelease"] = true
        sendPacket(np)
    }

    fun sendScroll(dx: Double, dy: Double) {
        if (!device.isReachable) return // Called continuously while scrolling, don't spam failures
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["scroll"] = true
        np["dx"] = dx
        np["dy"] = dy
        sendPacket(np)
    }

    fun sendArrow(keyCode: Int, control: Boolean = false) {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["specialKey"] = KeyListenerView.SpecialKeysMap.get(keyCode)
        if (control) np["ctrl"] = true
        sendPacket(np)
    }

    fun sendLeft() = sendArrow(KeyEvent.KEYCODE_DPAD_LEFT)

    fun sendRight() = sendArrow(KeyEvent.KEYCODE_DPAD_RIGHT)

    fun sendUp() = sendArrow(KeyEvent.KEYCODE_DPAD_UP)

    fun sendDown() = sendArrow(KeyEvent.KEYCODE_DPAD_DOWN)

    fun sendSelect() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["specialKey"] = KeyListenerView.SpecialKeysMap.get(KeyEvent.KEYCODE_ENTER)
        sendPacket(np)
    }

    fun sendHome() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["super"] = true // HACK to make it work on devices that don't support super as a special key
        np["specialKey"] = KeyListenerView.SpecialKeysMap.get(KeyEvent.KEYCODE_META_LEFT)
        device.sendPacket(np)
    }

    fun sendBack() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        if (device.deviceType == DeviceType.TV && device.deviceInfo.incomingCapabilities?.contains(TvRemote.REQUEST) == true) {
            // Android's mouse receiver owns system Back, including while an IME is open.
            np["backclick"] = true
        } else {
            np["specialKey"] = KeyListenerView.SpecialKeysMap.get(KeyEvent.KEYCODE_ESCAPE)
        }
        device.sendPacket(np)
    }

    fun sendClose() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["alt"] = true
        np["specialKey"] = KeyListenerView.SpecialKeysMap.get(KeyEvent.KEYCODE_F4)
        device.sendPacket(np)
    }

    fun sendText(content: String) {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_REQUEST)
        np["key"] = content
        sendPacket(np)
    }

    fun sendPacket(np: NetworkPacket) {
        device.sendPacket(np)
    }

    override val supportedPacketTypes = arrayOf(PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE, TvRemote.RESPONSE)
    override val outgoingPacketTypes = arrayOf(PACKET_TYPE_MOUSEPAD_REQUEST, TvRemote.REQUEST)

    companion object {
        const val PACKET_TYPE_MOUSEPAD_REQUEST: String = "kdeconnect.mousepad.request"
        private const val PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE = "kdeconnect.mousepad.keyboardstate"
    }
}
