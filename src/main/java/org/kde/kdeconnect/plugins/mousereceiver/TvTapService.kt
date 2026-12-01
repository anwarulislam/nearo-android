// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.util.Log
import java.io.IOException
import kotlin.system.exitProcess

/** Shizuku user service. The only input operation exposed to Nearo is one tap. */
class TvTapService : ITvTapService.Stub() {
    override fun tap(x: Int, y: Int) {
        if (x < 0 || y < 0) return
        try {
            val process = ProcessBuilder("/system/bin/input", "touchscreen", "tap", x.toString(), y.toString()).start()
            if (process.waitFor() != 0) Log.w("NearoTvTap", "Android declined the tap")
        } catch (e: IOException) {
            Log.w("NearoTvTap", "Could not send the tap", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    override fun destroy() = exitProcess(0)
}
