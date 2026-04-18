package com.google.mediapipe.examples.poselandmarker.evaluation

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class DTWResult(
    val score: Int,
    val rhythmScore: Int,
    val alignmentScore: Int,
    val normalizedCost: Float,
    val segmentRhythm: List<Int>,
    val segmentAlignment: List<Int>,
    val componentErrors: FloatArray,
    val worstComponentIndex: Int,
    val processingTimeMs: Long = 0
) {
    companion object {
        val COMPONENT_NAMES = arrayOf(
            "la flexión de tu rodilla izquierda",          // 0
            "la flexión de tu rodilla derecha",            // 1
            "la inclinación de tu pierna izquierda",       // 2
            "la inclinación de tu pierna derecha",         // 3
            "la distancia entre tus pies",                 // 4
            "la altura de tu pie izquierdo",               // 5
            "la altura de tu pie derecho",                 // 6
            "la posición lateral de tu pie izquierdo",     // 7
            "la posición lateral de tu pie derecho",       // 8
            "la posición lateral de tu rodilla izquierda", // 9
            "la posición lateral de tu rodilla derecha",   // 10
            "la orientación de tu pie izquierdo",          // 11
            "la orientación de tu pie derecho",            // 12
            "la elevación de tu pie izquierdo",            // 13
            "la elevación de tu pie derecho"               // 14
        )
    }
}

object DTWComparator {

    /** Distancia promedio por frame donde alignment = 0%. */
    private const val MAX_THRESHOLD = 0.45f
    private const val BAND_RATIO = 0.25f

    /** Ventana centrada para suavizado pre-DTW (reduce jitter de MediaPipe). */
    private const val SMOOTH_WINDOW = 5

    /**
     * Ritmo: warping benefit = (costo lineal - costo DTW) / costo lineal.
     * Umbrales generosos — jitter + variaciones normales inflan el benefit.
     */
    private const val RHYTHM_FULL_BENEFIT = 0.25f   // ≤ → ritmo 100%
    private const val RHYTHM_ZERO_BENEFIT = 0.75f   // ≥ → ritmo 0%

    /** Peso de alineación vs ritmo en score combinado. */
    private const val ALIGN_WEIGHT = 0.6f
    private const val RHYTHM_WEIGHT = 0.4f

    private val FEATURE_RANGES = floatArrayOf(
        120f,   // 0 knee angle
        120f,   // 1 knee angle
        2f,     // 2 leg inclination cosine
        2f,     // 3 leg inclination cosine
        5f,     // 4 feet distance ratio
        6f,     // 5 ankle height Y
        6f,     // 6 ankle height Y
        8f,     // 7 x ankle pos
        8f,     // 8 x ankle pos
        6f,     // 9 x knee pos
        6f,     // 10 x knee pos
        2f,     // 11 foot dir X
        2f,     // 12 foot dir X
        1f,     // 13 foot pitch
        1f      // 14 foot pitch
    )

    fun compare(userFrames: List<FloatArray>, refFrames: List<FloatArray>): DTWResult {
        if (userFrames.isEmpty() || refFrames.isEmpty()) {
            return DTWResult(0, 0, 0, 0f, listOf(0, 0, 0), listOf(0, 0, 0), FloatArray(0), 0)
        }

        val uSmooth = smooth(userFrames)
        val rSmooth = smooth(refFrames)

        val n = uSmooth.size
        val m = rSmooth.size
        val w = max((max(n, m) * BAND_RATIO).roundToInt().coerceAtLeast(1), abs(n - m))
        val INF = Float.MAX_VALUE / 2f

        val featureSize = min(uSmooth[0].size, rSmooth[0].size)
            .coerceAtMost(FEATURE_RANGES.size)
            .coerceAtLeast(1)

        val dtw = Array(n + 1) { FloatArray(m + 1) { INF } }
        dtw[0][0] = 0f

        val parent = Array(n + 1) { ByteArray(m + 1) }
        val compAccum = Array(n + 1) { Array(m + 1) { FloatArray(featureSize) } }

        for (i in 1..n) {
            val jLow = max(1, i - w)
            val jHigh = min(m, i + w)
            for (j in jLow..jHigh) {
                val cost = normalizedEuclideanDist(uSmooth[i - 1], rSmooth[j - 1], featureSize)
                val compDist = componentDistances(uSmooth[i - 1], rSmooth[j - 1], featureSize)

                val c0 = dtw[i - 1][j - 1]
                val c1 = dtw[i - 1][j]
                val c2 = dtw[i][j - 1]
                val minCost = minOf(c0, c1, c2)

                val pi: Int; val pj: Int; val dir: Byte
                when (minCost) {
                    c0 -> { pi = i - 1; pj = j - 1; dir = 0 }
                    c1 -> { pi = i - 1; pj = j;     dir = 1 }
                    else -> { pi = i;   pj = j - 1; dir = 2 }
                }

                parent[i][j] = dir
                dtw[i][j] = minCost + cost
                for (c in 0 until featureSize) {
                    compAccum[i][j][c] = compAccum[pi][pj][c] + compDist[c]
                }
            }
        }

        // ── Backtrack: costos por segmento (bucket por índice de user) ──
        val segDtwTotal = FloatArray(3)
        val segDtwCount = IntArray(3)
        var ci = n; var cj = m
        while (ci > 0 && cj > 0) {
            val cost = normalizedEuclideanDist(uSmooth[ci - 1], rSmooth[cj - 1], featureSize)
            val seg = ((ci - 1) * 3 / n).coerceIn(0, 2)
            segDtwTotal[seg] += cost
            segDtwCount[seg]++
            when (parent[ci][cj].toInt()) {
                0 -> { ci--; cj-- }
                1 -> { ci-- }
                2 -> { cj-- }
                else -> break
            }
        }

        val pathLen = segDtwCount.sum().coerceAtLeast(1)
        val totalCost = dtw[n][m]

        // ── Costos por segmento con mapping lineal (sin DTW) ─────────────
        val segLinearTotal = FloatArray(3)
        val segLinearCount = IntArray(3)
        for (i in 0 until n) {
            val j = (i.toLong() * m / n).toInt().coerceIn(0, m - 1)
            val cost = normalizedEuclideanDist(uSmooth[i], rSmooth[j], featureSize)
            val seg = (i * 3 / n).coerceIn(0, 2)
            segLinearTotal[seg] += cost
            segLinearCount[seg]++
        }

        // ── Scores por segmento ──────────────────────────────────────────
        val segAlignment = IntArray(3) { s ->
            if (segDtwCount[s] == 0) 0
            else costToAlignScore(segDtwTotal[s] / segDtwCount[s])
        }
        val segRhythm = IntArray(3) { s ->
            val dtwAvg = if (segDtwCount[s] > 0) segDtwTotal[s] / segDtwCount[s] else 0f
            val linAvg = if (segLinearCount[s] > 0) segLinearTotal[s] / segLinearCount[s] else 0f
            val benefit = if (linAvg > 0.001f) ((linAvg - dtwAvg) / linAvg).coerceAtLeast(0f) else 0f
            benefitToRhythmScore(benefit)
        }

        // ── Scores globales ──────────────────────────────────────────────
        val alignmentAvg = totalCost / pathLen
        val alignmentScore = costToAlignScore(alignmentAvg)

        val overallLinearAvg = linearMappingAvgCost(uSmooth, rSmooth, featureSize)
        val overallBenefit = if (overallLinearAvg > 0.001f) {
            ((overallLinearAvg - alignmentAvg) / overallLinearAvg).coerceAtLeast(0f)
        } else 0f
        val rhythmScore = benefitToRhythmScore(overallBenefit)

        val finalScore = (ALIGN_WEIGHT * alignmentScore + RHYTHM_WEIGHT * rhythmScore)
            .toInt()
            .coerceIn(0, 100)

        val avgLen = (n + m) / 2f
        val normalizedCost = if (avgLen > 0) totalCost / avgLen else 0f

        val componentErrors = FloatArray(featureSize) { compAccum[n][m][it] / pathLen.toFloat() }
        val worstIdx = componentErrors.indices.maxByOrNull { componentErrors[it] } ?: 0

        return DTWResult(
            score = finalScore,
            rhythmScore = rhythmScore,
            alignmentScore = alignmentScore,
            normalizedCost = normalizedCost,
            segmentRhythm = segRhythm.toList(),
            segmentAlignment = segAlignment.toList(),
            componentErrors = componentErrors,
            worstComponentIndex = worstIdx
        )
    }

    private fun costToAlignScore(cost: Float): Int =
        (max(0f, 1f - cost / MAX_THRESHOLD) * 100).toInt().coerceIn(0, 100)

    private fun benefitToRhythmScore(benefit: Float): Int {
        val f = when {
            benefit <= RHYTHM_FULL_BENEFIT -> 1f
            benefit >= RHYTHM_ZERO_BENEFIT -> 0f
            else -> 1f - (benefit - RHYTHM_FULL_BENEFIT) /
                    (RHYTHM_ZERO_BENEFIT - RHYTHM_FULL_BENEFIT)
        }
        return (f * 100).toInt().coerceIn(0, 100)
    }

    private fun smooth(frames: List<FloatArray>): List<FloatArray> {
        val size = frames.size
        if (size <= 2) return frames
        val half = SMOOTH_WINDOW / 2
        val featSize = frames[0].size
        return List(size) { i ->
            val start = (i - half).coerceAtLeast(0)
            val end = (i + half + 1).coerceAtMost(size)
            val count = end - start
            val avg = FloatArray(featSize)
            for (k in start until end) {
                val f = frames[k]
                for (c in 0 until featSize) avg[c] += f[c]
            }
            for (c in 0 until featSize) avg[c] /= count.toFloat()
            avg
        }
    }

    private fun linearMappingAvgCost(
        userFrames: List<FloatArray>,
        refFrames: List<FloatArray>,
        featureSize: Int
    ): Float {
        val n = userFrames.size
        val m = refFrames.size
        if (n == 0 || m == 0) return 0f
        val steps = max(n, m)
        var total = 0f
        for (k in 0 until steps) {
            val i = (k.toLong() * n / steps).toInt().coerceIn(0, n - 1)
            val j = (k.toLong() * m / steps).toInt().coerceIn(0, m - 1)
            total += normalizedEuclideanDist(userFrames[i], refFrames[j], featureSize)
        }
        return total / steps
    }

    private fun normalizedEuclideanDist(v1: FloatArray, v2: FloatArray, size: Int): Float {
        var sum = 0.0
        for (i in 0 until size) {
            val range = FEATURE_RANGES.getOrElse(i) { 1f }
            val diff = ((v1[i] - v2[i]) / range).toDouble()
            sum += diff * diff
        }
        return sqrt(sum / size).toFloat()
    }

    private fun componentDistances(v1: FloatArray, v2: FloatArray, size: Int): FloatArray {
        return FloatArray(v1.size.coerceAtMost(size)) {
            val range = FEATURE_RANGES.getOrElse(it) { 1f }
            abs(v1[it] - v2[it]) / range
        }
    }
}
