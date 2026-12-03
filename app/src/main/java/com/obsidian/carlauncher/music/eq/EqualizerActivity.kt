package com.obsidian.carlauncher.music.eq

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.obsidian.carlauncher.Accent
import com.obsidian.carlauncher.R
import com.obsidian.carlauncher.widget.EqGraphView
import com.obsidian.carlauncher.widget.LineProgressView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Obsidian Music's equalizer screen. Every change is heard at once and kept. */
class EqualizerActivity : Activity() {

    private lateinit var graph: EqGraphView
    private lateinit var presetRow: LinearLayout
    private lateinit var enabled: Switch
    private lateinit var protection: Switch
    private lateinit var preamp: LineProgressView
    private lateinit var preampValue: TextView
    private lateinit var balance: LineProgressView
    private lateinit var balanceValue: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Accent.current(this).theme)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_equalizer)
        EqSettings.load(this)

        graph = findViewById(R.id.eq_graph)
        presetRow = findViewById(R.id.eq_presets)
        enabled = findViewById(R.id.eq_enabled)
        protection = findViewById(R.id.eq_protection)
        preamp = findViewById(R.id.eq_preamp)
        preampValue = findViewById(R.id.eq_preamp_value)
        balance = findViewById(R.id.eq_balance)
        balanceValue = findViewById(R.id.eq_balance_value)

        findViewById<View>(R.id.eq_close).setOnClickListener { finish() }

        graph.maxGain = EqSettings.MAX_GAIN_DB
        graph.labels = EqSettings.FREQUENCIES.map(::bandLabel)
        graph.gains = EqSettings.gains
        graph.onBandChange = { band, gain ->
            EqSettings.setGain(band, gain)
            // Shaping the sound means wanting to hear it.
            if (!EqSettings.enabled) switchOn() else AudioFx.applyBand(band)
            renderPresets()
        }
        graph.onBandDone = { save() }

        enabled.setOnCheckedChangeListener { _, checked ->
            if (checked == EqSettings.enabled) return@setOnCheckedChangeListener
            EqSettings.enabled = checked
            graph.active = checked
            AudioFx.apply()
            save()
        }
        protection.setOnCheckedChangeListener { _, checked ->
            EqSettings.protection = checked
            AudioFx.apply()
            save()
        }

        val density = resources.displayMetrics.density
        for (slider in listOf(preamp, balance)) slider.lineThickness = SLIDER_LINE_DP * density
        preamp.onSeek = { save() }
        preamp.onScrub = { fraction ->
            val range = EqSettings.PREAMP_MAX_DB - EqSettings.PREAMP_MIN_DB
            EqSettings.preampDb = ((EqSettings.PREAMP_MIN_DB + range * fraction) * 2).roundToInt() / 2f
            renderLevels()
            AudioFx.applyLevels()
        }
        balance.onSeek = { save() }
        balance.onScrub = { fraction ->
            val value = fraction * 2 - 1
            // A light pull to the centre, which is where it belongs most of the time.
            EqSettings.balance = if (abs(value) < BALANCE_SNAP) 0f else value
            renderLevels()
            AudioFx.applyLevels()
        }

        findViewById<View>(R.id.eq_save).setOnClickListener { askPresetName() }
        findViewById<View>(R.id.eq_reset).setOnClickListener {
            EqSettings.reset()
            render()
            AudioFx.apply()
            save()
        }
        render()
    }

    private fun render() {
        enabled.isChecked = EqSettings.enabled
        protection.isChecked = EqSettings.protection
        graph.active = EqSettings.enabled
        graph.gains = EqSettings.gains
        renderLevels()
        renderPresets()
        // Known once Obsidian Music has played: a basic equalizer has no preamp, balance or limiter.
        val full = AudioFx.fullFeatured
        findViewById<View>(R.id.eq_controls).visibility = if (full) View.VISIBLE else View.GONE
        findViewById<View>(R.id.eq_basic_note).visibility = if (full) View.GONE else View.VISIBLE
    }

    private fun renderLevels() {
        val range = EqSettings.PREAMP_MAX_DB - EqSettings.PREAMP_MIN_DB
        if (!preamp.isDragging) preamp.fraction = (EqSettings.preampDb - EqSettings.PREAMP_MIN_DB) / range
        preampValue.text = getString(R.string.eq_db, signed(EqSettings.preampDb))
        if (!balance.isDragging) balance.fraction = (EqSettings.balance + 1) / 2
        val percent = (abs(EqSettings.balance) * 100).roundToInt()
        balanceValue.text = when {
            percent == 0 -> getString(R.string.eq_balance_centre)
            EqSettings.balance < 0 -> getString(R.string.eq_balance_left, percent)
            else -> getString(R.string.eq_balance_right, percent)
        }
    }

    private fun renderPresets() {
        presetRow.removeAllViews()
        val density = resources.displayMetrics.density
        val selected = EqSettings.presetName
        if (selected == null) presetRow.addView(chip(getString(R.string.eq_custom), true, density))
        for (preset in EqSettings.presets) {
            presetRow.addView(chip(preset.name, preset.name == selected, density).apply {
                setOnClickListener {
                    EqSettings.apply(preset)
                    graph.gains = EqSettings.gains
                    if (!EqSettings.enabled) switchOn() else AudioFx.apply()
                    renderPresets()
                    save()
                }
                if (!preset.builtIn) setOnLongClickListener {
                    confirmDelete(preset)
                    true
                }
            })
        }
    }

    private fun chip(text: String, selected: Boolean, density: Float) = TextView(this).apply {
        this.text = text
        textSize = 17f
        gravity = Gravity.CENTER
        minHeight = (52 * density).toInt()
        setPadding((22 * density).toInt(), 0, (22 * density).toInt(), 0)
        setBackgroundResource(R.drawable.bg_tile)
        setTextColor(if (selected) Accent.color(this@EqualizerActivity) else getColor(R.color.text_label))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = (10 * density).toInt()
        }
    }

    private fun switchOn() {
        EqSettings.enabled = true
        enabled.isChecked = true
        graph.active = true
        AudioFx.apply()
    }

    private fun askPresetName() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            textSize = 22f
            hint = getString(R.string.eq_save_hint)
        }
        val pad = (24 * resources.displayMetrics.density).toInt()
        val padded = LinearLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.eq_save_title)
            .setView(padded)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                // Built-in names stay the built-in presets.
                if (name.isNotEmpty() && EqSettings.BUILT_IN.none { it.name.equals(name, ignoreCase = true) }) {
                    EqSettings.saveAs(name)
                    renderPresets()
                    save()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(preset: EqSettings.Preset) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.eq_delete_title, preset.name))
            .setPositiveButton(R.string.music_delete) { _, _ ->
                EqSettings.delete(preset)
                renderPresets()
                save()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun save() = EqSettings.save(this)

    private fun signed(db: Float): String {
        val text = if (db % 1f == 0f) db.toInt().toString() else db.toString()
        return if (db > 0) "+$text" else text
    }

    private fun bandLabel(hz: Float) = if (hz >= 1000) "${(hz / 1000).toInt()}k" else hz.toInt().toString()

    private companion object {
        const val SLIDER_LINE_DP = 4
        const val BALANCE_SNAP = 0.06f
    }
}
