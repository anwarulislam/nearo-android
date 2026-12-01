// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.remotekeyboard

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.mousepad.KeyListenerView

internal data class TvKeyChord(val keyCode: Int, val meta: Int) {
    fun send(deliver: (KeyEvent) -> Unit) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        deliver(down)
        deliver(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
    }

    companion object {
        fun modifiers(packet: NetworkPacket): Int {
            var meta = 0
            if (packet.getBoolean("shift")) meta = meta or KeyEvent.META_SHIFT_ON
            if (packet.getBoolean("ctrl")) meta = meta or KeyEvent.META_CTRL_ON
            if (packet.getBoolean("alt")) meta = meta or KeyEvent.META_ALT_ON
            if (packet.getBoolean("super")) meta = meta or KeyEvent.META_META_ON
            return meta
        }

        fun from(packet: NetworkPacket, meta: Int, editing: Boolean): TvKeyChord? {
            val special = packet.getInt("specialKey", 0)
            if (special != 0) {
                val map = KeyListenerView.SpecialKeysMap
                val index = map.indexOfValue(special)
                return if (index >= 0) TvKeyChord(map.keyAt(index), meta) else null
            }
            val key = packet.getString("key", "").singleOrNull() ?: return null
            val event = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(charArrayOf(key))
                ?.firstOrNull { it.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(it.keyCode) } ?: return null
            // Android editors use Ctrl for the familiar Command editing shortcuts.
            val editingCommand = editing && meta == KeyEvent.META_META_ON && key.lowercaseChar() in "acvxz"
            val modifiers = if (editingCommand) KeyEvent.META_CTRL_ON else meta
            return TvKeyChord(event.keyCode, modifiers or event.metaState)
        }
    }
}
