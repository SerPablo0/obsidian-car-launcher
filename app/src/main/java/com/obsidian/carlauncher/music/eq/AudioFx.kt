package com.obsidian.carlauncher.music.eq

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Applies [EqSettings] to Obsidian Music's audio session.
 *
 * DynamicsProcessing (Android 9+) gives a real ten-band equalizer plus per-channel input gain
 * (preamp, balance) and a limiter. A head unit without it falls back to the platform's basic
 * Equalizer, usually five bands, with the ten-band curve interpolated onto them.
 */
object AudioFx {

    private const val CHANNELS = 2
    private const val FRAME_MS = 10f
    /** How far the far side drops at full balance: low enough to be gone in a car. */
    private const val BALANCE_RANGE_DB = 40f
    private const val LIMITER_ATTACK_MS = 1f
    private const val LIMITER_RELEASE_MS = 60f
    private const val LIMITER_RATIO = 10f
    private const val LIMITER_THRESHOLD_DB = -1f

    /**
     * Each band reaches up to halfway (on a log scale) to the next centre; the last one goes to
     * the top of hearing. DynamicsProcessing bands are defined by their upper cutoff.
     */
    private val CUTOFFS = FloatArray(EqSettings.BANDS) { i ->
        if (i + 1 < EqSettings.BANDS) sqrt(EqSettings.FREQUENCIES[i] * EqSettings.FREQUENCIES[i + 1]) else 20_000f
    }

    private var session = 0
    private var dynamics: DynamicsProcessing? = null
    private var basic: Equalizer? = null

    /** False when only the basic equalizer is available: no preamp, balance or limiter then. */
    val fullFeatured: Boolean get() = dynamics != null || basic == null

    /** Attaches to the player's session, once per session, and applies the saved settings. */
    fun attach(context: Context, audioSession: Int) {
        EqSettings.load(context)
        if (audioSession == session && (dynamics != null || basic != null)) {
            apply()
            return
        }
        release()
        session = audioSession
        dynamics = try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, CHANNELS,
                true, EqSettings.BANDS, // pre-EQ: the ten bands
                false, 0, // multiband compressor: unused
                false, 0, // post-EQ: unused
                true, // limiter
            ).setPreferredFrameDuration(FRAME_MS).build()
            DynamicsProcessing(0, audioSession, config)
        } catch (e: RuntimeException) {
            null
        }
        if (dynamics == null) {
            basic = try {
                Equalizer(0, audioSession)
            } catch (e: RuntimeException) {
                null
            }
        }
        apply()
    }

    /** Pushes every setting; call after any change but a band being dragged. */
    fun apply() {
        try {
            dynamics?.let(::applyDynamics)
            basic?.let(::applyBasic)
        } catch (e: RuntimeException) {
            // The effect died with its session (player released); the next attach rebuilds it.
        }
    }

    /** Cheaper update while a single band is dragged. */
    fun applyBand(band: Int) {
        val effect = dynamics ?: return apply()
        try {
            if (!EqSettings.enabled) return
            effect.setPreEqBandAllChannelsTo(band, DynamicsProcessing.EqBand(true, CUTOFFS[band], EqSettings.gains[band]))
            applyGain(effect)
        } catch (e: RuntimeException) {
            // As in apply().
        }
    }

    /** Cheaper update while preamp or balance is dragged. */
    fun applyLevels() {
        val effect = dynamics ?: return
        try {
            if (EqSettings.enabled) applyGain(effect)
        } catch (e: RuntimeException) {
            // As in apply().
        }
    }

    private fun applyDynamics(effect: DynamicsProcessing) {
        effect.enabled = EqSettings.enabled
        if (!EqSettings.enabled) return
        val eq = DynamicsProcessing.Eq(true, true, EqSettings.BANDS)
        for (band in 0 until EqSettings.BANDS) {
            eq.setBand(band, DynamicsProcessing.EqBand(true, CUTOFFS[band], EqSettings.gains[band]))
        }
        effect.setPreEqAllChannelsTo(eq)
        effect.setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true, EqSettings.protection, 0,
                LIMITER_ATTACK_MS, LIMITER_RELEASE_MS, LIMITER_RATIO, LIMITER_THRESHOLD_DB, 0f,
            ),
        )
        applyGain(effect)
    }

    /**
     * Preamp and balance as per-channel input gain. With protection on, the highest boost is
     * taken off first, so a curve that lifts the bass by 8 dB cannot push the signal into
     * clipping; the driver turns the volume up instead, and the limiter catches what is left.
     */
    private fun applyGain(effect: DynamicsProcessing) {
        val headroom = if (EqSettings.protection) (EqSettings.gains.maxOrNull() ?: 0f).coerceAtLeast(0f) else 0f
        val base = EqSettings.preampDb - headroom
        val balance = EqSettings.balance
        effect.setInputGainbyChannel(0, base - BALANCE_RANGE_DB * balance.coerceAtLeast(0f))
        effect.setInputGainbyChannel(1, base - BALANCE_RANGE_DB * (-balance).coerceAtLeast(0f))
    }

    private fun applyBasic(effect: Equalizer) {
        effect.enabled = EqSettings.enabled
        if (!EqSettings.enabled) return
        val range = effect.bandLevelRange
        for (band in 0 until effect.numberOfBands) {
            val centreHz = effect.getCenterFreq(band.toShort()) / 1000f
            val millibels = (gainAt(centreHz) * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt())
            effect.setBandLevel(band.toShort(), millibels.toShort())
        }
    }

    /** The ten-band curve read at any frequency, straight lines between centres on a log scale. */
    private fun gainAt(hz: Float): Float {
        val f = EqSettings.FREQUENCIES
        val g = EqSettings.gains
        if (hz <= f.first()) return g.first()
        if (hz >= f.last()) return g.last()
        val upper = f.indexOfFirst { it >= hz }
        val t = ln(hz / f[upper - 1]) / ln(f[upper] / f[upper - 1])
        return g[upper - 1] + (g[upper] - g[upper - 1]) * t
    }

    private fun release() {
        dynamics?.release()
        basic?.release()
        dynamics = null
        basic = null
    }
}
