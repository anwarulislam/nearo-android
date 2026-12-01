// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.os.Bundle
import org.kde.kdeconnect.helpers.DeviceHelper
import rikka.shizuku.ShizukuProvider

class TvTapProvider : ShizukuProvider() {
    override fun onCreate(): Boolean = DeviceHelper.isTv && super.onCreate()

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        if (DeviceHelper.isTv) super.call(method, arg, extras) else null
}
