package com.mimore.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
 * Projects ~1,150 evenly distributed continent points onto a gently tilted sphere
 * with continuous longitudinal rotation, depth-scaled dot radius & opacity,
 * and subtle warm-accent live research ping beacons.
 */
@Composable
fun DottedGlobeCanvas(
    modifier: Modifier = Modifier,
    dotColor: Color = if (MimoreTheme.palette.isDark) Color(0xFFE8E3DA) else Color(0xFF1F1E1B),
    pingColor: Color = if (MimoreTheme.palette.isDark) Color(0xFFD97745) else Color(0xFFC8551E),
    backgroundFadeColor: Color = MimoreTheme.palette.background,
    tiltDegrees: Float = 20f,
    centerYFraction: Float = 0.48f,
    radiusFraction: Float = 0.56f,
) {
    val reducedMotion = rememberReducedMotion()
    val landDots = remember { buildWorldLandDots() }
    val pings = remember { buildResearchPings() }

    val transition = rememberInfiniteTransition(label = "dotted_globe_spin")
    val spinDeg by if (!reducedMotion) {
        transition.animateFloat(
            initialValue = 28f, // Start facing Europe/Africa/India side for instant recognition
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

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * centerYFraction
            val radius = minOf(w, h) * radiusFraction

            // Delicate atmospheric rim halo around the sphere
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to dotColor.copy(alpha = 0.035f),
                    0.78f to dotColor.copy(alpha = 0.015f),
                    0.96f to pingColor.copy(alpha = 0.035f),
                    1.0f to Color.Transparent,
                    center = Offset(cx, cy),
                    radius = radius * 1.12f,
                ),
                radius = radius * 1.12f,
                center = Offset(cx, cy),
            )

            // Whisper-quiet hairline meridian arc for architectural cartographic framing
            drawCircle(
                color = dotColor.copy(alpha = 0.07f),
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = 0.8.dp.toPx()),
            )

            val yaw = (-spinDeg) * (PI / 180.0)
            val cosY = cos(yaw).toFloat()
            val sinY = sin(yaw).toFloat()
            val tilt = tiltDegrees * (PI / 180.0)
            val cosX = cos(tilt).toFloat()
            val sinX = sin(tilt).toFloat()

            val minDotR = 1.05.dp.toPx()
            val maxDotR = 2.45.dp.toPx()

            for (pt in landDots) {
                // Rotate around vertical Y axis (longitude spin)
                val rx = pt.x * cosY + pt.z * sinY
                val rz0 = -pt.x * sinY + pt.z * cosY
                // Tilt around horizontal X axis (~20 deg)
                val ry = pt.y * cosX - rz0 * sinX
                val rz = pt.y * sinX + rz0 * cosX

                if (rz < -0.14f) continue

                val screenX = cx + rx * radius
                val screenY = cy - ry * radius

                if (rz <= 0f) {
                    // Ultra-subtle limb hint only on rear horizon
                    val limbFade = (1f + rz / 0.14f).coerceIn(0f, 1f)
                    drawCircle(
                        color = dotColor.copy(alpha = 0.045f * limbFade),
                        radius = minDotR * 0.85f,
                        center = Offset(screenX, screenY),
                    )
                } else {
                    val depth = rz.coerceIn(0f, 1f)
                    val easedDepth = sqrt(depth)
                    val dotR = minDotR + (maxDotR - minDotR) * easedDepth
                    val alpha = 0.12f + (0.78f - 0.12f) * depth
                    drawCircle(
                        color = dotColor.copy(alpha = alpha),
                        radius = dotR,
                        center = Offset(screenX, screenY),
                    )
                }
            }

            // Warm-accent live research ping beacons on major global regions
            for (ping in pings) {
                val rx = ping.x * cosY + ping.z * sinY
                val rz0 = -ping.x * sinY + ping.z * cosY
                val ry = ping.y * cosX - rz0 * sinX
                val rz = ping.y * sinX + rz0 * cosX
                if (rz <= 0.10f) continue

                val sx = cx + rx * radius
                val sy = cy - ry * radius
                val localPhase = (pingPhase + ping.phaseOffset) % 1f
                val depthFade = rz.coerceIn(0.2f, 1f)

                // Expanding ring pulse
                val ringR = (3.5f + localPhase * 13f).dp.toPx()
                val ringAlpha = (1f - localPhase) * 0.42f * depthFade
                drawCircle(
                    color = pingColor.copy(alpha = ringAlpha),
                    radius = ringR,
                    center = Offset(sx, sy),
                    style = Stroke(width = 1.15.dp.toPx()),
                )

                // Crisp inner beacon dot
                drawCircle(
                    color = pingColor.copy(alpha = (0.65f + 0.35f * depthFade)),
                    radius = (2.5f + 0.8f * depthFade).dp.toPx(),
                    center = Offset(sx, sy),
                )
            }

            // Soft radial vignette fading outer globe edge smoothly into canvas background
            drawRect(
                brush = Brush.radialGradient(
                    0.0f to Color.Transparent,
                    0.52f to Color.Transparent,
                    0.82f to backgroundFadeColor.copy(alpha = 0.45f),
                    1.0f to backgroundFadeColor,
                    center = Offset(cx, cy),
                    radius = maxOf(w, h) * 0.62f,
                ),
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

/**
 * Generates an even Fibonacci sphere lattice filtered through simplified world continent
 * polygons so the result is a clean, unmistakable ~1,100–1,350 dot halftone Earth.
 */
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

// Pairs of (lat, lon) describing crisp recognizable world continents & major islands.
private val WORLD_CONTINENT_POLYGONS: List<FloatArray> = listOf(
    // North America
    floatArrayOf(
        70f, -162f, 71f, -135f, 68f, -110f, 62f, -94f, 55f, -79f, 60f, -64f,
        52f, -56f, 44f, -65f, 40f, -73f, 34f, -76f, 25f, -81f, 30f, -85f,
        29f, -95f, 22f, -97f, 20f, -87f, 15f, -84f, 9f, -79f, 8f, -83f,
        15f, -93f, 20f, -105f, 28f, -112f, 33f, -117f, 42f, -124f, 50f, -128f,
        58f, -137f, 61f, -150f, 55f, -162f, 63f, -166f,
    ),
    // Greenland
    floatArrayOf(
        60f, -44f, 67f, -53f, 75f, -58f, 81f, -35f, 78f, -18f, 70f, -22f,
    ),
    // South America
    floatArrayOf(
        11f, -75f, 10f, -62f, 4f, -51f, -1f, -48f, -6f, -35f, -15f, -39f,
        -24f, -44f, -34f, -53f, -43f, -65f, -54f, -68f, -53f, -74f, -42f, -74f,
        -28f, -71f, -16f, -75f, -5f, -81f, 3f, -78f,
    ),
    // Europe (incl. Scandinavia & Iberia)
    floatArrayOf(
        36f, -9f, 43f, -9f, 48f, -4f, 51f, 2f, 54f, 8f, 58f, 10f,
        62f, 5f, 69f, 16f, 71f, 28f, 66f, 40f, 58f, 44f, 50f, 38f,
        45f, 34f, 42f, 26f, 37f, 23f, 40f, 18f, 38f, 15f, 44f, 9f,
        43f, 3f, 39f, -1f,
    ),
    // UK & Ireland
    floatArrayOf(
        50f, -5f, 55f, -8f, 58f, -5f, 58f, -2f, 52f, 2f, 50f, 0f,
    ),
    // Africa
    floatArrayOf(
        35f, -6f, 37f, 10f, 31f, 16f, 31f, 32f, 20f, 37f, 11f, 43f,
        11f, 51f, 1f, 44f, -10f, 40f, -22f, 35f, -34f, 24f, -34f, 18f,
        -22f, 14f, -8f, 12f, 4f, 9f, 5f, -4f, 14f, -17f, 26f, -14f,
    ),
    // Madagascar
    floatArrayOf(
        -13f, 49f, -19f, 48f, -25f, 45f, -20f, 44f, -14f, 47f,
    ),
    // Asia (Mainland: Middle East, India, Russia, China, SE Asia)
    floatArrayOf(
        40f, 28f, 43f, 40f, 56f, 44f, 66f, 42f, 70f, 60f, 73f, 88f,
        72f, 128f, 67f, 174f, 59f, 164f, 52f, 141f, 42f, 134f, 37f, 127f,
        39f, 119f, 31f, 122f, 22f, 114f, 20f, 106f, 12f, 109f, 8f, 105f,
        12f, 100f, 2f, 102f, 9f, 98f, 18f, 95f, 22f, 91f, 16f, 81f,
        8f, 77f, 16f, 73f, 23f, 68f, 25f, 58f, 13f, 44f, 20f, 40f,
        29f, 34f, 36f, 36f,
    ),
    // Japan
    floatArrayOf(
        31f, 130f, 35f, 132f, 38f, 138f, 44f, 144f, 42f, 141f, 35f, 140f,
    ),
    // Indonesia / Borneo / Sumatra
    floatArrayOf(
        5f, 96f, -5f, 105f, -8f, 116f, -5f, 120f, 2f, 118f, 1f, 109f,
    ),
    // Australia
    floatArrayOf(
        -12f, 130f, -12f, 137f, -16f, 146f, -25f, 153f, -35f, 151f, -38f, 144f,
        -35f, 136f, -32f, 125f, -34f, 115f, -24f, 113f, -18f, 122f,
    ),
    // New Zealand
    floatArrayOf(
        -35f, 173f, -41f, 175f, -46f, 168f, -41f, 172f,
    ),
)
