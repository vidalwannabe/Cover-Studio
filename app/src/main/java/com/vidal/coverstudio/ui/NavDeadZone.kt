package com.vidal.coverstudio.ui

import android.app.Activity
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.WindowInsets

class NavDeadZone(private val a: Activity) {

    private var blocking = false

    fun swallow(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val h = a.window.decorView.height
            val loc = IntArray(2)
            a.window.decorView.getLocationOnScreen(loc)
            val wy = e.rawY - loc[1]
            blocking = h > 0 && wy >= h - zone()
        }
        val b = blocking
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) blocking = false
        return b
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), a.resources.displayMetrics).toInt()

    @Suppress("DEPRECATION")
    private fun zone(): Int {
        val ins = a.window.decorView.rootWindowInsets
        val nav = when {
            ins == null -> 0
            Build.VERSION.SDK_INT >= 30 -> ins.getInsets(WindowInsets.Type.navigationBars()).bottom
            else -> ins.systemWindowInsetBottom
        }
        return maxOf(nav, dp(16)) + dp(8)
    }
}
