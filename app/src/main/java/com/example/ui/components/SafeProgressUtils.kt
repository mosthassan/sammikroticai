package com.example.ui.components

/**
 * Converts any Float into a finite progress value strictly within [0f, 1f],
 * safe for Jetpack Compose LinearProgressIndicator, CircularProgressIndicator,
 * and ProgressBarRangeInfo (unlike Float.coerceIn, NaN and Infinity map to 0f).
 */
fun Float.toSafeProgress(): Float = when {
    !isFinite() -> 0f
    this < 0f -> 0f
    this > 1f -> 1f
    else -> this
}

/**
 * Computes a finite ratio (used / total) clamped to [0f, 1f].
 * Returns 0f when total <= 0f or either input is NaN/Infinite.
 */
fun safeProgressRatio(used: Float, total: Float): Float {
    if (!used.isFinite() || !total.isFinite() || total <= 0f) return 0f
    return (used / total).toSafeProgress()
}

/**
 * Integer overload computing a finite ratio (used / total) clamped to [0f, 1f].
 */
fun safeProgressRatio(used: Int, total: Int): Float {
    if (total <= 0) return 0f
    return safeProgressRatio(used.toFloat(), total.toFloat())
}
