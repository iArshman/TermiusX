package com.termiusx.ui.theme

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import kotlin.coroutines.cancellation.CancellationException

/**
 * Material 3 Expressive spring motion token system.
 * Spatial springs move position/size/shape (controlled overshoot);
 * Effects springs animate colour/opacity (dampingRatio = 1.0f, never bounce).
 */
object TermiVaultMotion {
    fun <T> spatialFast(standard: Boolean = false): FiniteAnimationSpec<T> =
        spring(dampingRatio = if (standard) 0.9f else 0.72f, stiffness = if (standard) 1400f else 800f)

    fun <T> spatialDefault(standard: Boolean = false): FiniteAnimationSpec<T> =
        spring(dampingRatio = if (standard) 0.9f else 0.8f, stiffness = if (standard) 700f else 380f)

    fun <T> spatialSlow(standard: Boolean = false): FiniteAnimationSpec<T> =
        spring(dampingRatio = if (standard) 0.9f else 0.8f, stiffness = if (standard) 300f else 200f)

    fun <T> effectsFast(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 3800f)

    fun <T> effectsDefault(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 1600f)

    fun <T> effectsSlow(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 800f)
}

/** Semantic M3 Expressive haptic events — reserve for detents, starts, stops, and confirmations. */
enum class ExpressiveHaptic {
    Tick,
    Tap,
    Confirm,
    Reject,
    LongPress,
    Start,
    Stop
}

fun View.expressiveHaptic(kind: ExpressiveHaptic) {
    val r = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    val constant = when (kind) {
        ExpressiveHaptic.Tick -> HapticFeedbackConstants.CLOCK_TICK
        ExpressiveHaptic.Tap -> HapticFeedbackConstants.KEYBOARD_TAP
        ExpressiveHaptic.LongPress -> HapticFeedbackConstants.LONG_PRESS
        ExpressiveHaptic.Confirm -> if (r) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
        ExpressiveHaptic.Reject -> if (r) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        ExpressiveHaptic.Start -> if (r) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.KEYBOARD_TAP
        ExpressiveHaptic.Stop -> if (r) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.KEYBOARD_TAP
    }
    performHapticFeedback(constant)
}

@Composable
fun rememberHaptics(): (ExpressiveHaptic) -> Unit {
    val view = LocalView.current
    return remember(view) { { kind -> view.expressiveHaptic(kind) } }
}

/**
 * M3 Expressive corner-radius shape morph on press: pills and cards tighten their corners
 * cleanly when pressed and spring back on release; disabled under system Reduce Motion.
 */
@Composable
fun rememberPressMorphRadius(
    interactionSource: InteractionSource,
    restRadius: Dp,
    pressedRadius: Dp
): Dp {
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = rememberReducedMotion()
    val target = if (pressed && !reducedMotion) pressedRadius else restRadius
    val animated by animateDpAsState(
        targetValue = target,
        animationSpec = if (reducedMotion) tween(0) else TermiVaultMotion.spatialFast(),
        label = "press_morph_radius"
    )
    return animated
}

/**
 * Short squash-and-settle pulse whenever [key] changes (skips initial composition and reduced motion).
 */
@Composable
fun Modifier.statePulse(key: Any?, squash: Float = 0.96f): Modifier {
    val scale = remember { Animatable(1f) }
    val reduced = rememberReducedMotion()
    val first = remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        if (first.value) {
            first.value = false
            return@LaunchedEffect
        }
        if (reduced) return@LaunchedEffect
        scale.snapTo(squash)
        scale.animateTo(1f, TermiVaultMotion.spatialDefault())
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/**
 * Follows Android's system predictive back gesture while [enabled].
 * Cancelling springs back to 0; completing invokes [onBack].
 */
@Composable
fun rememberPredictiveBackProgress(
    enabled: Boolean,
    onBack: () -> Unit
): Animatable<Float, AnimationVector1D> {
    val progress = remember { Animatable(0f) }
    val currentOnBack by rememberUpdatedState(onBack)
    val reduced = rememberReducedMotion()
    LaunchedEffect(enabled) { if (enabled) progress.snapTo(0f) }
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            events.collect { event ->
                progress.snapTo(if (reduced) 0f else event.progress)
            }
            currentOnBack()
        } catch (_: CancellationException) {
            progress.animateTo(0f, TermiVaultMotion.spatialFast())
        }
    }
    return progress
}

/** Shrinks, nudges, and rounds a full-screen overlay panel during Android's predictive back gesture. */
fun Modifier.predictiveBack(progress: Float, cornerRadius: Dp = 28.dp): Modifier = graphicsLayer {
    if (progress <= 0.001f) return@graphicsLayer
    val scale = 1f - 0.09f * progress
    scaleX = scale
    scaleY = scale
    translationX = 10.dp.toPx() * progress
    shape = RoundedCornerShape(lerp(0.dp, cornerRadius, progress))
    clip = true
}

private class RollDirection(var last: String, var dir: Int)

/**
 * M3 Expressive tabular rolling digits for live hero telemetry values (CPU %, RAM %).
 * Increasing values roll up, decreasing values roll down; fades cleanly under Reduce Motion.
 */
@Composable
fun DigitRoll(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    contentDescription: String = text,
    staggerMillis: Int = 24
) {
    val holder = remember { RollDirection(text, 1) }
    val dir = remember(text) {
        val a = holder.last.filter(Char::isDigit).toLongOrNull()
        val b = text.filter(Char::isDigit).toLongOrNull()
        holder.dir = if (a == null || b == null || b >= a) 1 else -1
        holder.last = text
        holder.dir
    }
    val reduced = rememberReducedMotion()
    val spatial = remember { TermiVaultMotion.spatialDefault<IntOffset>(standard = true) }
    val effects = remember { TermiVaultMotion.effectsDefault<Float>() }
    Row(modifier.clearAndSetSemantics { this.contentDescription = contentDescription }) {
        text.forEachIndexed { index, char ->
            val fromRight = text.length - 1 - index
            key(fromRight) {
                AnimatedContent(
                    targetState = char,
                    transitionSpec = {
                        val delayMs = fromRight * staggerMillis
                        val transform = if (reduced) {
                            fadeIn(effects) togetherWith fadeOut(effects)
                        } else {
                            (slideInVertically(spatial) { h -> h * dir } + fadeIn(tween(80, delayMs))) togetherWith
                                (slideOutVertically(tween(150, delayMs, FastOutSlowInEasing)) { h -> -h * dir } +
                                    fadeOut(tween(100, delayMs)))
                        }
                        transform using SizeTransform(clip = true)
                    },
                    label = "digitRoll"
                ) { c ->
                    Text(text = c.toString(), style = style, color = color)
                }
            }
        }
    }
}
