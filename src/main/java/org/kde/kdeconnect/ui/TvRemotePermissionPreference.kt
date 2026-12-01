// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.ui

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.preference.Preference
import org.kde.kdeconnect.plugins.mousereceiver.TV_REMOTE_PERMISSION_REQUEST
import org.kde.kdeconnect_tp.R
import rikka.shizuku.Shizuku

internal class TvRemotePermissionPreference(context: Context) : Preference(context) {
    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val died = Shizuku.OnBinderDeadListener { refresh() }
    private val result = Shizuku.OnRequestPermissionResultListener { code, _ ->
        if (code == TV_REMOTE_PERMISSION_REQUEST) refresh()
    }

    init {
        setTitle(R.string.tv_remote_authorize)
        isPersistent = false
    }

    override fun onAttached() {
        super.onAttached()
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(died)
        Shizuku.addRequestPermissionResultListener(result)
        refresh()
    }

    override fun onDetached() {
        Shizuku.removeRequestPermissionResultListener(result)
        Shizuku.removeBinderDeadListener(died)
        Shizuku.removeBinderReceivedListener(received)
        super.onDetached()
    }

    private fun refresh(request: Boolean = false) {
        val message = try {
            when {
                !Shizuku.pingBinder() || Shizuku.isPreV11() -> R.string.tv_remote_permission_start
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> R.string.tv_remote_permission_ready
                Shizuku.shouldShowRequestPermissionRationale() -> R.string.tv_remote_permission_denied
                else -> {
                    if (request) Shizuku.requestPermission(TV_REMOTE_PERMISSION_REQUEST)
                    R.string.tv_remote_permission_request
                }
            }
        } catch (e: RuntimeException) {
            // Shizuku can stop between the availability check and the request.
            Log.w("NearoTvPermission", "Could not reach Shizuku", e)
            R.string.tv_remote_permission_start
        }
        setSummary(message)
    }

    override fun onClick() = refresh(request = true)
}
