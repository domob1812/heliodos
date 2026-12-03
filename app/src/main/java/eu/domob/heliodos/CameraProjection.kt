package eu.domob.heliodos

import android.hardware.camera2.CameraCharacteristics
import android.util.Log
import android.util.SizeF

private const val TAG = "HeliodosCamera"

class CameraProjection(characteristics: CameraCharacteristics) {

    private val focalLengthMm: Float
    private val sensorSizeMm: SizeF
    private val sensorSizePx: android.util.Size
    val sensorOrientation: Int

    private var viewWidth: Int = 0
    private var viewHeight: Int = 0

    private data class Geometry(
        val sensorWidthPx: Float,
        val sensorHeightPx: Float,
        val focalPxX: Float,
        val focalPxY: Float,
        val scale: Float,
        val cropX: Float,
        val cropY: Float
    )

    init {
        val focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        focalLengthMm = focalLengths?.firstOrNull() ?: 4.0f

        sensorSizeMm = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            ?: SizeF(4.0f, 3.0f)

        sensorSizePx = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            ?: android.util.Size(4000, 3000)

        sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        Log.d(
            TAG,
            "Projection: focal=$focalLengthMm mm, sensor=${sensorSizeMm.width}x${sensorSizeMm.height} mm, " +
                "pixels=${sensorSizePx.width}x${sensorSizePx.height}, orientation=$sensorOrientation"
        )
    }

    fun setViewSize(width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    private fun geometry(): Geometry? {
        if (viewWidth <= 0 || viewHeight <= 0) return null

        // Account for sensor orientation: when sensorOrientation is 90 or 270,
        // the sensor's native width/height are swapped relative to the displayed image.
        val isRotated = sensorOrientation == 90 || sensorOrientation == 270
        val effectiveSensorWidth = if (isRotated) sensorSizePx.height else sensorSizePx.width
        val effectiveSensorHeight = if (isRotated) sensorSizePx.width else sensorSizePx.height
        val effectiveSensorMmWidth = if (isRotated) sensorSizeMm.height else sensorSizeMm.width
        val effectiveSensorMmHeight = if (isRotated) sensorSizeMm.width else sensorSizeMm.height

        if (effectiveSensorWidth <= 0 || effectiveSensorHeight <= 0 ||
            effectiveSensorMmWidth <= 0f || effectiveSensorMmHeight <= 0f
        ) {
            return null
        }

        // Focal length in pixels (on sensor, in the orientation matching the display)
        val fxSensor = focalLengthMm / effectiveSensorMmWidth * effectiveSensorWidth
        val fySensor = focalLengthMm / effectiveSensorMmHeight * effectiveSensorHeight
        if (fxSensor <= 0f || fySensor <= 0f) return null

        // Map sensor coordinates to view coordinates.
        // The preview is typically scaled to fill the view (center-crop).
        val sensorAspect = effectiveSensorWidth.toFloat() / effectiveSensorHeight
        val viewAspect = viewWidth.toFloat() / viewHeight

        val scale: Float
        val cropX: Float
        val cropY: Float
        if (viewAspect > sensorAspect) {
            // View is wider than sensor: sensor height is cropped
            scale = viewWidth.toFloat() / effectiveSensorWidth
            cropX = 0f
            cropY = (effectiveSensorHeight - viewHeight / scale) / 2.0f
        } else {
            // View is taller than sensor: sensor width is cropped
            scale = viewHeight.toFloat() / effectiveSensorHeight
            cropX = (effectiveSensorWidth - viewWidth / scale) / 2.0f
            cropY = 0f
        }
        if (scale <= 0f) return null

        return Geometry(
            sensorWidthPx = effectiveSensorWidth.toFloat(),
            sensorHeightPx = effectiveSensorHeight.toFloat(),
            focalPxX = fxSensor,
            focalPxY = fySensor,
            scale = scale,
            cropX = cropX,
            cropY = cropY
        )
    }

    /**
     * Projects a 3D point in device coordinates to 2D view coordinates.
     *
     * Device coordinate system:
     * - X: right
     * - Y: down
     * - Z: forward (into the scene)
     *
     * Returns null if the point is behind the camera (Z <= 0).
     */
    fun project(x: Float, y: Float, z: Float): Pair<Float, Float>? {
        if (z <= 0) return null
        val geometry = geometry() ?: return null

        // Project to sensor coordinates (pinhole model)
        val xSensor = geometry.focalPxX * (x / z) + geometry.sensorWidthPx / 2.0f
        val ySensor = geometry.focalPxY * (y / z) + geometry.sensorHeightPx / 2.0f

        val xView = (xSensor - geometry.cropX) * geometry.scale
        val yView = (ySensor - geometry.cropY) * geometry.scale

        return Pair(xView, yView)
    }

    /**
     * Converts a 2D view coordinate back to a camera-space ray direction.
     *
     * The returned vector points into the scene with a positive Z component and is
     * consistent with the camera coordinates accepted by [project].
     */
    fun unproject(xView: Float, yView: Float): Triple<Float, Float, Float>? {
        val geometry = geometry() ?: return null

        val xSensor = xView / geometry.scale + geometry.cropX
        val ySensor = yView / geometry.scale + geometry.cropY

        val xOverZ = (xSensor - geometry.sensorWidthPx / 2.0f) / geometry.focalPxX
        val yOverZ = (ySensor - geometry.sensorHeightPx / 2.0f) / geometry.focalPxY

        return Triple(xOverZ, yOverZ, 1f)
    }
}
