package com.obsidian.carlauncher.music.eq

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The equalizer's state, kept between uses: ten band gains, preamp, balance, speaker
 * protection, the preset last chosen, and the driver's own presets. Main thread only.
 */
object EqSettings {

    /** Centre frequencies of the ten bands, as on a classic 10-band graphic equalizer. */
    val FREQUENCIES = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f)
    const val BANDS = 10
    const val MAX_GAIN_DB = 12f
    const val PREAMP_MIN_DB = -12f
    const val PREAMP_MAX_DB = 6f

    class Preset(val name: String, val gains: FloatArray, val builtIn: Boolean)

    /** Gains in dB for 31 Hz … 16 kHz. */
    val BUILT_IN = listOf(
        Preset("Flat", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), true),
        Preset("Bass Boost", floatArrayOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), true),
        Preset("Deep Bass", floatArrayOf(8f, 7f, 4f, 1f, -1f, -1f, 0f, 0f, 0f, 0f), true),
        Preset("Boombox", floatArrayOf(7f, 6f, 4f, 1f, -1f, -1f, 0f, 2f, 3f, 3f), true),
        Preset("Rock", floatArrayOf(5f, 4f, 2f, -1f, -2f, -1f, 1f, 3f, 4f, 4f), true),
        Preset("Pop", floatArrayOf(-1f, 1f, 3f, 4f, 3f, 1f, 0f, 1f, 2f, 2f), true),
        Preset("Vocal", floatArrayOf(-2f, -2f, -1f, 1f, 3f, 4f, 4f, 3f, 1f, 0f), true),
        Preset("Arabic", floatArrayOf(3f, 3f, 2f, 0f, 1f, 2f, 3f, 2f, 1f, 0f), true),
        Preset("Classical", floatArrayOf(4f, 3f, 2f, 1f, 0f, 0f, 0f, 1f, 2f, 3f), true),
        Preset("Treble", floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f, 6f), true),
        Preset("Loudness", floatArrayOf(6f, 4f, 1f, 0f, -1f, 0f, 1f, 3f, 4f, 5f), true),
    )

    private const val PREFS = "equalizer"
    private const val KEY_STATE = "state"

    var enabled = false
    val gains = FloatArray(BANDS)
    var preampDb = 0f
    /** -1 (left only) … 0 (centre) … 1 (right only). */
    var balance = 0f
    /** Headroom and a limiter, so boosted bass does not clip or distort big speakers. */
    var protection = true
    /** Name of the preset the gains came from; null once a band was moved by hand. */
    var presetName: String? = "Flat"
    val custom = mutableListOf<Preset>()

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STATE, null) ?: return
        try {
            val json = JSONObject(raw)
            enabled = json.optBoolean("enabled", false)
            readGains(json.optJSONArray("gains"))?.copyInto(gains)
            preampDb = json.optDouble("preamp", 0.0).toFloat()
            balance = json.optDouble("balance", 0.0).toFloat()
            protection = json.optBoolean("protection", true)
            presetName = if (json.isNull("preset")) null else json.optString("preset", "Flat")
            val saved = json.optJSONObject("custom")
            saved?.keys()?.forEach { name -> readGains(saved.optJSONArray(name))?.let { custom += Preset(name, it, false) } }
        } catch (e: org.json.JSONException) {
            // A damaged entry starts the equalizer over from flat.
        }
    }

    fun save(context: Context) {
        val json = JSONObject()
            .put("enabled", enabled)
            .put("gains", JSONArray().apply { gains.forEach { put(it.toDouble()) } })
            .put("preamp", preampDb.toDouble())
            .put("balance", balance.toDouble())
            .put("protection", protection)
            .put("preset", presetName ?: JSONObject.NULL)
            .put("custom", JSONObject().apply { custom.forEach { put(it.name, JSONArray().apply { it.gains.forEach { g -> put(g.toDouble()) } }) } })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STATE, json.toString()).apply()
    }

    val presets: List<Preset> get() = BUILT_IN + custom

    fun apply(preset: Preset) {
        preset.gains.copyInto(gains)
        presetName = preset.name
    }

    fun setGain(band: Int, db: Float) {
        gains[band] = db.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)
        presetName = null
    }

    /** Saves the current curve under [name], replacing a preset of the driver's with that name. */
    fun saveAs(name: String) {
        custom.removeAll { it.name == name }
        custom += Preset(name, gains.copyOf(), false)
        presetName = name
    }

    fun delete(preset: Preset) {
        custom.remove(preset)
        if (presetName == preset.name) presetName = null
    }

    fun reset() {
        apply(BUILT_IN.first())
        preampDb = 0f
        balance = 0f
        protection = true
    }

    private fun readGains(array: JSONArray?): FloatArray? {
        if (array == null || array.length() != BANDS) return null
        return FloatArray(BANDS) { array.optDouble(it, 0.0).toFloat().coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) }
    }
}
