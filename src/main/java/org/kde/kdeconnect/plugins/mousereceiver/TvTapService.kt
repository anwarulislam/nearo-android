// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.util.Log
import android.view.KeyEvent
import java.io.IOException
import kotlin.system.exitProcess

/** Translates a pointer tap or keyboard chord into Android input. */
class TvTapService : ITvTapService.Stub() {
    override fun tap(x: Int, y: Int) {
        if (x < 0 || y < 0) return
        sendInput(listOf("touchscreen", "tap", x.toString(), y.toString()))
    }

    override fun keyChord(keyCode: Int, metaState: Int) {
        if (keyCode !in 1..KeyEvent.getMaxKeyCode()) return
        val keys = mutableListOf("keyboard", "keycombination")
        if (metaState and KeyEvent.META_CTRL_ON != 0) keys.add(KeyEvent.KEYCODE_CTRL_LEFT.toString())
        if (metaState and KeyEvent.META_META_ON != 0) keys.add(KeyEvent.KEYCODE_META_LEFT.toString())
        if (metaState and KeyEvent.META_ALT_ON != 0) keys.add(KeyEvent.KEYCODE_ALT_LEFT.toString())
        if (metaState and KeyEvent.META_SHIFT_ON != 0) keys.add(KeyEvent.KEYCODE_SHIFT_LEFT.toString())
        if (keys.size == 2) {
            sendInput(listOf("keyboard", "keyevent", keyCode.toString()))
        } else {
            keys.add(keyCode.toString())
            sendInput(keys)
        }
    }

    private fun sendInput(arguments: List<String>) {
        try {
            val process = ProcessBuilder(listOf("/system/bin/input") + arguments).start()
            if (process.waitFor() != 0) Log.w("NearoTvTap", "Android declined the input")
        } catch (e: IOException) {
            Log.w("NearoTvTap", "Could not send input", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    override fun destroy() = exitProcess(0)
}
