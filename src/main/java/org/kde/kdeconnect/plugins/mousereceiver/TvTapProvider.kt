// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import org.kde.kdeconnect.helpers.DeviceHelper
import rikka.shizuku.ShizukuProvider

class TvTapProvider : ShizukuProvider() {
    override fun onCreate(): Boolean = isSupported(requireNotNull(context)) && super.onCreate()

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        if (isSupported(requireNotNull(context))) super.call(method, arg, extras) else null

    companion object {
        internal fun isSupported(context: Context): Boolean =
            DeviceHelper.isTv && !context.packageManager.hasSystemFeature(PackageManager.FEATURE_FAKETOUCH)
    }
}
