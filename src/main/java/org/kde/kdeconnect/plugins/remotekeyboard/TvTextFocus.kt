// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.remotekeyboard

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID

/** Shares only changes of editor identity, and only with active Remote input sessions. */
internal class TvTextFocus(private val service: AccessibilityService) {
    private data class Watch(val session: String, val send: (String) -> Unit)
    private val watchers = mutableMapOf<RemoteKeyboardPlugin, Watch>()
    private val main = Handler(Looper.getMainLooper())
    // Keep only identity between sessions. A node snapshot can contain the text being edited.
    private data class Field(val window: Int, val owner: String?, val node: Int? = null, val editorId: Int? = null)
    private var field: Field? = null
    private var token = ""
    private var scheduled = false
    private val refresh = Runnable {
        scheduled = false
        if (watchers.isNotEmpty() && updateField()) watchers.values.forEach { it.send(token) }
    }

    fun watch(peer: RemoteKeyboardPlugin, session: String, send: (String) -> Unit) = main.post {
        watchers.remove(peer)
        if (updateField()) watchers.values.forEach { it.send(token) }
        watchers[peer] = Watch(session, send)
        send(token)
    }

    fun remove(peer: RemoteKeyboardPlugin, session: String? = null) = main.post {
        if (session == null || watchers[peer]?.session == session) watchers.remove(peer)
    }

    fun changed() {
        if (watchers.isEmpty() || scheduled) return
        scheduled = true
        main.postDelayed(refresh, 60)
    }

    private fun updateField(): Boolean {
        val root = service.rootInActiveWindow
        val node = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val editor = if (Build.VERSION.SDK_INT >= 34) service.inputMethod?.currentInputEditorInfo else null
        val current = when {
            node?.isEditable == true -> Field(node.windowId, node.packageName?.toString(), node = node.hashCode())
            editor != null && root != null && editor.packageName == root.packageName?.toString() &&
                editor.inputType != InputType.TYPE_NULL -> Field(root.windowId, editor.packageName, editorId = editor.fieldId)
            else -> null
        }
        if (current == field) return false
        field = current
        token = if (current == null) "" else UUID.randomUUID().toString()
        return true
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        watchers.clear()
        field = null
    }
}
