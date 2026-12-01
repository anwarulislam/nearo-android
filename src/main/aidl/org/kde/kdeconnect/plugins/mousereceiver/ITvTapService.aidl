// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver;

interface ITvTapService {
    oneway void tap(int x, int y) = 1;
    oneway void keyChord(int keyCode, int metaState) = 2;
    void destroy() = 16777114;
}
