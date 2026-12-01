// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import rikka.shizuku.Shizuku

internal class TvTapConnection(private val service: AccessibilityService) : ServiceConnection {
    private val main = Handler(Looper.getMainLooper())
    private val args = Shizuku.UserServiceArgs(ComponentName(service, TvTapService::class.java))
        .processNameSuffix("tv_tap").daemon(false).version(2)
    @Volatile private var remote: ITvTapService? = null
    private var closed = false
    private var lastBind = -5000L
    private var pending: (() -> Unit)? = null
    private val received = Shizuku.OnBinderReceivedListener { bindIfAuthorized() }
    private val died = Shizuku.OnBinderDeadListener {
        remote = null
        pending = null
        lastBind = -5000L
    }

    init {
        Shizuku.addBinderDeadListener(died)
        Shizuku.addBinderReceivedListenerSticky(received)
    }

    private fun authorized() = Shizuku.pingBinder() && !Shizuku.isPreV11() &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun bindIfAuthorized() {
        if (closed || remote?.asBinder()?.isBinderAlive == true) return
        val now = SystemClock.uptimeMillis()
        if (now - lastBind < 5000) return
        try {
            if (!authorized()) return
            lastBind = now
            Shizuku.bindUserService(args, this)
        } catch (e: RuntimeException) {
            Log.w("NearoTvTap", "Tap service unavailable", e)
        }
    }

    fun keyChord(keyCode: Int, meta: Int): Boolean {
        val ready = remote ?: return false
        return try {
            ready.keyChord(keyCode, meta)
            true
        } catch (e: RemoteException) {
            remote = null
            main.post { bindIfAuthorized() }
            false
        }
    }

    fun tap(x: Int, y: Int): Boolean {
        val ready = remote
        if (ready != null) {
            try {
                ready.tap(x, y)
                return true
            } catch (e: RemoteException) {
                remote = null
                // Delivery is uncertain. Never replay a failed transaction.
                main.post { bindIfAuthorized() }
                return false
            }
        }
        if (!runCatching { authorized() }.getOrDefault(false)) return false
        val window = service.rootInActiveWindow?.windowId ?: return false
        val deadline = SystemClock.uptimeMillis() + 1200
        main.post {
            if (closed) return@post
            val deliver = {
                if (SystemClock.uptimeMillis() <= deadline && service.rootInActiveWindow?.windowId == window) {
                    try { remote?.tap(x, y) } catch (e: RemoteException) { remote = null }
                }
                Unit
            }
            if (remote != null) deliver() else {
                pending = deliver
                bindIfAuthorized()
            }
        }
        return true
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (closed) return
        remote = ITvTapService.Stub.asInterface(binder)
        pending?.invoke()
        pending = null
    }

    override fun onServiceDisconnected(name: ComponentName) {
        remote = null
        pending = null
        lastBind = -5000L
    }

    fun close() {
        closed = true
        pending = null
        main.removeCallbacksAndMessages(null)
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(died)
        if (lastBind >= 0 && Shizuku.pingBinder()) {
            runCatching { Shizuku.unbindUserService(args, this, true) }
        }
        remote = null
    }
}
