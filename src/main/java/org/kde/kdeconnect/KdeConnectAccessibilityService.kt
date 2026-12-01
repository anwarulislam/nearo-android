/*
 * SPDX-FileCopyrightText: 2021 SohnyBohny <sohny.bean@streber24.de>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService
import androidx.core.math.MathUtils.clamp
import org.kde.kdeconnect.plugins.remotekeyboard.TvKeyChord
import org.kde.kdeconnect.plugins.remotekeyboard.TvTextFocus
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.plugins.mousereceiver.TvTapProvider
import org.kde.kdeconnect.plugins.mousereceiver.TvTapConnection
import org.kde.kdeconnect.plugins.inputdevicesreceiver.InputDevicesReceiverPlugin.Cursor
import org.kde.kdeconnect_tp.R
import java.util.ArrayDeque
import java.util.Deque
import kotlin.math.abs
import kotlin.math.sign

open class KdeConnectAccessibilityService : AccessibilityService() {

    // Position of the center of the cursor
    private var x = 0
    private var y = 0

    private lateinit var windowManager : WindowManager

    internal var tvTextFocus: TvTextFocus? = null
        private set
    private var tvTaps: TvTapConnection? = null
    private var cursorView : View? = null
    private val cursorLayout = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_DISMISS_KEYGUARD or LayoutParams.FLAG_NOT_FOCUSABLE
                or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_FULLSCREEN
                or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        // allow cursor to move over status bar on devices having a display cutout
        // https://developer.android.com/guide/topics/display-cutout/#render_content_in_short_edge_cutout_areas
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        gravity = Gravity.LEFT or Gravity.TOP
    }

    private val runHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable {
        cursorView?.visibility = View.GONE
        Log.i("KdeConnectAccessibilityService", "Hiding pointer due to inactivity")
    }

    private var swipeStoke: StrokeDescription? = null
    private var scrollSum = 0.0
    private var scrollingHorizontally = false

    private var cursorHalfWidth = 0
    private var cursorHalfHeight = 0

    private var screenWidth = 0
    private var screenHeight = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService<WindowManager>()!!
        Log.i("KdeConnectAccessibilityService", "created")
    }

    override fun onServiceConnected() {
        cursorView = View.inflate(baseContext, R.layout.mouse_receiver_cursor, null).apply {
            // https://developer.android.com/training/system-ui/navigation.html#behind
            systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            visibility = View.GONE
            // GONE views don't get measured, but we need the size to center the cursor on x/y
            measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            cursorHalfHeight = measuredHeight / 2
            cursorHalfWidth = measuredWidth / 2
        }
        try {
            windowManager.addView(cursorView, cursorLayout)
        } catch (e: WindowManager.BadTokenException) {
            Log.e("KdeConnectAccessibilityService", "Could not add cursor overlay", e)
            cursorView = null
        }

        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay?.getMetrics(displayMetrics)
        x = displayMetrics.widthPixels / 2
        y = displayMetrics.heightPixels / 2

        updateScreenBounds()
        if (DeviceHelper.isTv) {
            tvTextFocus = TvTextFocus(this)
            serviceInfo = serviceInfo.apply {
                eventTypes = eventTypes or AccessibilityEvent.TYPE_VIEW_FOCUSED
            }
        }
        if (TvTapProvider.isSupported(this)) {
            tvTaps = TvTapConnection(this)
        }
        instance = this
        KdeConnect.getInstance().reloadAllDevicePlugins()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateScreenBounds()
    }

    private fun updateScreenBounds() {
        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay?.getRealMetrics(displayMetrics)
        screenWidth = displayMetrics.widthPixels
        screenHeight = displayMetrics.heightPixels
    }

    private fun hideAfter5Seconds() {
        hide(5000)
    }

    fun hide(delayMillis: Int) {
        runHandler.removeCallbacks(hideRunnable)
        runHandler.postDelayed(hideRunnable, delayMillis.toLong())
    }

    fun moveView(dx: Int, dy: Int) {
        x = clamp(x + dx, 0, screenWidth)
        y = clamp(y + dy, 0, screenHeight)

        // Position the cursor view by its top-left corner
        cursorLayout.x = x - cursorHalfWidth
        cursorLayout.y = y - cursorHalfHeight

        // Hack for InputDevicesReceiver
        Cursor.x = x
        Cursor.y = y

        Handler(mainLooper).post {
            try {
                val cursorView = cursorView ?: return@post
                windowManager.updateViewLayout(cursorView, cursorLayout)
                cursorView.visibility = View.VISIBLE
            } catch (e: IllegalArgumentException) {
                e.printStackTrace()
            }
        }
    }

    fun move(dx: Int, dy: Int): Boolean {
        val fromX = x
        val fromY = y

        moveView(dx, dy)

        hideAfter5Seconds()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isSwiping()) {
            return continueSwipe(fromX, fromY)
        }

        return true
    }

    fun setPos(x2: Int, y2: Int): Boolean {
        return move(x2 - x, y2 - y)
    }

    @RequiresApi(api = Build.VERSION_CODES.N)
    fun click(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isSwiping()) {
            return stopSwipe()
        }

        return click(x, y)
    }

    @RequiresApi(api = Build.VERSION_CODES.N)
    fun click(x: Int, y: Int): Boolean {
        if (!DeviceHelper.isTv) return dispatchGesture(createClick(x, y, 1), null, null)
        if (performTvActionAt(x, y, AccessibilityAction.ACTION_CLICK)) return true
        val tapX = x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val tapY = y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        if (tvTaps?.tap(tapX, tapY) == true) return true
        return dispatchGesture(createClick(x, y, ViewConfiguration.getTapTimeout()), null, null)
    }

    @RequiresApi(api = Build.VERSION_CODES.N)
    fun longClick(): Boolean {
        return dispatchGesture(
            createClick(
                x, y,
                ViewConfiguration.getLongPressTimeout()
            ), null, null
        )
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    fun longClickSwipe(): Boolean {
        return if (isSwiping()) {
            stopSwipe()
        } else {
            startSwipe()
        }
    }

    private fun isSwiping(): Boolean {
        return swipeStoke != null
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private fun startSwipe(): Boolean {
        assert(swipeStoke == null)
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        val stroke = StrokeDescription(path, 0, 1, true)
        swipeStoke = stroke
        val builder = GestureDescription.Builder()
        builder.addStroke(stroke)
        runHandler.post { cursorView?.findViewById<ImageView>(R.id.mouse_cursor)?.setImageResource(R.drawable.mouse_pointer_clicked) }
        return dispatchGesture(builder.build(), null, null)
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private fun continueSwipe(fromX: Int, fromY: Int): Boolean {
        val currentStroke = swipeStoke ?: return false
        val path = Path()
        path.moveTo(fromX.toFloat(), fromY.toFloat())
        path.lineTo(x.toFloat(), y.toFloat())
        val nextStroke = currentStroke.continueStroke(path, 0, 5, true)
        swipeStoke = nextStroke
        val builder = GestureDescription.Builder()
        builder.addStroke(nextStroke)
        return dispatchGesture(builder.build(), null, null)
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    fun stopSwipe(): Boolean {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        val stroke = swipeStoke ?: return true
        val finalStroke = stroke.continueStroke(path, 0, 1, false)
        val builder = GestureDescription.Builder()
        builder.addStroke(finalStroke)
        swipeStoke = null
        runHandler.post { cursorView?.findViewById<ImageView>(R.id.mouse_cursor)?.setImageResource(R.drawable.mouse_pointer) }
        return dispatchGesture(builder.build(), null, null)
    }

    internal fun sendTvKeyChord(chord: TvKeyChord): Boolean = tvTaps?.keyChord(chord.keyCode, chord.meta) == true

    fun scroll(dx: Int, dy: Int): Boolean {
        val horizontal = DeviceHelper.isTv && abs(dx) > abs(dy)
        val delta = if (horizontal) dx else dy
        if (delta == 0) return false
        if (horizontal != scrollingHorizontally || sign(delta.toDouble()) != sign(scrollSum)) scrollSum = 0.0
        scrollingHorizontally = horizontal
        scrollSum += delta
        // TV clients also send raw wheel deltas. Phone clients send steps of 500.
        val threshold = if (DeviceHelper.isTv) 32 else 500
        if (abs(scrollSum) < threshold) return false
        scrollSum = 0.0

        val forward = delta > 0
        val generic = if (forward) AccessibilityAction.ACTION_SCROLL_FORWARD else AccessibilityAction.ACTION_SCROLL_BACKWARD
        if (DeviceHelper.isTv) {
            val direction = when {
                horizontal && forward -> AccessibilityAction.ACTION_SCROLL_RIGHT
                horizontal -> AccessibilityAction.ACTION_SCROLL_LEFT
                forward -> AccessibilityAction.ACTION_SCROLL_DOWN
                else -> AccessibilityAction.ACTION_SCROLL_UP
            }
            return performTvActionAt(x, y, direction, generic)
        }
        return findNodeByAction(rootInActiveWindow, generic)?.performAction(generic.id) ?: false
    }

    // A TV control can handle accessibility clicks even when it ignores touchscreen gestures.
    // Start at the visible child under the pointer, then try its enclosing button or scroll view.
    private fun performTvActionAt(x: Int, y: Int, action: AccessibilityAction, scrollFallback: AccessibilityAction? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        val bounds = Rect()
        fun hit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            node.getBoundsInScreen(bounds)
            if (!node.isVisibleToUser || !bounds.contains(x, y)) return null
            for (i in node.childCount - 1 downTo 0) {
                val child = node.getChild(i) ?: continue
                hit(child)?.let { return it }
            }
            return node
        }
        var node = hit(root)
        while (node != null && node.isEnabled) {
            val actions = node.actionList
            if (action in actions && node.performAction(action.id)) return true
            // Older widgets may advertise only forward/back. Respect explicit axis support.
            if (scrollFallback != null && scrollFallback in actions && actions.none { it in directionalScrollActions }
                && node.performAction(scrollFallback.id)) return true
            node = node.parent
        }
        return false
    }

    // https://codelabs.developers.google.com/codelabs/developing-android-a11y-service/#6
    fun findNodeByAction(
        root: AccessibilityNodeInfo?,
        action: AccessibilityNodeInfo.AccessibilityAction
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        val deque: Deque<AccessibilityNodeInfo> = ArrayDeque()
        deque.add(root)
        while (!deque.isEmpty()) {
            val node = deque.removeFirst()
            if (node.actionList.contains(action)) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    deque.addLast(child)
                }
            }
        }
        return null
    }

    override fun onDestroy() {
        tvTextFocus?.close()
        tvTextFocus = null
        tvTaps?.close()
        tvTaps = null
        if (instance === this) {
            instance = null
            KdeConnect.getInstance().reloadAllDevicePlugins()
        }
        runHandler.removeCallbacks(hideRunnable)
        cursorView?.let {
            windowManager.removeView(it)
        }
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod {
        if (!DeviceHelper.isTv) return super.onCreateInputMethod()
        return object : InputMethod(this) {
            override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
                super.onStartInput(attribute, restarting)
                tvTextFocus?.changed()
            }

            override fun onFinishInput() {
                super.onFinishInput()
                tvTextFocus?.changed()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        tvTextFocus?.changed()
    }

    override fun onInterrupt() { }

    companion object {
        private val directionalScrollActions = setOf(
            AccessibilityAction.ACTION_SCROLL_LEFT, AccessibilityAction.ACTION_SCROLL_RIGHT,
            AccessibilityAction.ACTION_SCROLL_UP, AccessibilityAction.ACTION_SCROLL_DOWN
        )
        @Volatile
        var instance: KdeConnectAccessibilityService? = null
            private set

        @RequiresApi(api = Build.VERSION_CODES.N)
        private fun createClick(x: Int, y: Int, duration: Int): GestureDescription {
            val clickPath = Path()
            clickPath.moveTo(x.toFloat(), y.toFloat())
            val clickStroke = StrokeDescription(clickPath, 0, duration.toLong())
            val clickBuilder = GestureDescription.Builder()
            clickBuilder.addStroke(clickStroke)
            return clickBuilder.build()
        }
    }
}
