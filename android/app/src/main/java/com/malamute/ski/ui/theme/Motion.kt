package com.malamute.ski.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

fun isReduceMotionEnabled(context: Context): Boolean = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1.0f
    ) == 0f
} catch (_: Throwable) {
    false
}

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember(context) { mutableStateOf(isReduceMotionEnabled(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = isReduceMotionEnabled(context)
            }
        }
        runCatching {
            resolver.registerContentObserver(uri, false, observer)
        }
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return reduced
}

fun durationMs(baseMs: Int, reduceMotion: Boolean): Int = if (reduceMotion) 0 else baseMs

/**
 * Shared Dolomiti Alpenglow motion tokens for crisp, interruptible state transitions
 * tuned for outdoor glove checks (fast exits, purposeful entrances, zero spring bounce).
 */
object MalamuteMotion {
    val StandardEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val ExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    const val STATE_SWAP_ENTER_MS = 180
    const val STATE_SWAP_EXIT_MS = 140
    const val SHEET_ENTER_MS = 200
    const val SHEET_EXIT_MS = 150
    const val CAMERA_EASE_MS = 260
    const val PRESS_FEEDBACK_MS = 90
    const val PRESS_SCALE = 0.96f

    fun isReduceMotionEnabled(context: Context): Boolean =
        com.malamute.ski.ui.theme.isReduceMotionEnabled(context)

    @Composable
    fun rememberReduceMotion(): Boolean =
        com.malamute.ski.ui.theme.rememberReduceMotion()

    fun durationMs(baseMs: Int, reduceMotion: Boolean): Int =
        com.malamute.ski.ui.theme.durationMs(baseMs, reduceMotion)

    fun topChromeEnter(reduceMotion: Boolean = false): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) +
            slideInVertically(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) { -it / 4 }
    }

    fun topChromeExit(reduceMotion: Boolean = false): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) +
            slideOutVertically(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) { -it / 5 }
    }

    fun bottomChromeEnter(reduceMotion: Boolean = false): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) +
            slideInVertically(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) { it / 4 }
    }

    fun bottomChromeExit(reduceMotion: Boolean = false): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) +
            slideOutVertically(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) { it / 5 }
    }

    fun sheetEnter(reduceMotion: Boolean = false): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(SHEET_ENTER_MS, easing = StandardEasing)) +
            slideInVertically(tween(SHEET_ENTER_MS, easing = StandardEasing)) { it / 3 }
    }

    fun sheetExit(reduceMotion: Boolean = false): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(SHEET_EXIT_MS, easing = ExitEasing)) +
            slideOutVertically(tween(SHEET_EXIT_MS, easing = ExitEasing)) { it / 3 }
    }

    fun overlayEnter(
        durationMs: Int = STATE_SWAP_ENTER_MS,
        reduceMotion: Boolean = false
    ): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(durationMs, easing = StandardEasing)) +
            slideInVertically(tween(durationMs, easing = StandardEasing)) { it / 16 }
    }

    fun overlayExit(
        durationMs: Int = STATE_SWAP_EXIT_MS,
        reduceMotion: Boolean = false
    ): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(durationMs, easing = ExitEasing)) +
            slideOutVertically(tween(durationMs, easing = ExitEasing)) { it / 20 }
    }

    fun fabEnter(reduceMotion: Boolean = false): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) +
            scaleIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing), initialScale = 0.86f)
    }

    fun fabExit(reduceMotion: Boolean = false): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) +
            scaleOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing), targetScale = 0.86f)
    }

    fun snackbarEnter(reduceMotion: Boolean = false): EnterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) +
            slideInVertically(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) { it / 3 }
    }

    fun snackbarExit(reduceMotion: Boolean = false): ExitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) +
            slideOutVertically(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)) { it / 3 }
    }

    fun bannerSwapSpec(reduceMotion: Boolean = false): ContentTransform = if (reduceMotion) {
        ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = ExitTransition.None,
            sizeTransform = SizeTransform(clip = false) { _, _ -> tween(0) }
        )
    } else {
        ContentTransform(
            targetContentEnter = fadeIn(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) +
                slideInVertically(tween(STATE_SWAP_ENTER_MS, easing = StandardEasing)) { -it / 8 },
            initialContentExit = fadeOut(tween(STATE_SWAP_EXIT_MS, easing = ExitEasing)),
            sizeTransform = SizeTransform(clip = false)
        )
    }
}
