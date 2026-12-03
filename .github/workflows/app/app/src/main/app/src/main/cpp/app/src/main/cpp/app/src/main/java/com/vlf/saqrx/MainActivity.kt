package com.vlf.saqrx

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.math.log10

class MainActivity : AppCompatActivity() {

    companion object {
        init { System.loadLibrary("saqrx") }
    }

    external fun nativeStart(deviceId: Int): Boolean
    external fun nativeStop()
    external fun nativeSetFreq(freq: Double)
    external fun nativeSetBw(bw: Double)
    external fun nativeSetGain(gain: Float)
    external fun nativeGetPeak(): Float

    private var isRunning = false
    private var currentFreq = 17200
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var freqText: TextView
    private lateinit var dbText: TextView
    private lateinit var smeterBar: ProgressBar
    private lateinit var freqSeek: SeekBar
    private lateinit var bw100Btn: Button
    private lateinit var bw800Btn: Button
    private lateinit var startBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121417"))
            setPadding(48, 64, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "SAQ 17.2 kHz"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        statusText = TextView(this).apply {
            text = "Prêt"
            textSize = 14f
            setTextColor(Color.parseColor("#8B949E"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 32)
        }
        root.addView(statusText)

        freqText = TextView(this).apply {
            text = "17200 Hz"
            textSize = 42f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0D0F12"))
            gravity = Gravity.CENTER
            setPadding(24, 32, 24, 32)
        }
        root.addView(freqText)

        dbText = TextView(this).apply {
            text = "SIGNAL : - dB"
            textSize = 13f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, 32, 0, 8)
        }
        root.addView(dbText)

        smeterBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(smeterBar)

        freqSeek = SeekBar(this).apply {
            max = 150
            progress = 70
            setPadding(0, 36, 0, 16)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) updateFreq(16500 + p * 10)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(freqSeek)

        val freqRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 32)
        }
        val minusBtn = Button(this).apply {
            text = "-50 Hz"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { updateFreq(currentFreq - 50) }
        }
        val resetBtn = Button(this).apply {
            text = "17.2 kHz"
            setTextColor(Color.parseColor("#FFAB00"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { updateFreq(17200) }
        }
        val plusBtn = Button(this).apply {
            text = "+50 Hz"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { updateFreq(currentFreq + 50) }
        }
        freqRow.addView(minusBtn); freqRow.addView(resetBtn); freqRow.addView(plusBtn)
        root.addView(freqRow)

        val bwRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 32)
        }
        bw100Btn = Button(this).apply {
            text = "Filtre 100 Hz"
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setBw(100.0) }
        }
        bw800Btn = Button(this).apply {
            text = "Filtre 800 Hz"
            setBackgroundColor(Color.parseColor("#2D333B"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setBw(800.0) }
        }
        bwRow.addView(bw100Btn); bwRow.addView(bw800Btn)
        root.addView(bwRow)

        val gainLabel = TextView(this).apply {
            text = "Gain : 20x"
            setTextColor(Color.WHITE)
        }
        root.addView(gainLabel)

        val gainSeek = SeekBar(this).apply {
            max = 100
            progress = 20
            setPadding(0, 16, 0, 48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val g = p.coerceAtLeast(1)
                    gainLabel.text = "Gain : ${g}x"
                    nativeSetGain(g.toFloat())
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(gainSeek)

        startBtn = Button(this).apply {
            text = "DÉMARRER"
            textSize = 18f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            setPadding(0, 32, 0, 32)
            setOnClickListener { toggleRadio() }
        }
        root.addView(startBtn)

        setContentView(root)
    }

    private fun updateFreq(newFreq: Int) {
        currentFreq = newFreq.coerceIn(16500, 18000)
        freqText.text = "$currentFreq Hz"
        freqSeek.progress = (currentFreq - 16500) / 10
        nativeSetFreq(currentFreq.toDouble())
    }

    private fun setBw(bw: Double) {
        nativeSetBw(bw)
        if (bw == 100.0) {
            bw100Btn.setBackgroundColor(Color.parseColor("#00E676")); bw100Btn.setTextColor(Color.BLACK)
            bw800Btn.setBackgroundColor(Color.parseColor("#2D333B")); bw800Btn.setTextColor(Color.WHITE)
        } else {
            bw800Btn.setBackgroundColor(Color.parseColor("#00E676")); bw800Btn.setTextColor(Color.BLACK)
            bw100Btn.setBackgroundColor(Color.parseColor("#2D333B")); bw100Btn.setTextColor(Color.WHITE)
        }
    }

    private fun findWiredMicId(): Int {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        for (dev in devices) {
            if (dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || dev.type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                return dev.id
            }
        }
        return 0
    }

    private fun toggleRadio() {
        if (isRunning) {
            nativeStop()
            isRunning = false
            startBtn.text = "DÉMARRER"
            startBtn.setBackgroundColor(Color.parseColor("#00E676"))
            statusText.text = "Arrêté"
            smeterBar.progress = 0
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }

        val wiredId = findWiredMicId()
        if (nativeStart(wiredId)) {
            isRunning = true
            startBtn.text = "ARRÊTER"
            startBtn.setBackgroundColor(Color.parseColor("#FF5252"))
            statusText.text = if (wiredId > 0) "Actif (Entrée Jack détectée)" else "Actif (Micro interne)"
            handler.post(meterRunnable)
        } else {
            statusText.text = "Erreur ouverture audio 48 kHz"
        }
    }

    private val meterRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val peak = nativeGetPeak()
            val db = if (peak > 0.000001f) (20.0 * log10(peak.toDouble())).toInt() else -99
            val pct = ((db + 85) * 1.4).toInt().coerceIn(0, 100)
            smeterBar.progress = pct
            dbText.text = "SIGNAL : $db dB"
            handler.postDelayed(this, 60)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isRunning) nativeStop()
    }
}
