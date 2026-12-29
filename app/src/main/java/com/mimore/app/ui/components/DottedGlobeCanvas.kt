package com.mimore.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private data class SphericalPoint(
    val x: Float,
    val y: Float,
    val z: Float,
)

private data class GeoPing(
    val x: Float,
    val y: Float,
    val z: Float,
    val phaseOffset: Float,
)

/**
 * Pure 60fps Jetpack Compose 3D halftone dotted-matrix Earth globe.
 * Renders cleanly on a 100% transparent canvas — zero interior tint fills,
 * zero meridian ring artifacts, and zero radial background overlay seams.
 */
@Composable
fun DottedGlobeCanvas(
    modifier: Modifier = Modifier,
    dotColor: Color = if (MimoreTheme.palette.isDark) Color(0xFFE8E3DA) else Color(0xFF1F1E1B),
    pingColor: Color = if (MimoreTheme.palette.isDark) Color(0xFFD97745) else Color(0xFFC8551E),
    @Suppress("UNUSED_PARAMETER") backgroundFadeColor: Color = MimoreTheme.palette.background,
    tiltDegrees: Float = 20f,
    centerYFraction: Float = 0.50f,
    radiusFraction: Float = 0.44f,
) {
    val reducedMotion = rememberReducedMotion()
    val landDots = remember { buildWorldLandDots() }
    val pings = remember { buildResearchPings() }

    val transition = rememberInfiniteTransition(label = "dotted_globe_spin")
    val spinDeg by if (!reducedMotion) {
        transition.animateFloat(
            initialValue = 28f,
            targetValue = 388f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 60_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "globe_rotation_deg",
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(48f) }
    }

    val pingPhase by if (!reducedMotion) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "globe_ping_phase",
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.25f) }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * centerYFraction
        val radius = minOf(w, h) * radiusFraction

        val yaw = (-spinDeg) * (PI / 180.0)
        val cosY = cos(yaw).toFloat()
        val sinY = sin(yaw).toFloat()
        val tilt = tiltDegrees * (PI / 180.0)
        val cosX = cos(tilt).toFloat()
        val sinX = sin(tilt).toFloat()

        val minDotR = 1.0.dp.toPx()
        val maxDotR = 2.4.dp.toPx()

        for (pt in landDots) {
            val rx = pt.x * cosY + pt.z * sinY
            val rz0 = -pt.x * sinY + pt.z * cosY
            val ry = pt.y * cosX - rz0 * sinX
            val rz = pt.y * sinX + rz0 * cosX

            if (rz <= 0.02f) continue

            val screenX = cx + rx * radius
            val screenY = cy - ry * radius

            val depth = rz.coerceIn(0f, 1f)
            val easedDepth = sqrt(depth)
            val dotR = minDotR + (maxDotR - minDotR) * easedDepth
            // Smooth spherical limb falloff directly in dot alpha — zero overlay gradient needed
            val alpha = 0.08f + (0.80f - 0.08f) * (depth * easedDepth)
            drawCircle(
                color = dotColor.copy(alpha = alpha),
                radius = dotR,
                center = Offset(screenX, screenY),
            )
        }

        for (ping in pings) {
            val rx = ping.x * cosY + ping.z * sinY
            val rz0 = -ping.x * sinY + ping.z * cosY
            val ry = ping.y * cosX - rz0 * sinX
            val rz = ping.y * sinX + rz0 * cosX
            if (rz <= 0.14f) continue

            val sx = cx + rx * radius
            val sy = cy - ry * radius
            val localPhase = (pingPhase + ping.phaseOffset) % 1f
            val depthFade = rz.coerceIn(0.2f, 1f)

            val ringR = (3.5f + localPhase * 12f).dp.toPx()
            val ringAlpha = (1f - localPhase) * 0.42f * depthFade
            drawCircle(
                color = pingColor.copy(alpha = ringAlpha),
                radius = ringR,
                center = Offset(sx, sy),
                style = Stroke(width = 1.15.dp.toPx()),
            )

            drawCircle(
                color = pingColor.copy(alpha = (0.65f + 0.35f * depthFade)),
                radius = (2.4f + 0.8f * depthFade).dp.toPx(),
                center = Offset(sx, sy),
            )
        }
    }
}

private fun latLonToSphere(latDeg: Float, lonDeg: Float): SphericalPoint {
    val lat = latDeg * (PI / 180.0)
    val lon = lonDeg * (PI / 180.0)
    val cosLat = cos(lat)
    return SphericalPoint(
        x = (cosLat * sin(lon)).toFloat(),
        y = sin(lat).toFloat(),
        z = (cosLat * cos(lon)).toFloat(),
    )
}

private fun buildResearchPings(): List<GeoPing> = listOf(
    20.6f to 78.9f,   // India
    48.8f to 2.3f,    // Europe
    40.7f to -74.0f,  // US East
    37.7f to -122.4f, // US West
    35.7f to 139.7f,  // East Asia / Japan
    -33.8f to 151.2f, // Australia
).mapIndexed { idx, (lat, lon) ->
    val p = latLonToSphere(lat, lon)
    GeoPing(p.x, p.y, p.z, phaseOffset = idx * 0.17f)
}

private fun buildWorldLandDots(): List<SphericalPoint> {
    val totalSamples = 3900
    val goldenAngle = PI * (3.0 - sqrt(5.0))
    val result = ArrayList<SphericalPoint>(1350)

    for (i in 0 until totalSamples) {
        val y = 1.0 - (i.toDouble() / (totalSamples - 1)) * 2.0
        val latDeg = (90.0 - acos(y.coerceIn(-1.0, 1.0)) * 180.0 / PI).toFloat()
        if (latDeg < -56f || latDeg > 78f) continue
        val theta = goldenAngle * i
        var lonDeg = ((theta * 180.0 / PI) % 360.0).toFloat()
        if (lonDeg > 180f) lonDeg -= 360f
        if (lonDeg < -180f) lonDeg += 360f

        if (isOnSimplifiedLand(latDeg, lonDeg)) {
            result.add(latLonToSphere(latDeg, lonDeg))
        }
    }
    return result
}

private fun isOnSimplifiedLand(lat: Float, lon: Float): Boolean {
    for (poly in WORLD_CONTINENT_POLYGONS) {
        if (pointInPolygon(lat, lon, poly)) return true
    }
    return false
}

private fun pointInPolygon(lat: Float, lon: Float, poly: FloatArray): Boolean {
    var inside = false
    val n = poly.size / 2
    var j = n - 1
    for (i in 0 until n) {
        val yi = poly[i * 2]
        val xi = poly[i * 2 + 1]
        val yj = poly[j * 2]
        val xj = poly[j * 2 + 1]
        val intersects = ((yi > lat) != (yj > lat)) &&
            (lon < (xj - xi) * (lat - yi) / ((yj - yi).takeIf { it != 0f } ?: 0.0001f) + xi)
        if (intersects) inside = !inside
        j = i
    }
    return inside
}

private val WORLD_CONTINENT_POLYGONS: List<FloatArray> = listOf(
    floatArrayOf(
        70f, -162f, 71f, -135f, 68f, -110f, 62f, -94f, 55f, -79f, 60f, -64f,
        52f, -56f, 44f, -65f, 40f, -73f, 34f, -76f, 25f, -81f, 30f, -85f,
        29f, -95f, 22f, -97f, 20f, -87f, 15f, -84f, 9f, -79f, 8f, -83f,
        15f, -93f, 20f, -105f, 28f, -112f, 33f, -117f, 42f, -124f, 50f, -128f,
        58f, -137f, 61f, -150f, 55f, -162f, 63f, -166f,
    ),
    floatArrayOf(
        60f, -44f, 67f, -53f, 75f, -58f, 81f, -35f, 78f, -18f, 70f, -22f,
    ),
    floatArrayOf(
        11f, -75f, 10f, -62f, 4f, -51f, -1f, -48f, -6f, -35f, -15f, -39f,
        -24f, -44f, -34f, -53f, -43f, -65f, -54f, -68f, -53f, -74f, -42f, -74f,
        -28f, -71f, -16f, -75f, -5f, -81f, 3f, -78f,
    ),
    floatArrayOf(
        36f, -9f, 43f, -9f, 48f, -4f, 51f, 2f, 54f, 8f, 58f, 10f,
        62f, 5f, 69f, 16f, 71f, 28f, 66f, 40f, 58f, 44f, 50f, 38f,
        45f, 34f, 42f, 26f, 37f, 23f, 40f, 18f, 38f, 15f, 44f, 9f,
        43f, 3f, 39f, -1f,
    ),
    floatArrayOf(
        50f, -5f, 55f, -8f, 58f, -5f, 58f, -2f, 52f, 2f, 50f, 0f,
    ),
    floatArrayOf(
        35f, -6f, 37f, 10f, 31f, 16f, 31f, 32f, 20f, 37f, 11f, 43f,
        11f, 51f, 1f, 44f, -10f, 40f, -22f, 35f, -34f, 24f, -34f, 18f,
        -22f, 14f, -8f, 12f, 4f, 9f, 5f, -4f, 14f, -17f, 26f, -14f,
    ),
    floatArrayOf(
        -13f, 49f, -19f, 48f, -25f, 45f, -20f, 44f, -14f, 47f,
    ),
    floatArrayOf(
        40f, 28f, 43f, 40f, 56f, 44f, 66f, 42f, 70f, 60f, 73f, 88f,
        72f, 128f, 67f, 174f, 59f, 164f, 52f, 141f, 42f, 134f, 37f, 127f,
        39f, 119f, 31f, 122f, 22f, 114f, 20f, 106f, 12f, 109f, 8f, 105f,
        12f, 100f, 2f, 102f, 9f, 98f, 18f, 95f, 22f, 91f, 16f, 81f,
        8f, 77f, 16f, 73f, 23f, 68f, 25f, 58f, 13f, 44f, 20f, 40f,
        29f, 34f, 36f, 36f,
    ),
    floatArrayOf(
        31f, 130f, 35f, 132f, 38f, 138f, 44f, 144f, 42f, 141f, 35f, 140f,
    ),
    floatArrayOf(
        5f, 96f, -5f, 105f, -8f, 116f, -5f, 120f, 2f, 118f, 1f, 109f,
    ),
    floatArrayOf(
        -12f, 130f, -12f, 137f, -16f, 146f, -25f, 153f, -35f, 151f, -38f, 144f,
        -35f, 136f, -32f, 125f, -34f, 115f, -24f, 113f, -18f, 122f,
    ),
    floatArrayOf(
        -35f, 173f, -41f, 175f, -46f, 168f, -41f, 172f,
    ),
)
