package com.shivamnotmee.ks.gestures

import kotlin.math.abs

enum class SwipeGesture {
    NONE,
    UP,
    UP_HOLD,
    DOWN,
    LEFT,
    RIGHT
}

object GestureMath {

    fun classifySwipe(
        dx: Float,
        dy: Float,
        durationMs: Long,
        minDistancePx: Float,
        holdThresholdMs: Long = 260L
    ): SwipeGesture {
        if (!dx.isFinite() || !dy.isFinite() || !minDistancePx.isFinite() || minDistancePx <= 0f) {
            return SwipeGesture.NONE
        }
        val absX = abs(dx)
        val absY = abs(dy)
        if (absX < minDistancePx && absY < minDistancePx) {
            return SwipeGesture.NONE
        }
        return if (absY >= absX) {
            if (dy < 0f) {
                if (durationMs >= holdThresholdMs) SwipeGesture.UP_HOLD else SwipeGesture.UP
            } else {
                SwipeGesture.DOWN
            }
        } else {
            if (dx < 0f) SwipeGesture.LEFT else SwipeGesture.RIGHT
        }
    }
}
