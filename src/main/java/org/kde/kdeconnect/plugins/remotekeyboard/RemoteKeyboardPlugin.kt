/*
 * SPDX-FileCopyrightText: 2026 Johann Specht <sajeg.dev@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.remotekeyboard

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT
import androidx.annotation.RequiresApi
import androidx.fragment.app.DialogFragment
import org.kde.kdeconnect.KdeConnectAccessibilityService
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect.plugins.remotekeyboardime.RemoteKeyboardIMEPlugin
import org.kde.kdeconnect.plugins.remotekeyboardime.RemoteKeyboardService
import org.kde.kdeconnect.ui.StartActivityAlertDialogFragment
import org.kde.kdeconnect_tp.R


@RequiresApi(Build.VERSION_CODES.O)
@LoadablePlugin
class RemoteKeyboardPlugin : Plugin() {
    override val displayName: String
        get() = context.resources.getString(R.string.pref_plugin_remotekeyboard_accessibility)

    override val description: String
        get() = context.resources.getString(R.string.pref_plugin_remotekeyboard_desc)

    override val minSdk: Int = Build.VERSION_CODES.O

    override val permissionExplanationDialog: DialogFragment
        get() = StartActivityAlertDialogFragment.Builder()
            .setTitle(R.string.pref_plugin_remotekeyboard_desc)
            .setMessage(R.string.no_permissions_remotekeyboard_accessibility)
            .setPositiveButton(R.string.open_accessibility_settings)
            .setNegativeButton(R.string.cancel)
            .setIntentAction(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .setReloadPluginsOnResult(true)
            .create()

    companion object {
        const val PACKET_TYPE_MOUSEPAD_REQUEST: String = "kdeconnect.mousepad.request"
        const val PACKET_TYPE_MOUSEPAD_ECHO: String = "kdeconnect.mousepad.echo"
        const val PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE: String = "kdeconnect.mousepad.keyboardstate"

        private const val TAG = "RemoteKeyboardPlugin"
    }

    override fun checkRequiredPermissions(): Boolean = KdeConnectAccessibilityService.instance != null

    override fun onCreate() {
        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE)
        np["state"] = true
        if (DeviceHelper.isTv) {
            np["nearoFocusSupport"] = true
            np["nearoInputPlatform"] = "android-tv"
        }
        device.sendPacket(np)
    }

    override fun onDestroy() {
        KdeConnectAccessibilityService.instance?.tvTextFocus?.remove(this)
        if (device.getPlugin<RemoteKeyboardIMEPlugin>()?.isKeyboardAvailable == true) {
            return
        }

        val np = NetworkPacket(PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE)
        np["state"] = false
        device.sendPacket(np)
    }

    override fun onPacketReceived(np: NetworkPacket): Boolean {
        if (np.has("nearoWatchTextFocus")) {
            val focus = KdeConnectAccessibilityService.instance?.tvTextFocus ?: return false
            val session = np.getString("nearoSession", "")
            if (session.isEmpty() || session.length > 128) return false
            if (np.getBoolean("nearoWatchTextFocus")) {
                focus.watch(this, session) { token ->
                    val state = NetworkPacket(PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE)
                    state["state"] = true
                    state["nearoSession"] = session
                    state["nearoFocusToken"] = token
                    device.sendPacket(state)
                }
            } else focus.remove(this, session)
            return true
        }
        // Check if this package is for the Mouse Receiver
        if (!(np.has("key") || np.has("specialKey"))) {
            return false
        }

        if (DeviceHelper.isTv && np.getInt("specialKey", 0) == 20 && np.getBoolean("super")) {
            return KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true
        }

        if (RemoteKeyboardService.instance?.visible == true) {
            return false // This packet will be handled by the RemoteKeyboardIMEPlugin instead, silently ignore
        }

        if (!handleKey(np)) {
            Log.i(TAG, "Could not handle event!")
            return false
        }

        if (np.getBoolean("sendAck")) {
            sendAck(np)
        }

        return true
    }

    private fun sendAck(np: NetworkPacket) {
        val reply = NetworkPacket(PACKET_TYPE_MOUSEPAD_ECHO)
        reply["key"] = np.getString("key")
        if (np.has("specialKey")) {
            reply["specialKey"] = np.getInt("specialKey")
        }
        if (np.has("shift")) {
            reply["shift"] = np.getBoolean("shift")
        }
        if (np.has("ctrl")) {
            reply["ctrl"] = np.getBoolean("ctrl")
        }
        if (np.has("alt")) {
            reply["alt"] = np.getBoolean("alt")
        }
        if (np.has("super")) {
            reply["super"] = np.getBoolean("super")
        }
        reply["isAck"] = true
        device.sendPacket(reply)
    }

    private fun handleKey(np: NetworkPacket): Boolean {
        val key = np.getString("key")
        val sKey = np.getInt("specialKey", 0)

        if (key == "" && sKey == 0) {
            return false
        }

        val service = KdeConnectAccessibilityService.instance ?: return false
        val focus = service.findFocus(FOCUS_INPUT)
        if (DeviceHelper.isTv && TvKeyChord.modifiers(np) != 0) {
            return handleTvShortcut(service, focus, np)
        }
        if (DeviceHelper.isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val action = when (SpecialKeys.fromInt(sKey)) {
                SpecialKeys.DPAD_LEFT -> AccessibilityService.GLOBAL_ACTION_DPAD_LEFT
                SpecialKeys.DPAD_RIGHT -> AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT
                SpecialKeys.DPAD_UP -> AccessibilityService.GLOBAL_ACTION_DPAD_UP
                SpecialKeys.DPAD_DOWN -> AccessibilityService.GLOBAL_ACTION_DPAD_DOWN
                SpecialKeys.ESCAPE -> AccessibilityService.GLOBAL_ACTION_BACK
                SpecialKeys.ENTER -> if (focus?.isEditable != true) AccessibilityService.GLOBAL_ACTION_DPAD_CENTER else null
                else -> null
            }
            if (action != null) return service.performGlobalAction(action)
        }
        if (DeviceHelper.isTv && focus?.isEditable != true) {
            // Canvas-based TV apps may accept hardware typing without publishing an editor.
            if (sKey == 0) return typeOnTvSurface(service, key)
            val stroke = TvKeyChord.from(np, 0, editing = false)
            if (stroke != null && service.sendTvKeyChord(stroke)) return true
        }
        if (focus == null) {
            val specialKey = SpecialKeys.fromInt(sKey)
            if (specialKey == SpecialKeys.TAB) {
                KdeConnectAccessibilityService.instance?.findNodeByAction(
                    KdeConnectAccessibilityService.instance?.rootInActiveWindow,
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS
                )?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                return true
            }
            return false
        }

        val shift = np.getBoolean("shift")
        val ctrl = np.getBoolean("ctrl")
        if (shift || ctrl) {
            multiKey(focus, key, sKey, shift, ctrl)
        } else if (sKey != 0) {
            specialKey(focus, sKey)
        } else {
            return keyInput(focus, key)
        }
        return true
    }

    private fun typeOnTvSurface(service: KdeConnectAccessibilityService, text: String): Boolean {
        val method = if (Build.VERSION.SDK_INT >= 34) tvInputMethod(service) else null
        if (Build.VERSION.SDK_INT >= 34 && method?.currentInputEditorInfo?.inputType?.let { it != 0 } == true) {
            method.currentInputConnection?.let {
                it.commitText(text, 1, null)
                return true
            }
        }
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray()) ?: return false
        if (Build.VERSION.SDK_INT >= 34) method?.currentInputConnection?.let { connection ->
            events.forEach(connection::sendKeyEvent)
            return true
        }
        return events.filter { it.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(it.keyCode) }
            .let { strokes -> strokes.isNotEmpty() && strokes.all { service.sendTvKeyChord(TvKeyChord(it.keyCode, it.metaState)) } }
    }

    @RequiresApi(34)
    private fun tvInputMethod(service: KdeConnectAccessibilityService) = service.inputMethod?.takeIf {
        val owner = it.currentInputEditorInfo?.packageName
        owner != null && owner == service.rootInActiveWindow?.packageName?.toString()
    }

    private fun handleTvShortcut(service: KdeConnectAccessibilityService, focus: AccessibilityNodeInfo?, packet: NetworkPacket): Boolean {
        val method = if (Build.VERSION.SDK_INT >= 34) tvInputMethod(service) else null
        val connection = if (Build.VERSION.SDK_INT >= 34) method?.currentInputConnection else null
        val editing = focus?.isEditable == true || (Build.VERSION.SDK_INT >= 34 &&
            method?.currentInputEditorInfo?.inputType?.let { it != android.text.InputType.TYPE_NULL } == true)
        val chord = TvKeyChord.from(packet, TvKeyChord.modifiers(packet), editing) ?: return false
        if (Build.VERSION.SDK_INT >= 34 && connection != null) {
            chord.send(connection::sendKeyEvent)
            return true
        }
        if (service.sendTvKeyChord(chord)) return true
        if (focus?.isEditable != true) return false
        val key = packet.getString("key", "")
        if (chord.meta == KeyEvent.META_CTRL_ON) {
            return when (key.lowercase()) {
                "a" -> focus.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, focus.text?.length ?: 0)
                })
                "c" -> focus.performAction(AccessibilityNodeInfo.ACTION_COPY)
                "v" -> focus.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                "x" -> focus.performAction(AccessibilityNodeInfo.ACTION_CUT)
                else -> false
            }
        }
        if (packet.getBoolean("shift") && !packet.getBoolean("alt") && !packet.getBoolean("super")) {
            val special = packet.getInt("specialKey", 0)
            if (special == 0 && !packet.getBoolean("ctrl")) return keyInput(focus, key.uppercase())
            if (special != 0) {
                multiKey(focus, key, special, true, packet.getBoolean("ctrl"))
                return true
            }
        }
        return false
    }

    override val supportedPacketTypes: Array<String> =
        arrayOf(PACKET_TYPE_MOUSEPAD_REQUEST)

    override val outgoingPacketTypes: Array<String> = arrayOf(
        PACKET_TYPE_MOUSEPAD_ECHO,
        PACKET_TYPE_MOUSEPAD_KEYBOARDSTATE
    )

    private fun multiKey(
        focus: AccessibilityNodeInfo,
        key: String,
        sKey: Int,
        shift: Boolean,
        ctrl: Boolean
    ) {
        val specialKey = SpecialKeys.fromInt(sKey)

        if (shift) {
            val movement = if (ctrl) Movement.WORD else Movement.CHARACTER
            when (specialKey) {
                SpecialKeys.TAB -> moveFocus(forward = false, focus)

                SpecialKeys.DPAD_LEFT -> moveCursor(
                    focus,
                    forward = false,
                    movement,
                    makeSelection = true
                )

                SpecialKeys.DPAD_RIGHT -> moveCursor(
                    focus,
                    forward = true,
                    movement,
                    makeSelection = true
                )

                SpecialKeys.MOVE_HOME, SpecialKeys.DPAD_UP -> moveCursor(
                    focus,
                    forward = false,
                    Movement.LINE,
                    makeSelection = true
                )

                SpecialKeys.MOVE_END, SpecialKeys.DPAD_DOWN -> moveCursor(
                    focus,
                    forward = true,
                    Movement.LINE,
                    makeSelection = true
                )

                SpecialKeys.ENTER -> keyInput(focus, "\n")

                // We already get the letters capitalized or as special characters.
                SpecialKeys.NO_KEY -> keyInput(focus, key)

                else -> {}
            }
        } else if (ctrl) {
            when (key) {
                "c" -> focus.performAction(AccessibilityNodeInfo.ACTION_COPY)
                "v" -> focus.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                "x" -> focus.performAction(AccessibilityNodeInfo.ACTION_CUT)
                "a" -> focus.setSelection(0, focus.text?.length ?: 0)
            }
            when (specialKey) {
                SpecialKeys.DPAD_LEFT -> moveCursor(focus, forward = false, Movement.WORD)
                SpecialKeys.DPAD_RIGHT -> moveCursor(focus, forward = true, Movement.WORD)
                SpecialKeys.DEL -> delete(focus, forward = false, words = true)
                SpecialKeys.FORWARD_DEL -> delete(focus, forward = true, words = true)
                SpecialKeys.ENTER -> {
                    if (focus.isEditable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        focus.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                    }
                }
                else -> {}
            }
        }
    }

    private fun specialKey(focus: AccessibilityNodeInfo, sKey: Int) {
        val specialKey = SpecialKeys.fromInt(sKey)

        when (specialKey) {
            SpecialKeys.TAB -> moveFocus(forward = true, focus)

            SpecialKeys.DEL -> delete(focus, false)

            SpecialKeys.FORWARD_DEL -> delete(focus, true)

            SpecialKeys.MOVE_END -> moveCursor(focus, forward = true, Movement.LINE)

            SpecialKeys.MOVE_HOME -> moveCursor(focus, forward = false, Movement.LINE)

            SpecialKeys.DPAD_LEFT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_LEFT)
            } else {
                moveCursor(focus, false)
            }

            SpecialKeys.DPAD_RIGHT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT)
            } else {
                moveCursor(focus, true)
            }

            SpecialKeys.DPAD_UP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_UP)
            } else {
                moveCursor(focus, forward = false, Movement.LINE)
            }

            SpecialKeys.DPAD_DOWN -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_DOWN)
            } else {
                moveCursor(focus, forward = true, Movement.LINE)
            }

            SpecialKeys.ENTER -> {
                if (DeviceHelper.isTv) {
                    if (focus.isEditable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        focus.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                    } else if (!focus.isEditable) {
                        focus.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                } else if (focus.isEditable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    focus.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }

            SpecialKeys.ESCAPE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    KdeConnectAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                } else {
                    focus.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
                }
            }

            else -> {}
        }
    }

    private fun moveFocus(
        forward: Boolean,
        focus: AccessibilityNodeInfo
    ) {
        val direction = if (forward) View.FOCUS_FORWARD else View.FOCUS_BACKWARD
        val next = focus.focusSearch(direction)
            ?: return
        next.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    private fun keyInput(focus: AccessibilityNodeInfo, key: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && focus.isEditable) {
            val inputConnection = KdeConnectAccessibilityService.instance
                ?.inputMethod?.currentInputConnection
            if (inputConnection != null) {
                // Use the editor's input pipeline instead of replacing the entire field.
                inputConnection.commitText(key, 1, null)
                return true
            }
        }

        val text = getFieldText(focus) ?: ""
        val arguments = Bundle()
        val selectionStart = focus.textSelectionStart
        val selectionEnd = focus.textSelectionEnd
        val selectionFirst = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val selectionLast = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)

        val newTextPartOne = text.substring(0, selectionFirst)
        val newTextPartTwo = text.substring(selectionLast)
        val newText = newTextPartOne + key + newTextPartTwo

        arguments.putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            newText
        )

        val wasPerformed = focus.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            arguments
        )
        if (!wasPerformed) {
            return false
        }

        if (text != "") {
            moveCursorToPos(selectionFirst + key.length, focus)
        }

        return true
    }

    private fun delete(focus: AccessibilityNodeInfo, forward: Boolean, words: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && focus.isEditable) {
            val inputConnection = KdeConnectAccessibilityService.instance
                ?.inputMethod?.currentInputConnection
            if (inputConnection != null) {
                // Let the editor handle selections, word boundaries and multi-character glyphs.
                val keyCode = if (forward) KeyEvent.KEYCODE_FORWARD_DEL else KeyEvent.KEYCODE_DEL
                val metaState = if (words) KeyEvent.META_CTRL_ON else 0
                val now = SystemClock.uptimeMillis()
                val event = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState)
                inputConnection.sendKeyEvent(event)
                inputConnection.sendKeyEvent(KeyEvent.changeAction(event, KeyEvent.ACTION_UP))
                return
            }
        }

        val text = getFieldText(focus)
            ?: return
        val selectionStart = focus.textSelectionStart
        val selectionEnd = focus.textSelectionEnd
        val selectionFirst = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val selectionLast = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val hasSelection = selectionFirst != selectionLast

        var dropAmount =
            if (hasSelection) {
                0
            } else if (words && forward) {
                text.indexOf(' ', selectionFirst + 1, true) - selectionFirst
            } else if (words) {
                if (selectionFirst == 0) {
                    0
                } else {
                    selectionFirst - text.substring(0, selectionFirst - 1)
                        .indexOfLast { c -> c.isWhitespace() } - 1
                }
            } else {
                1
            }

        // indexOf returns -1 if no preceding space exists, which correctly
        // causes dropAmount to equal selectionStart (delete to beginning of field)
        if (dropAmount < 0 && forward) {
            dropAmount = text.length - selectionFirst

        }

        val newTextPartOne = text.substring(0, selectionFirst)
        val newTextPartTwo = text.substring(selectionLast, text.length)
        val newText =
            if (forward) {
                newTextPartOne + newTextPartTwo.drop(dropAmount)
            } else {
                newTextPartOne.dropLast(dropAmount) + newTextPartTwo
            }

        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                newText
            )
        }

        focus.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            arguments
        )

        val moveCursorBy =
            if (forward) {
                0
            } else {
                -dropAmount
            }

        if (hasSelection) {
            moveCursorToPos(selectionFirst, focus)
        } else {
            moveCursorToPos(selectionFirst + moveCursorBy, focus)
        }
    }

    private fun moveCursorToPos(
        pos: Int,
        focus: AccessibilityNodeInfo
    ) {
        val pos = if (pos < 0) 0 else pos
        focus.setSelection(pos, pos)
    }

    private fun AccessibilityNodeInfo.setSelection(
        start: Int,
        end: Int,
    ) {
        this.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        })
    }

    private fun moveCursor(
        focus: AccessibilityNodeInfo,
        forward: Boolean,
        movement: Movement = Movement.CHARACTER,
        makeSelection: Boolean = false
    ) {
        val args = Bundle().apply {
            putInt(
                AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT,
                when (movement) {
                    Movement.WORD -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD
                    Movement.LINE -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE
                    else -> AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER
                }
            )
            putBoolean(
                AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN,
                makeSelection
            )
        }

        focus.performAction(
            if (forward) {
                AccessibilityNodeInfo.AccessibilityAction.ACTION_NEXT_AT_MOVEMENT_GRANULARITY.id
            } else {
                AccessibilityNodeInfo.AccessibilityAction.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY.id
            },
            args
        )
    }

    private fun getFieldText(focus: AccessibilityNodeInfo): String? {
        if (focus.isShowingHintText) return null
        // Fallback: some apps return hint as real text but report selection -1,-1
        if (focus.textSelectionStart == -1 && focus.textSelectionEnd == -1) return null
        return focus.text?.toString()
    }

}
