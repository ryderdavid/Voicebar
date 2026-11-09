package com.ryderdavid.voicebar

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.View

/**
 * Feel beyond the system's one-shot clicks: a soft buzz that lasts while something is held at a
 * threshold, and a firm thunk when it's confirmed. Played as touch feedback, so the phone's own
 * touch-vibration setting and strength apply, and nothing plays when it's off.
 */
object Haptics {
    private fun vibrator(c: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) (c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    private fun on(v: View) = v.isHapticFeedbackEnabled &&
        runCatching { Settings.System.getInt(v.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0 }.getOrDefault(true)

    private fun play(v: View, effect: VibrationEffect) {
        if (!on(v)) return
        val vib = vibrator(v.context)?.takeIf { it.hasVibrator() } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) vib.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else @Suppress("DEPRECATION") vib.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }

    /** A soft, steady buzz until [stop] (or another effect) ends it. */
    fun buzz(v: View) {
        val vib = vibrator(v.context) ?: return
        play(v, if (vib.hasAmplitudeControl())
            VibrationEffect.createWaveform(longArrayOf(0, BUZZ_MS), intArrayOf(0, BUZZ_AMPLITUDE), 1)
        else
            // no amplitude control: a light flutter of short pulses instead of a full-strength hum
            VibrationEffect.createWaveform(longArrayOf(0, 8, 40), 1))
    }

    /** One short, firm thunk (it also ends a [buzz]). */
    fun thunk(v: View) {
        val vib = vibrator(v.context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 31 && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f).compose()
            Build.VERSION.SDK_INT >= 30 && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f).compose()
            Build.VERSION.SDK_INT >= 29 -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        vib.cancel()
        play(v, effect)
    }

    fun stop(v: View) { runCatching { vibrator(v.context)?.cancel() } }

    /** The buzz's strength out of 255: felt, not loud. */
    private const val BUZZ_AMPLITUDE = 45
    /** One segment of the steady buzz (it repeats). */
    private const val BUZZ_MS = 1000L
}
