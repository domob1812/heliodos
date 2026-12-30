package eu.domob.heliodos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.preference.PreferenceManager
import io.github.cosinekitty.astronomy.Body
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val PATH_POINTS = 50
private const val HORIZON_POINTS = 128
private const val TICK_LENGTH = 30f
private const val TICK_LABEL_GAP = 6f
private const val HOUR_TICK_TANGENT_DELTA_MS = 30_000L
private const val HORIZON_TICK_STEP_DEGREES = 15
private const val HORIZON_TICK_ALTITUDE_DELTA_DEGREES = 1.0
private const val CROSSHAIR_INNER_GAP_DP = 4f
private const val CROSSHAIR_OUTER_RADIUS_DP = 14f
private const val CROSSHAIR_OUTLINE_STROKE_DP = 2.6f
private const val CROSSHAIR_STROKE_DP = 1.2f
private const val CROSSHAIR_LABEL_GAP_DP = 8f
private const val CROSSHAIR_LABEL_PADDING_X_DP = 5f
private const val CROSSHAIR_LABEL_PADDING_Y_DP = 4f
private const val CROSSHAIR_LABEL_LINE_GAP_DP = 2f
private const val CROSSHAIR_LABEL_TEXT_DP = 13f

/**
 * Computes the magnetic (azimuth, altitude) in radians at the view centre.
 *
 * In CameraProjection's symmetric centre-crop pinhole model, the view centre
 * (width/2, height/2) always maps to the camera optical axis (0, 0, 1), i.e.
 * device (0, 0, -1). Since project() rotates world -> device by R^T, rotating
 * back by R gives world = (-R[2], -R[5], -R[8]), matching the drawn paths.
 */
private fun viewCenterDirection(R: FloatArray): BodyPosition.AzimuthAltitude {
    val altitude = asin((-R[8]).toDouble().coerceIn(-1.0, 1.0))
    var azimuth = atan2((-R[2]).toDouble(), (-R[5]).toDouble())
    if (azimuth < 0.0) {
        azimuth += 2.0 * Math.PI
    }
    return BodyPosition.AzimuthAltitude(azimuth, altitude)
}

/** Unit vector for a (magnetic) azimuth/altitude, in the world frame used by [project]. */
private fun azimuthAltitudeToVector(pos: BodyPosition.AzimuthAltitude): DoubleArray =
    doubleArrayOf(
        sin(pos.azimuth) * cos(pos.altitude),
        cos(pos.azimuth) * cos(pos.altitude),
        sin(pos.altitude)
    )

private fun vectorToAzimuthAltitude(v: DoubleArray): BodyPosition.AzimuthAltitude {
    var azimuth = atan2(v[0], v[1])
    if (azimuth < 0.0) azimuth += 2.0 * Math.PI
    return BodyPosition.AzimuthAltitude(azimuth, asin(v[2].coerceIn(-1.0, 1.0)))
}

/** Row-major 3x3 matrix product [a] * [b]. */
private fun multiplyMatrices(a: FloatArray, b: FloatArray): FloatArray {
    val result = FloatArray(9)
    for (row in 0 until 3) {
        for (col in 0 until 3) {
            result[row * 3 + col] = a[row * 3] * b[col] + a[row * 3 + 1] * b[3 + col] +
                a[row * 3 + 2] * b[6 + col]
        }
    }
    return result
}

/** Applies [m] (or its transpose, i.e. its inverse for a rotation) to [v]. */
private fun applyMatrix(m: FloatArray, v: DoubleArray, transpose: Boolean = false): DoubleArray {
    return DoubleArray(3) { row ->
        var sum = 0.0
        for (col in 0 until 3) {
            sum += (if (transpose) m[col * 3 + row] else m[row * 3 + col]).toDouble() * v[col]
        }
        sum
    }
}

/**
 * The smallest rotation taking unit vector [from] to unit vector [to]
 * (Rodrigues' formula; identity when they coincide).
 */
private fun rotationFromTo(from: DoubleArray, to: DoubleArray): FloatArray {
    val cross = doubleArrayOf(
        from[1] * to[2] - from[2] * to[1],
        from[2] * to[0] - from[0] * to[2],
        from[0] * to[1] - from[1] * to[0]
    )
    val dot = from[0] * to[0] + from[1] * to[1] + from[2] * to[2]
    val sinAngle = sqrt(cross[0] * cross[0] + cross[1] * cross[1] + cross[2] * cross[2])
    if (sinAngle < 1e-12) {
        return if (dot > 0.0) {
            floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        } else {
            // Opposite directions: any axis perpendicular to [from] will do.
            val seed = if (abs(from[0]) < 0.9) doubleArrayOf(1.0, 0.0, 0.0)
                       else doubleArrayOf(0.0, 1.0, 0.0)
            val axis = doubleArrayOf(
                from[1] * seed[2] - from[2] * seed[1],
                from[2] * seed[0] - from[0] * seed[2],
                from[0] * seed[1] - from[1] * seed[0]
            )
            val len = sqrt(axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2])
            return rotationFromAxisAngle(
                doubleArrayOf(axis[0] / len, axis[1] / len, axis[2] / len), Math.PI)
        }
    }
    val angle = atan2(sinAngle, dot)
    return rotationFromAxisAngle(
        doubleArrayOf(cross[0] / sinAngle, cross[1] / sinAngle, cross[2] / sinAngle), angle)
}

private fun rotationFromAxisAngle(axis: DoubleArray, angle: Double): FloatArray {
    val c = cos(angle)
    val s = sin(angle)
    val t = 1.0 - c
    val (x, y, z) = axis
    return floatArrayOf(
        (c + x * x * t).toFloat(), (x * y * t - z * s).toFloat(), (x * z * t + y * s).toFloat(),
        (y * x * t + z * s).toFloat(), (c + y * y * t).toFloat(), (y * z * t - x * s).toFloat(),
        (z * x * t - y * s).toFloat(), (z * y * t + x * s).toFloat(), (c + z * z * t).toFloat()
    )
}

private fun normalizeAzimuthDegrees(degrees: Double): Double {
    val wrapped = ((degrees % 360.0) + 360.0) % 360.0
    val roundedTenths = Math.round(wrapped * 10.0) % 3600L
    return roundedTenths / 10.0
}

private fun normalizeZeroDegrees(degrees: Double): Double {
    return if (abs(degrees) < 0.05) 0.0 else degrees
}

/** WCAG relative luminance of a colour (its alpha is ignored). */
private fun relativeLuminance(color: Int): Double {
    fun linearize(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * linearize(Color.red(color)) +
        0.7152 * linearize(Color.green(color)) +
        0.0722 * linearize(Color.blue(color))
}

/**
 * 50%-opaque chip background for tick labels: black or white, whichever has
 * the higher contrast ratio against [textColor]. The text colour itself is
 * left unchanged.
 */
private fun tickLabelChipColor(textColor: Int): Int {
    val luminance = relativeLuminance(textColor)
    val contrastWithBlack = (luminance + 0.05) / 0.05
    val contrastWithWhite = 1.05 / (luminance + 0.05)
    return if (contrastWithBlack >= contrastWithWhite) {
        Color.argb(128, 0, 0, 0)
    } else {
        Color.argb(128, 255, 255, 255)
    }
}

class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var cameraFeedView: CameraFeedView? = null
    private var rotationMatrix: FloatArray? = null
    private var bodyPositionSun: BodyPosition? = null
    private var bodyPositionMoon: BodyPosition? = null
    private var referenceTime: Long = 0
    private var observerLatitude: Double = 0.0
    private var magneticDeclinationRad: Double? = null

    /**
     * Sensor correction as a rotation of the world direction, applied by
     * [project] before converting to device coordinates (and inverted for
     * the crosshair). A rotation -- rather than independent azimuth/altitude
     * shifts -- keeps the horizon a great circle, so its projection stays a
     * straight line, and a physical tilt of the device exactly undoes a
     * matching swipe. Identity when uncorrected.
     */
    private var sensorCorrection = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private var dragging = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartDirection: BodyPosition.AzimuthAltitude? = null
    private var dragStartCorrection: FloatArray? = null

    private var prefsLoaded = false
    private val pathEnabled = mutableMapOf<String, Boolean>()
    private val pathColors = mutableMapOf<String, Int>()
    private var showCrosshair = false
    private var crosshairMagnetic = false
    private var liveTimeEnabled = false

    private var pendingTime: Long? = null

    private val density = resources.displayMetrics.density

    private val paintText = Paint().apply {
        color = Color.WHITE
        textSize = 60f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private val paintBackground = Paint().apply {
        color = Color.parseColor("#80000000")
        style = Paint.Style.FILL
    }

    private val paintLabelBackground = Paint().apply {
        style = Paint.Style.FILL
    }

    private val paintLabel = Paint().apply {
        textSize = 30f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private val paintCrosshairOutline = Paint().apply {
        color = Color.parseColor("#B3000000")
        strokeWidth = CROSSHAIR_OUTLINE_STROKE_DP * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
    }

    private val paintCrosshair = Paint().apply {
        color = Color.WHITE
        strokeWidth = CROSSHAIR_STROKE_DP * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        isAntiAlias = true
    }

    private val paintCrosshairText = Paint().apply {
        color = Color.WHITE
        textSize = CROSSHAIR_LABEL_TEXT_DP * density
        textAlign = Paint.Align.LEFT
        isAntiAlias = true
    }

    private fun drawBodyPath(canvas: Canvas, bp: BodyPosition, time: Long, thickness: Float, color: Int) {
        val riseSet = bp.getRiseSet(time)

        val startTime: Long
        val endTime: Long
        var isLoop = false
        if (riseSet != null) {
            startTime = riseSet.rise
            endTime = riseSet.set
        } else {
            val pos = bp.getPosition(time)
            if (pos.altitude < 0) {
                return
            }
            startTime = time - 12 * 3600 * 1000
            endTime = time + 12 * 3600 * 1000
            isLoop = true
        }

        val paint = Paint().apply {
            this.color = color
            this.strokeWidth = thickness
            style = Paint.Style.STROKE
            isAntiAlias = true
        }

        val points = Array(PATH_POINTS) { i ->
            val t = startTime + (endTime - startTime) * i / (PATH_POINTS - 1)
            val pos = bp.getPositionMagnetic(t)
            project(pos.azimuth, pos.altitude)
        }

        if (isLoop) {
            points[points.lastIndex] = points[0]
        }

        for (i in 0 until points.size - 1) {
            val p1 = points[i]
            val p2 = points[i + 1]
            if (p1 != null && p2 != null) {
                canvas.drawLine(p1.first, p1.second, p2.first, p2.second, paint)
            }
        }
    }

    /** Draws the horizon (altitude 0) as a full circle in azimuth. */
    private fun drawHorizon(canvas: Canvas, thickness: Float, color: Int) {
        val paint = Paint().apply {
            this.color = color
            this.strokeWidth = thickness
            style = Paint.Style.STROKE
            isAntiAlias = true
        }

        val points = Array(HORIZON_POINTS) { i ->
            project(2.0 * Math.PI * i / HORIZON_POINTS, 0.0)
        }

        for (i in points.indices) {
            val p1 = points[i]
            val p2 = points[(i + 1) % points.size]
            if (p1 != null && p2 != null) {
                canvas.drawLine(p1.first, p1.second, p2.first, p2.second, paint)
            }
        }
    }

    /**
     * Draws a tick at every [HORIZON_TICK_STEP_DEGREES] of azimuth on the horizon.
     *
     * The labels use the same coordinate frame as the crosshair: magnetic
     * azimuth when "use magnetic north" is enabled, true azimuth otherwise.
     * [project] takes a magnetic-frame azimuth (as in the crosshair, whose
     * centre direction is corrected by the sensor rotation), so a
     * true-azimuth label must be shifted back by the magnetic declination
     * before projecting. The tick extends only below the horizon line and its
     * label is placed further below, with the text facing towards the zenith.
     */
    private fun drawHorizonTicks(canvas: Canvas, color: Int) {
        // No declination correction in the magnetic frame; without a
        // declination we cannot place true-azimuth ticks, as in the crosshair.
        val declination = if (crosshairMagnetic) 0.0 else magneticDeclinationRad ?: return
        val delta = Math.toRadians(HORIZON_TICK_ALTITUDE_DELTA_DEGREES)

        for (degrees in 0 until 360 step HORIZON_TICK_STEP_DEGREES) {
            val azimuth = Math.toRadians(degrees.toDouble()) - declination
            val centerPt = project(azimuth, 0.0) ?: continue
            val abovePt = project(azimuth, delta) ?: continue
            val belowPt = project(azimuth, -delta) ?: continue

            // Direction from below to above the horizon: towards the zenith.
            val dx = abovePt.first - belowPt.first
            val dy = abovePt.second - belowPt.second
            val len = sqrt(dx * dx + dy * dy)
            if (len < 0.001f) continue

            // Label (and tick) go below the horizon line, i.e. opposite to the zenith.
            drawTick(
                canvas, centerPt, Pair(-dx / len, -dy / len),
                tickFrom = 0f, tickTo = TICK_LENGTH,
                labelText = "${degrees}°", color = color
            )
        }
    }

    /**
     * Draws a single tick at [center], extending from [tickFrom] to [tickTo]
     * along the unit [labelDirection] (negative offsets lie on the opposite
     * side of the centre), with a label placed beyond [tickTo] on the same
     * side. The label text is rotated so that its top points opposite to
     * [labelDirection], i.e. back towards the centre.
     */
    private fun drawTick(
        canvas: Canvas,
        center: Pair<Float, Float>,
        labelDirection: Pair<Float, Float>,
        tickFrom: Float,
        tickTo: Float,
        labelText: String,
        color: Int
    ) {
        val paintTick = Paint().apply {
            this.color = color
            strokeWidth = 3f
            style = Paint.Style.STROKE
            isAntiAlias = true
        }

        paintLabel.color = color
        paintLabelBackground.color = tickLabelChipColor(color)

        val fontMetrics = paintLabel.fontMetrics
        val textHeight = fontMetrics.bottom - fontMetrics.top
        val textOffsetY = textHeight / 2 - fontMetrics.bottom
        val padding = 4f
        val boxHalfHeight = textHeight / 2 + padding
        val labelOffset = tickTo + boxHalfHeight + TICK_LABEL_GAP

        canvas.drawLine(
            center.first + labelDirection.first * tickFrom,
            center.second + labelDirection.second * tickFrom,
            center.first + labelDirection.first * tickTo,
            center.second + labelDirection.second * tickTo,
            paintTick
        )

        val labelX = center.first + labelDirection.first * labelOffset
        val labelY = center.second + labelDirection.second * labelOffset
        val textWidth = paintLabel.measureText(labelText)

        canvas.save()
        canvas.translate(labelX, labelY)
        // Rotate so the text's top (-y) points opposite to labelDirection.
        canvas.rotate(
            Math.toDegrees(
                Math.atan2(-labelDirection.first.toDouble(), labelDirection.second.toDouble())
            ).toFloat()
        )

        canvas.drawRect(
            -textWidth / 2 - padding,
            -boxHalfHeight,
            textWidth / 2 + padding,
            boxHalfHeight,
            paintLabelBackground
        )
        canvas.drawText(labelText, 0f, textOffsetY, paintLabel)

        canvas.restore()
    }

    private fun drawHourTicks(canvas: Canvas, bp: BodyPosition, time: Long, color: Int) {
        val ticks = bp.getFullHourTimestamps(time)
        if (ticks.isEmpty()) return

        val halfLen = TICK_LENGTH / 2f

        for (tick in ticks) {
            val center = bp.getPositionMagnetic(tick.millis)
            val centerPt = project(center.azimuth, center.altitude) ?: continue

            val before = bp.getPositionMagnetic(tick.millis - HOUR_TICK_TANGENT_DELTA_MS)
            val beforePt = project(before.azimuth, before.altitude) ?: continue

            val after = bp.getPositionMagnetic(tick.millis + HOUR_TICK_TANGENT_DELTA_MS)
            val afterPt = project(after.azimuth, after.altitude) ?: continue

            val dx = afterPt.first - beforePt.first
            val dy = afterPt.second - beforePt.second
            val len = sqrt(dx * dx + dy * dy)
            if (len < 0.001f) continue

            // Normal to the path at this tick; the tick straddles the path and
            // the label sits on this side, facing back towards the path.
            drawTick(
                canvas, centerPt, Pair(-dy / len, dx / len),
                tickFrom = -halfLen, tickTo = halfLen,
                labelText = "${tick.localHour}h", color = color
            )
        }
    }

    fun setRotationMatrix(matrix: FloatArray) {
        rotationMatrix = matrix
        invalidate()
    }

    /**
     * The uncorrected (azimuth, altitude) of the world direction through
     * view position (x, y), as reported by the rotation sensor.
     */
    private fun rawDirectionAt(x: Float, y: Float): BodyPosition.AzimuthAltitude? {
        val projection = cameraFeedView?.projection ?: return null
        val R = rotationMatrix ?: return null

        projection.setViewSize(width, height)
        val (cameraX, cameraY, cameraZ) = projection.unproject(x, y) ?: return null

        val deviceX = cameraX
        val deviceY = -cameraY
        val deviceZ = -cameraZ

        var worldX = R[0] * deviceX + R[1] * deviceY + R[2] * deviceZ
        var worldY = R[3] * deviceX + R[4] * deviceY + R[5] * deviceZ
        var worldZ = R[6] * deviceX + R[7] * deviceY + R[8] * deviceZ

        if (worldX == 0f && worldY == 0f) {
            return null
        }

        // unproject() returns a ray of length sqrt(1 + x^2 + y^2), not a unit
        // vector, so normalise before recovering altitude: asin(worldZ) on the
        // unnormalised component saturates at +/-90 degrees off-centre (and
        // the azimuthAltitudeToVector() reconstruction in updateDrag() then
        // collapses every such point to the zenith/nadir). Azimuth alone was
        // unaffected, as atan2() only uses the ratio of the components.
        val length = sqrt(
            worldX.toDouble() * worldX + worldY.toDouble() * worldY +
                worldZ.toDouble() * worldZ
        ).toFloat()
        if (length == 0f) {
            return null
        }
        worldX /= length
        worldY /= length
        worldZ /= length

        var azimuth = atan2(worldX.toDouble(), worldY.toDouble())
        if (azimuth < 0.0) {
            azimuth += 2.0 * Math.PI
        }
        val altitude = asin(worldZ.toDouble().coerceIn(-1.0, 1.0))
        return BodyPosition.AzimuthAltitude(azimuth, altitude)
    }

    fun beginDrag(x: Float, y: Float) {
        dragging = true
        dragStartX = x
        dragStartY = y
        dragStartCorrection = sensorCorrection.copyOf()
        dragStartDirection = rawDirectionAt(x, y)
    }

    fun updateDrag(x: Float, y: Float) {
        if (!dragging) return

        val start = dragStartDirection
            ?: rawDirectionAt(dragStartX, dragStartY)?.also { dragStartDirection = it }
            ?: return
        val current = rawDirectionAt(x, y) ?: return

        // Compose the correction at drag start with the smallest rotation
        // taking the start direction to the current one, so the overlay
        // follows the finger onto the real body in both azimuth and
        // altitude. (The start direction is the drag-start correction
        // applied to the body, the current one the sensor's reading of the
        // body, so this rotation is exactly the correction that places the
        // body at the finger.)
        val increment = rotationFromTo(
            azimuthAltitudeToVector(start), azimuthAltitudeToVector(current))
        sensorCorrection = multiplyMatrices(increment, dragStartCorrection ?: sensorCorrection)
        invalidate()
    }

    fun endDrag(x: Float, y: Float) {
        updateDrag(x, y)
        dragging = false
        dragStartDirection = null
        dragStartCorrection = null
    }

    fun resetSensorOffset() {
        if (hasSensorOffset()) {
            sensorCorrection = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            invalidate()
        }
    }

    fun hasSensorOffset(): Boolean {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        return sensorCorrection.indices.any { abs(sensorCorrection[it] - identity[it]) > 1e-6 }
    }

    /** Sets the time to display without re-resolving location (used by the time control bar). */
    fun setTime(time: Long) {
        liveTimeEnabled = false
        pendingTime = time
        invalidate()
    }

    /** Updates whether the overlay shows live (current) time. */
    fun setLiveTime(live: Boolean) {
        liveTimeEnabled = live
        if (!live) {
            pendingTime = referenceTime
        }
        invalidate()
    }

    fun setPositionAndTime(latitude: Double, longitude: Double, altitude: Double, time: Long) {
        val sun = BodyPosition(latitude, longitude, altitude, Body.Sun)
        bodyPositionSun = sun
        bodyPositionMoon = BodyPosition(latitude, longitude, altitude, Body.Moon)
        referenceTime = time
        observerLatitude = latitude
        magneticDeclinationRad = sun.getMagneticDeclination(time)
        invalidate()
    }

    fun clearLocation() {
        bodyPositionSun = null
        bodyPositionMoon = null
        magneticDeclinationRad = null
        invalidate()
    }

    fun reloadPreferences() {
        reloadPreferencesInternal()
        invalidate()
    }

    private fun reloadPreferencesInternal() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        pathEnabled["solstice_high"] = prefs.getBoolean("show_solstice_high", true)
        pathEnabled["solstice_low"] = prefs.getBoolean("show_solstice_low", true)
        pathEnabled["equinox"] = prefs.getBoolean("show_equinox", true)
        pathEnabled["sun_current"] = prefs.getBoolean("show_sun_current", true)
        pathEnabled["moon_current"] = prefs.getBoolean("show_moon_current", false)
        pathEnabled["horizon"] = prefs.getBoolean("show_horizon", true)
        pathColors["solstice_high"] = prefs.getInt("color_solstice_high", Color.BLUE)
        pathColors["solstice_low"] = prefs.getInt("color_solstice_low", Color.RED)
        pathColors["equinox"] = prefs.getInt("color_equinox", Color.GREEN)
        pathColors["sun_current"] = prefs.getInt("color_sun_current", Color.YELLOW)
        pathColors["moon_current"] = prefs.getInt("color_moon_current", Color.WHITE)
        pathColors["horizon"] = prefs.getInt("color_horizon", Color.BLACK)
        showCrosshair = prefs.getBoolean("show_crosshair", false)
        crosshairMagnetic = prefs.getBoolean("crosshair_magnetic", false)
        liveTimeEnabled = prefs.getBoolean("use_current_time", true)
    }

    private fun project(azimuth: Double, altitude: Double): Pair<Float, Float>? {
        val (worldX, worldY, worldZ) = applyMatrix(
            sensorCorrection,
            azimuthAltitudeToVector(BodyPosition.AzimuthAltitude(azimuth, altitude))
        ).let { Triple(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) }

        val camProjection = cameraFeedView?.projection ?: return null
        val R = rotationMatrix ?: return null

        val deviceX = R[0] * worldX + R[3] * worldY + R[6] * worldZ
        val deviceY = R[1] * worldX + R[4] * worldY + R[7] * worldZ
        val deviceZ = R[2] * worldX + R[5] * worldY + R[8] * worldZ

        val cameraX = deviceX
        val cameraY = -deviceY
        val cameraZ = -deviceZ

        camProjection.setViewSize(width, height)
        return camProjection.project(cameraX, cameraY, cameraZ)
    }

    private fun drawCrosshairArms(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerGap: Float,
        outerRadius: Float,
        paint: Paint
    ) {
        canvas.drawLine(cx - outerRadius, cy, cx - innerGap, cy, paint)
        canvas.drawLine(cx + innerGap, cy, cx + outerRadius, cy, paint)
        canvas.drawLine(cx, cy - outerRadius, cx, cy - innerGap, paint)
        canvas.drawLine(cx, cy + innerGap, cx, cy + outerRadius, paint)
    }

    private fun drawCrosshair(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f

        val innerGap = CROSSHAIR_INNER_GAP_DP * density
        val outerRadius = CROSSHAIR_OUTER_RADIUS_DP * density

        drawCrosshairArms(canvas, cx, cy, innerGap, outerRadius, paintCrosshairOutline)
        drawCrosshairArms(canvas, cx, cy, innerGap, outerRadius, paintCrosshair)

        val matrix = rotationMatrix ?: return
        // Undo the sensor correction (transpose = inverse for a rotation).
        val corrected = vectorToAzimuthAltitude(
            applyMatrix(
                sensorCorrection,
                azimuthAltitudeToVector(viewCenterDirection(matrix)),
                transpose = true
            )
        )

        val azRad = if (crosshairMagnetic) {
            corrected.azimuth
        } else {
            val declination = magneticDeclinationRad ?: return
            corrected.azimuth + declination
        }

        val azDeg = normalizeAzimuthDegrees(Math.toDegrees(azRad))
        val altDeg = normalizeZeroDegrees(Math.toDegrees(corrected.altitude))

        val azText = context.getString(
            if (crosshairMagnetic) R.string.crosshair_azimuth_magnetic else R.string.crosshair_azimuth_true,
            azDeg
        )
        val altText = context.getString(R.string.crosshair_altitude, altDeg)

        val fontMetrics = paintCrosshairText.fontMetrics
        val lineHeight = fontMetrics.bottom - fontMetrics.top
        val lineGap = CROSSHAIR_LABEL_LINE_GAP_DP * density
        val padX = CROSSHAIR_LABEL_PADDING_X_DP * density
        val padY = CROSSHAIR_LABEL_PADDING_Y_DP * density

        val textWidth = maxOf(
            paintCrosshairText.measureText(azText),
            paintCrosshairText.measureText(altText)
        )
        val boxHeight = lineHeight * 2 + lineGap + padY * 2
        val boxLeft = cx + outerRadius + CROSSHAIR_LABEL_GAP_DP * density
        val boxTop = cy - boxHeight / 2f

        canvas.drawRect(
            boxLeft,
            boxTop,
            boxLeft + textWidth + padX * 2,
            boxTop + boxHeight,
            paintBackground
        )

        val textX = boxLeft + padX
        val line1Baseline = boxTop + padY - fontMetrics.top
        val line2Baseline = line1Baseline + lineHeight + lineGap
        canvas.drawText(azText, textX, line1Baseline, paintCrosshairText)
        canvas.drawText(altText, textX, line2Baseline, paintCrosshairText)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (!prefsLoaded) {
            reloadPreferencesInternal()
            prefsLoaded = true
        }

        if (bodyPositionSun == null) {
            val text = "Waiting for device location..."
            val cx = width / 2f
            val cy = height / 2f

            val fontMetrics = paintText.fontMetrics
            val textHeight = fontMetrics.bottom - fontMetrics.top
            val textOffset = textHeight / 2 - fontMetrics.bottom

            val textWidth = paintText.measureText(text)
            val padding = 20f
            canvas.drawRect(
                cx - textWidth / 2 - padding,
                cy - textHeight / 2 - padding,
                cx + textWidth / 2 + padding,
                cy + textHeight / 2 + padding,
                paintBackground
            )

            canvas.drawText(text, cx, cy + textOffset, paintText)
            return
        }

        val sun = bodyPositionSun!!

        val pendingTime = pendingTime
        if (pendingTime != null) {
            referenceTime = pendingTime
            magneticDeclinationRad = sun.getMagneticDeclination(pendingTime)
            this.pendingTime = null
        }

        val time = if (liveTimeEnabled) System.currentTimeMillis() else referenceTime

        val solstices = sun.getSolstices(time)
        if (observerLatitude >= 0) {
            if (pathEnabled["solstice_high"] == true) {
                drawBodyPath(canvas, sun, solstices.june, 10f,
                    pathColors["solstice_high"] ?: Color.BLUE)
            }
            if (pathEnabled["solstice_low"] == true) {
                drawBodyPath(canvas, sun, solstices.december, 10f,
                    pathColors["solstice_low"] ?: Color.RED)
            }
        } else {
            if (pathEnabled["solstice_high"] == true) {
                drawBodyPath(canvas, sun, solstices.december, 10f,
                    pathColors["solstice_high"] ?: Color.BLUE)
            }
            if (pathEnabled["solstice_low"] == true) {
                drawBodyPath(canvas, sun, solstices.june, 10f,
                    pathColors["solstice_low"] ?: Color.RED)
            }
        }

        if (pathEnabled["equinox"] == true) {
            drawBodyPath(canvas, sun, sun.getMarchEquinox(time), 10f,
                pathColors["equinox"] ?: Color.GREEN)
        }

        if (pathEnabled["sun_current"] == true) {
            val currentColor = pathColors["sun_current"] ?: Color.YELLOW
            drawBodyPath(canvas, sun, time, 3f, currentColor)
            drawHourTicks(canvas, sun, time, currentColor)
            val sunPos = sun.getPositionMagnetic(time)
            project(sunPos.azimuth, sunPos.altitude)?.let {
                val paint = Paint().apply {
                    color = currentColor
                    style = Paint.Style.FILL
                    isAntiAlias = true
                }
                canvas.drawCircle(it.first, it.second, 50f, paint)
            }
        }

        if (pathEnabled["moon_current"] == true) {
            bodyPositionMoon?.let { moon ->
                val moonColor = pathColors["moon_current"] ?: Color.WHITE
                drawBodyPath(canvas, moon, time, 3f, moonColor)
                drawHourTicks(canvas, moon, time, moonColor)
                val moonPos = moon.getPositionMagnetic(time)
                project(moonPos.azimuth, moonPos.altitude)?.let {
                    val paint = Paint().apply {
                        color = moonColor
                        style = Paint.Style.FILL
                        isAntiAlias = true
                    }
                    canvas.drawCircle(it.first, it.second, 50f, paint)
                }
            }
        }

        if (pathEnabled["horizon"] == true) {
            val horizonColor = pathColors["horizon"] ?: Color.BLACK
            drawHorizon(canvas, 10f, horizonColor)
            drawHorizonTicks(canvas, horizonColor)
        }

        if (showCrosshair) {
            drawCrosshair(canvas)
        }
    }
}
