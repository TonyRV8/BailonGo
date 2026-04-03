package com.google.mediapipe.examples.poselandmarker.evaluation

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class DTWResult(
    val score: Int,
    val normalizedCost: Float,
    val segmentCosts: List<Float>,
    val componentErrors: FloatArray,
    val worstComponentIndex: Int,
    val processingTimeMs: Long = 0
) {
    companion object {
        val COMPONENT_NAMES = arrayOf(
            "la flexión de tu rodilla izquierda",       // 0
            "la flexión de tu rodilla derecha",          // 1
            "la inclinación de tu pierna izquierda",     // 2
            "la inclinación de tu pierna derecha",       // 3
            "la distancia entre tus pies",               // 4
            "la altura de tu pie izquierdo",             // 5
            "la altura de tu pie derecho",               // 6
            "la posición lateral de tu pie izquierdo",   // 7
            "la posición lateral de tu pie derecho",     // 8
            "la posición lateral de tu rodilla izquierda", // 9
            "la posición lateral de tu rodilla derecha"    // 10
        )
    }
}

object DTWComparator {

    /**
     * MAX_THRESHOLD: distancia euclidiana normalizada promedio por frame
     * donde el score llega a 0%.
     * Con rangos normalizados, ~0.30 = poses completamente distintas.
     */
    private const val MAX_THRESHOLD = 0.30f
    private const val BAND_RATIO = 0.25f

    /**
     * Rangos de cada componente del feature vector, usados para normalizar
     * la distancia euclidiana para que cada feature contribuya equitativamente.
     *
     * Sin esto, ángulos (0-180°) dominan sobre ratios (-4 a +4).
     */
    private val FEATURE_RANGES = floatArrayOf(
        120f,   // 0: knee angle (rango ~60°-180°)
        120f,   // 1: knee angle
        2f,     // 2: leg inclination cosine (-1 a 1)
        2f,     // 3: leg inclination cosine
        5f,     // 4: feet distance ratio (0 a ~5)
        6f,     // 5: height ratio Y (~0 a ~6)
        6f,     // 6: height ratio Y
        8f,     // 7: x ankle pos (-4 a +4)
        8f,     // 8: x ankle pos
        6f,     // 9: x knee pos (-3 a +3)
        6f      // 10: x knee pos
    )

    fun compare(userFrames: List<FloatArray>, refFrames: List<FloatArray>): DTWResult {
        val n = userFrames.size
        val m = refFrames.size
        val w = max((max(n, m) * BAND_RATIO).roundToInt().coerceAtLeast(1), abs(n - m))
        val INF = Float.MAX_VALUE / 2f
        val featureSize = userFrames.firstOrNull()?.size ?: 11

        val dtw = Array(n + 1) { FloatArray(m + 1) { INF } }
        dtw[0][0] = 0f

        val compAccum = Array(n + 1) { Array(m + 1) { FloatArray(featureSize) } }

        for (i in 1..n) {
            val jLow = max(1, i - w)
            val jHigh = min(m, i + w)
            for (j in jLow..jHigh) {
                val cost = normalizedEuclideanDist(userFrames[i - 1], refFrames[j - 1])
                val compDist = componentDistances(userFrames[i - 1], refFrames[j - 1])

                val c0 = dtw[i - 1][j - 1]
                val c1 = dtw[i - 1][j]
                val c2 = dtw[i][j - 1]
                val minCost = minOf(c0, c1, c2)

                val (pi, pj) = when (minCost) {
                    c0 -> Pair(i - 1, j - 1)
                    c1 -> Pair(i - 1, j)
                    else -> Pair(i, j - 1)
                }

                dtw[i][j] = minCost + cost
                for (c in 0 until featureSize) {
                    compAccum[i][j][c] = compAccum[pi][pj][c] + compDist[c]
                }
            }
        }

        val totalCost = dtw[n][m]
        val avgLen = (n + m) / 2f
        val normalizedCost = if (avgLen > 0) totalCost / avgLen else 0f
        val scoreFloat = max(0f, 1f - (normalizedCost / MAX_THRESHOLD))
        val score = (scoreFloat * 100).toInt().coerceIn(0, 100)

        val pathLen = avgLen.coerceAtLeast(1f)
        val componentErrors = FloatArray(featureSize) { compAccum[n][m][it] / pathLen }
        val worstIdx = componentErrors.indices.maxByOrNull { componentErrors[it] } ?: 0

        val segmentCosts = calculateSegmentCosts(userFrames, refFrames)

        return DTWResult(score, normalizedCost, segmentCosts, componentErrors, worstIdx)
    }

    /**
     * Distancia euclidiana normalizada: cada componente se divide por su rango
     * esperado antes de calcular la distancia, para que todas contribuyan
     * equitativamente sin importar sus unidades.
     *
     * Resultado: 0.0 = idéntico, >0.3 = muy diferente.
     */
    private fun normalizedEuclideanDist(v1: FloatArray, v2: FloatArray): Float {
        var sum = 0.0
        for (i in v1.indices) {
            val range = FEATURE_RANGES.getOrElse(i) { 1f }
            val diff = ((v1[i] - v2[i]) / range).toDouble()
            sum += diff * diff
        }
        return sqrt(sum / v1.size).toFloat()
    }

    /** Distancia absoluta por componente, normalizada por rango. */
    private fun componentDistances(v1: FloatArray, v2: FloatArray): FloatArray {
        return FloatArray(v1.size) {
            val range = FEATURE_RANGES.getOrElse(it) { 1f }
            abs(v1[it] - v2[it]) / range
        }
    }

    private fun calculateSegmentCosts(
        userFrames: List<FloatArray>,
        refFrames: List<FloatArray>
    ): List<Float> {
        val n = userFrames.size
        val m = refFrames.size
        if (n == 0 || m == 0) return listOf(0f, 0f, 0f)

        return (0 until 3).map { seg ->
            val uStart = seg * n / 3
            val uEnd = if (seg == 2) n else (seg + 1) * n / 3
            if (uEnd <= uStart) return@map 0f

            var total = 0f
            var count = 0
            for (i in uStart until uEnd) {
                val j = (i.toLong() * m / n).toInt().coerceIn(0, m - 1)
                total += normalizedEuclideanDist(userFrames[i], refFrames[j])
                count++
            }
            if (count > 0) total / count else 0f
        }
    }
}
