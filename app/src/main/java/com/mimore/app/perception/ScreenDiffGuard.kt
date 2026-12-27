package com.mimore.app.perception

import android.graphics.Bitmap
import kotlin.math.abs

/**
 * Zero-dependency, <5ms 64-bit perceptual difference hash (dHash) computed from
 * a 9x8 grayscale downscale of a screenshot Bitmap.
 *
 * Used for:
 * 1. Splash-screen / animation stability detection (consecutive Hamming distance <= 2).
 * 2. Instant local post-tap verification (zero LLM cost when a tap silently drops).
 */
object ScreenDiffGuard {

    const val STABLE_HAMMING_THRESHOLD = 2
    const val ANIMATION_HAMMING_THRESHOLD = 4
    private const val GRID_W = 9
    private const val GRID_H = 8

    /**
     * Computes a 64-bit dHash directly from an Android [Bitmap] via a 9x8 scaled copy.
     */
    fun computeDHash(bitmap: Bitmap): Long {
        if (bitmap.width <= 0 || bitmap.height <= 0) return 0L
        val scaled = Bitmap.createScaledBitmap(bitmap, GRID_W, GRID_H, true)
        return try {
            val pixels = IntArray(GRID_W * GRID_H)
            scaled.getPixels(pixels, 0, GRID_W, 0, 0, GRID_W, GRID_H)
            val luma = IntArray(GRID_W * GRID_H)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                luma[i] = (r * 77 + g * 150 + b * 29) shr 8
            }
            computeFromLumaGrid(luma)
        } finally {
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    /**
     * Pure-Kotlin 64-bit dHash from a 9x8 (72-element) row-major grayscale array.
     * Directly unit-testable on the JVM without Android Bitmap.
     */
    fun computeFromLumaGrid(luma9x8: IntArray): Long {
        if (luma9x8.size < GRID_W * GRID_H) return 0L
        var hash = 0L
        var bit = 0
        for (y in 0 until GRID_H) {
            val rowOffset = y * GRID_W
            for (x in 0 until (GRID_W - 1)) {
                val left = luma9x8[rowOffset + x]
                val right = luma9x8[rowOffset + x + 1]
                if (left > right) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(hashA: Long, hashB: Long): Int {
        return java.lang.Long.bitCount(hashA xor hashB)
    }

    fun isSameVisualFrame(hashA: Long, hashB: Long, maxDistance: Int = STABLE_HAMMING_THRESHOLD): Boolean {
        return hammingDistance(hashA, hashB) <= maxDistance
    }

    fun isLikelySplashTransition(prevHash: Long, nextHash: Long): Boolean {
        return hammingDistance(prevHash, nextHash) > STABLE_HAMMING_THRESHOLD
    }

    fun formatHex(hash: Long): String = java.lang.Long.toHexString(hash).padStart(16, '0')
}
