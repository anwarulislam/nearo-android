// SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
package org.kde.kdeconnect.plugins.mousepad

import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Base64
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.kde.kdeconnect.NetworkPacket
import org.kde.kdeconnect.plugins.mousereceiver.TvRemote
import org.kde.kdeconnect_tp.R

private enum class Panel { Pad, More, Apps }

@Composable
internal fun TvRemoteControls(plugin: MousePadPlugin, sendKey: (Int) -> Unit) {
    var panel by rememberSaveable(plugin.device.deviceId) { mutableStateOf(Panel.Pad) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val compact = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val height = if (compact) 150.dp else 210.dp
    val extended = plugin.device.supportsPacketType(TvRemote.REQUEST)

    fun action(command: String, pkg: String? = null) {
        scope.launch {
            val reply = plugin.requestTv(command, pkg)
            if (reply?.getBoolean("ok") != true) {
                val message = when {
                    reply == null -> R.string.tv_remote_failed
                    command == TvRemote.OPEN -> R.string.tv_remote_launch_failed
                    command == TvRemote.CHANNEL_UP || command == TvRemote.CHANNEL_DOWN -> R.string.tv_remote_channel_unavailable
                    else -> R.string.tv_remote_failed
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            val gap = 6.dp
            val diameter = minOf(height, maxWidth * .52f)
            val side = (maxWidth - diameter - gap * 2) / 2
            val railWidth = if (compact) maxWidth * .23f else side
            Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (panel) {
                        Panel.Pad -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalAlignment = Alignment.CenterVertically) {
                            MediaColumn(Modifier.weight(1f), transport = true, enabled = extended) { action(it) }
                            Box(Modifier.size(diameter), contentAlignment = Alignment.Center) { DirectionPad(sendKey) }
                        }
                        Panel.More -> MorePanel { action(it) }
                        Panel.Apps -> AppsPanel(plugin) { pkg ->
                            panel = Panel.Pad
                            action(TvRemote.OPEN, pkg)
                        }
                    }
                }
                val rail = Modifier.width(railWidth).fillMaxHeight()
                val keys = listOf(
                    RemoteKey(R.string.bigscreen_back, R.drawable.ic_arrow_back_black_24dp, click = plugin::sendBack),
                    RemoteKey(R.string.tv_remote_more, R.drawable.remote_more, panel == Panel.More, extended) {
                        panel = if (panel == Panel.More) Panel.Pad else Panel.More
                    },
                    RemoteKey(R.string.bigscreen_home, R.drawable.ic_home_black_24dp, click = plugin::sendHome),
                    RemoteKey(R.string.tv_remote_apps, R.drawable.remote_apps, panel == Panel.Apps, extended) {
                        panel = if (panel == Panel.Apps) Panel.Pad else Panel.Apps
                    }
                )
                Column(rail, verticalArrangement = Arrangement.spacedBy(gap)) {
                    for (row in keys.chunked(if (compact) 2 else 1)) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            for (key in row) RemoteButton(key, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private data class RemoteKey(val label: Int, val icon: Int, val selected: Boolean = false,
    val enabled: Boolean = true, val click: () -> Unit)

@Composable
private fun RemoteButton(key: RemoteKey, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = key.click, enabled = key.enabled, modifier = modifier.fillMaxSize(),
        shape = if (key.selected) MaterialTheme.shapes.medium else MaterialTheme.shapes.extraLarge,
        color = if (key.selected) colors.primary else colors.surfaceContainerHigh,
        contentColor = if (key.selected) colors.onPrimary else colors.onSurfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(key.icon), stringResource(key.label), Modifier.size(24.dp))
        }
    }
}

@Composable
private fun MediaColumn(modifier: Modifier, transport: Boolean, enabled: Boolean = true, send: (String) -> Unit) {
    val keys = if (transport) listOf(
        Triple(R.string.tv_remote_rewind, R.drawable.ic_rewind_black, TvRemote.REWIND),
        Triple(R.string.tv_remote_play_pause, R.drawable.remote_play_pause, TvRemote.PLAY_PAUSE),
        Triple(R.string.tv_remote_fast_forward, R.drawable.ic_fast_forward_black, TvRemote.FAST_FORWARD)
    ) else listOf(
        Triple(R.string.tv_remote_previous, R.drawable.ic_previous_black, TvRemote.PREVIOUS),
        Triple(R.string.tv_remote_mute, R.drawable.ic_volume_mute, TvRemote.MUTE),
        Triple(R.string.tv_remote_next, R.drawable.ic_next_black, TvRemote.NEXT)
    )
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, icon, command) in keys) {
            RemoteButton(RemoteKey(label, icon, enabled = enabled) { send(command) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DirectionPad(send: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxHeight().aspectRatio(1f).clip(CircleShape).background(colors.secondaryContainer),
        contentAlignment = Alignment.Center) {
        val edge = maxHeight * .31f
        @Composable fun arrow(alignment: Alignment, rotation: Float, label: Int, code: Int) {
            val description = stringResource(label)
            Box(Modifier.align(alignment).size(edge.coerceAtLeast(48.dp)).clip(CircleShape)
                .clickable(role = Role.Button) { send(code) }.semantics { contentDescription = description },
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(22.dp).rotate(rotation)) {
                    val w = this.size.width
                    val path = Path().apply {
                        moveTo(w * .5f, w * .17f); lineTo(w * .89f, w * .78f); lineTo(w * .11f, w * .78f); close()
                    }
                    drawPath(path, colors.onSecondaryContainer, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                }
            }
        }
        arrow(Alignment.TopCenter, 0f, R.string.bigscreen_up, KeyEvent.KEYCODE_DPAD_UP)
        arrow(Alignment.CenterStart, 270f, R.string.bigscreen_left, KeyEvent.KEYCODE_DPAD_LEFT)
        arrow(Alignment.CenterEnd, 90f, R.string.bigscreen_right, KeyEvent.KEYCODE_DPAD_RIGHT)
        arrow(Alignment.BottomCenter, 180f, R.string.bigscreen_down, KeyEvent.KEYCODE_DPAD_DOWN)
        val select = stringResource(R.string.bigscreen_select)
        Box(Modifier.size(maxHeight * .39f).clip(CircleShape).background(colors.surface)
            .clickable(role = Role.Button) { send(KeyEvent.KEYCODE_ENTER) }.semantics { contentDescription = select },
            contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.tv_remote_ok), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun MorePanel(send: (String) -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Rocker(Modifier.weight(1f), R.string.tv_remote_channel, R.string.tv_remote_channel_up, R.string.tv_remote_channel_down,
            { send(TvRemote.CHANNEL_UP) }, { send(TvRemote.CHANNEL_DOWN) })
        MediaColumn(Modifier.weight(1f), transport = false, send = send)
        Rocker(Modifier.weight(1f), R.string.tv_remote_volume, R.string.tv_remote_volume_up, R.string.tv_remote_volume_down,
            { send(TvRemote.VOLUME_UP) }, { send(TvRemote.VOLUME_DOWN) })
    }
}

@Composable
private fun Rocker(modifier: Modifier, label: Int, up: Int, down: Int, onUp: () -> Unit, onDown: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxHeight().clip(MaterialTheme.shapes.extraLarge).background(colors.primaryContainer),
        horizontalAlignment = Alignment.CenterHorizontally) {
        RockerKey(Modifier.weight(1f), "+", up, onUp)
        Text(stringResource(label), color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center)
        RockerKey(Modifier.weight(1f), "−", down, onDown)
    }
}

@Composable
private fun RockerKey(modifier: Modifier, text: String, label: Int, onClick: () -> Unit) {
    val description = stringResource(label)
    Box(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.headlineSmall)
    }
}

private data class TvApp(val pkg: String, val name: String, val icon: ImageBitmap?)

private fun NetworkPacket.apps(): List<TvApp> = getJsonArray("apps").orEmpty().mapNotNull { entry ->
    val item = entry as? JsonObject ?: return@mapNotNull null
    fun field(name: String) = (item[name] as? JsonPrimitive)?.content
    val pkg = field("package") ?: return@mapNotNull null
    val icon = field("icon")?.takeIf { it.length <= 16384 }?.let { encoded ->
        runCatching {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth in 1..64 && bounds.outHeight in 1..64)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() else null
        }.getOrNull()
    }
    TvApp(pkg, field("name") ?: pkg, icon)
}

@Composable
private fun AppsPanel(plugin: MousePadPlugin, open: (String) -> Unit) {
    var apps by remember { mutableStateOf<List<TvApp>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(plugin, attempt) {
        failed = false
        val reply = plugin.requestTv(TvRemote.LIST)
        if (reply == null || !reply.getBoolean("ok")) failed = true
        else apps = withContext(Dispatchers.Default) { reply.apps() }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center) {
        val items = apps
        when {
            failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.tv_remote_failed), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.tv_remote_retry)) }
            }
            items == null -> CircularProgressIndicator(Modifier.size(28.dp))
            items.isEmpty() -> Text(stringResource(R.string.tv_remote_empty))
            else -> {
                val columns = ((maxWidth - 8.dp) / 74.dp).toInt().coerceAtLeast(2)
                val pages = remember(items, columns) { items.chunked(columns * 2) }
                val pager = rememberPagerState { pages.size }
                Column(Modifier.fillMaxSize().padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalPager(pager, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                        Column(Modifier.fillMaxSize()) {
                            repeat(2) { row ->
                                Row(Modifier.weight(1f)) {
                                    repeat(columns) { col ->
                                        val app = pages[page].getOrNull(row * columns + col)
                                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                            if (app != null) AppTile(app) { open(app.pkg) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (pages.size > 1) Text(stringResource(R.string.tv_remote_page, pager.currentPage + 1, pages.size),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AppTile(app: TvApp, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center) {
            if (app.icon != null) Image(app.icon, null, Modifier.fillMaxSize())
            else Text(app.name.take(1), color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(3.dp))
        Text(app.name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
