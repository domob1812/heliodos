package eu.domob.heliodos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Minimal horizontal slider with a large touch area: the whole view height
 * responds to drag, and the thumb follows the touch position.
 */
class TimeSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var max: Int = 1439
        set(value) {
            field = value.coerceAtLeast(0)
            invalidate()
        }

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, max)
            invalidate()
        }

    /** Invoked when the user drags the thumb. */
    var onUserChangedProgress: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density

    private val paintTrack = Paint().apply {
        color = 0x66FFFFFF.toInt()
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val paintProgress = Paint().apply {
        color = 0x99FFFFFF.toInt()
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val paintThumb = Paint().apply {
        color = 0xFFFFFFFF.toInt()
        isAntiAlias = true
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()

        canvas.drawLine(left, cy, right, cy, paintTrack)
        if (max > 0) {
            val thumbX = left + (right - left) * (progress.toFloat() / max)
            canvas.drawLine(left, cy, thumbX, cy, paintProgress)
            canvas.drawCircle(thumbX, cy, 8f * density, paintThumb)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val trackWidth = width - paddingLeft - paddingRight
                if (trackWidth > 0) {
                    val fraction = (event.x - paddingLeft).toFloat() / trackWidth
                    progress = (fraction * max).roundToInt().coerceIn(0, max)
                    onUserChangedProgress?.invoke(progress)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                performClick()
                return true
            }
            else -> return super.onTouchEvent(event)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}