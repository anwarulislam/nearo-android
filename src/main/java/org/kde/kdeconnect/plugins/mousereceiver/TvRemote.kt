// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousereceiver

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import java.text.Collator
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kde.kdeconnect.KdeConnectAccessibilityService
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.remotekeyboard.TvKeyChord

internal object TvRemote {
    const val REQUEST = "nearo.tvremote.request"
    const val RESPONSE = "nearo.tvremote.response"
    const val LIST = "apps"
    const val OPEN = "open"
    const val VOLUME_UP = "volumeUp"
    const val VOLUME_DOWN = "volumeDown"
    const val CHANNEL_UP = "channelUp"
    const val CHANNEL_DOWN = "channelDown"

    const val PLAY_PAUSE = "playPause"
    const val REWIND = "rewind"
    const val FAST_FORWARD = "fastForward"
    const val PREVIOUS = "previous"
    const val NEXT = "next"
    const val MUTE = "mute"

    private val mediaKeys = mapOf(
        PLAY_PAUSE to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, REWIND to KeyEvent.KEYCODE_MEDIA_REWIND,
        FAST_FORWARD to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, PREVIOUS to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        NEXT to KeyEvent.KEYCODE_MEDIA_NEXT
    )

    private fun launchers(context: Context): List<Pair<ResolveInfo, String>> {
        val pm = context.packageManager
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
                .filter {
                    val activity = it.activityInfo
                    activity.exported && activity.enabled && (activity.permission == null ||
                        context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED)
                }
                .map { it to category }
        }.distinctBy { it.first.activityInfo.packageName }
    }

    private fun appList(context: Context) = buildJsonArray {
        val pm = context.packageManager
        val collator = Collator.getInstance()
        val labeled = launchers(context).map { (app, _) -> app to app.loadLabel(pm).toString() }
        for ((app, label) in labeled.sortedWith(compareBy(collator) { it.second })) {
            add(buildJsonObject {
                put("package", app.activityInfo.packageName)
                put("name", label)
                val icon = runCatching {
                    val bitmap = app.loadIcon(pm).toBitmap(48, 48, Bitmap.Config.ARGB_8888)
                    val bytes = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                    Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }.getOrNull()
                if (icon != null) put("icon", icon)
            })
        }
    }

    fun reply(service: KdeConnectAccessibilityService?, request: NetworkPacket): NetworkPacket {
        val response = NetworkPacket(RESPONSE)
        response["requestId"] = request.getString("requestId", "")
        if (service == null) return response
        val action = request.getString("action", "")
        response["ok"] = try {
            when (action) {
                LIST -> {
                    response["apps"] = appList(service)
                    true
                }
                OPEN -> {
                    val target = request.getString("package", "")
                    val launcher = launchers(service).firstOrNull { it.first.activityInfo.packageName == target }
                    if (launcher != null) {
                        val (app, category) = launcher
                        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
                            .setComponent(ComponentName(target, app.activityInfo.name))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        service.startActivity(intent)
                    }
                    launcher != null
                }
                CHANNEL_UP, CHANNEL_DOWN -> {
                    val code = if (action == CHANNEL_UP) KeyEvent.KEYCODE_CHANNEL_UP else KeyEvent.KEYCODE_CHANNEL_DOWN
                    service.sendTvKeyChord(TvKeyChord(code, 0))
                }
                in mediaKeys -> {
                    val audio = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val down = KeyEvent(KeyEvent.ACTION_DOWN, mediaKeys.getValue(action))
                    audio.dispatchMediaKeyEvent(down)
                    audio.dispatchMediaKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
                    true
                }
                VOLUME_UP, VOLUME_DOWN, MUTE -> {
                    val (code, adjustment) = when (action) {
                        VOLUME_UP -> KeyEvent.KEYCODE_VOLUME_UP to AudioManager.ADJUST_RAISE
                        VOLUME_DOWN -> KeyEvent.KEYCODE_VOLUME_DOWN to AudioManager.ADJUST_LOWER
                        else -> KeyEvent.KEYCODE_VOLUME_MUTE to AudioManager.ADJUST_TOGGLE_MUTE
                    }
                    if (!service.sendTvKeyChord(TvKeyChord(code, 0))) {
                        val audio = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        if (audio.isVolumeFixed) return response
                        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            adjustment, AudioManager.FLAG_SHOW_UI)
                    }
                    true
                }
                else -> false
            }
        } catch (e: RuntimeException) {
            Log.w("NearoTvRemote", "Unable to handle TV remote action", e)
            false
        }
        return response
    }

}
