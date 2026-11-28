package com.chanwit.pdfreader

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout

/** Detects pinch (reports a zoom factor on release) and double tap. */
class PinchLayout(ctx: Context) : FrameLayout(ctx) {
    var onZoom: ((Float) -> Unit)? = null
    var onDouble: (() -> Unit)? = null
    private var cumulative = 1f

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            cumulative = 1f
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            cumulative *= d.scaleFactor
            getChildAt(0)?.apply {
                pivotX = d.focusX
                pivotY = d.focusY
                scaleX = cumulative
                scaleY = cumulative
            }
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) {
            getChildAt(0)?.apply { scaleX = 1f; scaleY = 1f }
            onZoom?.invoke(cumulative)
        }
    })

    private val tapDetector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            onDouble?.invoke()
            return true
        }
    })

    init {
        scaleDetector.isQuickScaleEnabled = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        tapDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }
}
