package eu.domob.heliodos

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MINUTES_PER_DAY = 1440
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_DAY = 86_400_000L

/** Wires up the custom slider's progress callback. */
private fun TimeSlider.setOnUserProgressListener(listener: (Int) -> Unit) {
    onUserChangedProgress = listener
}

/**
 * Bottom-of-screen time selection bar: shows the date/time the overlay
 * corresponds to, a live/jump-to-now toggle, day and week shift buttons,
 * and a slider for choosing the time of the displayed day.
 */
class TimeControlBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    /** Invoked after the user changed the time selection (slider, shift buttons, live toggle). */
    var onTimeSelectionChanged: (() -> Unit)? = null

    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(context) }
    private val handler = Handler(Looper.getMainLooper())
    private val display: TextView
    private val liveButton: ImageButton
    private val slider: TimeSlider

    private val formatter: DateTimeFormatter by lazy {
        DateTimeFormatter.ofPattern(
            context.getString(R.string.time_display_format),
            Locale.getDefault()
        )
    }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        LayoutInflater.from(context).inflate(R.layout.time_control_bar, this, true)

        display = findViewById(R.id.timeDisplay)
        liveButton = findViewById(R.id.liveButton)
        slider = findViewById(R.id.timeSlider)
        slider.max = MINUTES_PER_DAY - 1
        updateLiveButton()
        slider.setOnUserProgressListener { progress ->
            val time = dayStartMillis() + progress * MILLIS_PER_MINUTE
            prefs.edit()
                .putBoolean("use_current_time", false)
                .putLong("manual_timestamp", time)
                .apply()
            onTimeSelectionChanged?.invoke()
            refresh()
        }

        findViewById<View>(R.id.minusWeekButton).setOnClickListener {
            shiftTime(-7 * MILLIS_PER_DAY)
        }
        findViewById<View>(R.id.minusDayButton).setOnClickListener {
            shiftTime(-MILLIS_PER_DAY)
        }
        findViewById<View>(R.id.plusDayButton).setOnClickListener {
            shiftTime(MILLIS_PER_DAY)
        }
        findViewById<View>(R.id.plusWeekButton).setOnClickListener {
            shiftTime(7 * MILLIS_PER_DAY)
        }
        liveButton.setOnClickListener {
            val newLiveValue = !isLive()
            prefs.edit().putBoolean("use_current_time", newLiveValue).apply()
            onTimeSelectionChanged?.invoke()
            refresh()
        }
    }

    private fun isLive(): Boolean {
        return prefs.getBoolean("use_current_time", true)
    }

    private fun displayedTime(): Long {
        return if (isLive()) {
            System.currentTimeMillis()
        } else {
            prefs.getLong("manual_timestamp", System.currentTimeMillis())
        }
    }

    private fun dayStartMillis(): Long {
        val local = Instant.ofEpochMilli(displayedTime()).atZone(ZoneId.systemDefault())
        return local.toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun shiftTime(deltaMillis: Long) {
        val newTime = displayedTime() + deltaMillis
        prefs.edit()
            .putBoolean("use_current_time", false)
            .putLong("manual_timestamp", newTime)
            .apply()
        onTimeSelectionChanged?.invoke()
        refresh()
    }

    private fun updateLiveButton() {
        liveButton.setImageResource(
            if (isLive()) R.drawable.ic_current_time else R.drawable.ic_manual_time
        )
    }

    private fun refresh() {
        val local = Instant.ofEpochMilli(displayedTime()).atZone(ZoneId.systemDefault())
        display.text = formatter.format(local)
        slider.progress = local.hour * 60 + local.minute
        updateLiveButton()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            refresh()
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        } else {
            handler.removeCallbacks(ticker)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) {
            refresh()
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }
}