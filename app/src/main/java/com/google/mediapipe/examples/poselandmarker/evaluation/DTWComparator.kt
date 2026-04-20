package com.google.mediapipe.examples.poselandmarker.evaluation

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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

    /**
     * Zona muerta: costo promedio ≤ esto → alineación 100%.
     * Absorbe jitter de MediaPipe + variación anatómica entre usuario y referencia.
     */
    private const val ALIGN_NOISE_FLOOR = 0.09f

    /** Costo promedio ≥ esto → alineación 0%. */
    private const val ALIGN_MAX = 0.19f

    /**
     * Exponente de la curva de mapeo costo→score. >1 castiga más las diferencias
     * medianas (user hace algo distinto pero similar en promedio) sin afectar
     * ejecuciones casi-perfectas. 1.0 = lineal, 2.0 = cuadrática.
     */
    private const val ALIGN_CURVE_POWER = 2.0f

    /**
     * Banda Sakoe-Chiba: máximo desfase permitido entre user y ref como
     * fracción de max(n, m). Valor bajo fuerza path cerca de la diagonal,
     * castigando tempos discordantes (user lento matcheado contra inicio de ref).
     */
    private const val BAND_RATIO = 0.12f

    /** Ventana centrada para suavizado pre-DTW (reduce jitter de MediaPipe). */
    private const val SMOOTH_WINDOW = 5

    /**
     * Ritmo: desviación media del path DTW respecto a la diagonal ideal (j = i*m/n),
     * normalizada por max(n,m). Mide exclusivamente tempo — no contenido.
     *   - dev ≤ FULL → ritmo 100% (path cercano a diagonal, tempo consistente)
     *   - dev ≥ ZERO → ritmo 0% (path muy deformado, fuera de tempo)
     */
    private const val RHYTHM_FULL_DEV = 0.04f
    private const val RHYTHM_ZERO_DEV = 0.25f

    /** Peso de alineación vs ritmo en score combinado. */
    private const val ALIGN_WEIGHT = 0.6f
    private const val RHYTHM_WEIGHT = 0.4f

    /**
     * Cobertura de movimiento: compara energía cinética del user vs ref.
     * Detecta ejecuciones incompletas (user hizo sólo parte del paso) y aplica
     * multiplicador de penalización a los scores.
     *   - ratio ≥ FULL → sin penalización (factor 1.0)
     *   - ratio ≤ ZERO → penalización máxima (factor MIN)
     *   - lineal entre ambos
     */
    private const val COVERAGE_FULL_RATIO = 0.75f
    private const val COVERAGE_ZERO_RATIO = 0.25f
    private const val COVERAGE_MIN_FACTOR = 0.4f

    /**
     * Detección de ejecución especular (user hace movimiento con lado incorrecto).
     * Compara cost directo vs cost contra ref-espejada. Si el espejo matchea mejor,
     * la severidad escala con la diferencia relativa y multiplica alignment por
     * `(1 - severity)`.
     *   - severity ≥ MIRROR_FULL_SEVERITY → factor MIRROR_MIN_FACTOR (cap duro)
     *   - severity ≤ 0 → factor 1.0 (no penalización)
     */
    private const val MIRROR_FULL_SEVERITY = 0.35f
    private const val MIRROR_MIN_FACTOR = 0.15f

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

        // ── Backtrack: costos por user-frame + desviación de path ───────
        val rMirrored = rSmooth.map { FeatureExtractor.mirrorFeatures(it) }

        // Costos agregados por índice de user frame (balancea segmentos).
        val userFrameCostSum = FloatArray(n + 1)
        val userFrameCount = IntArray(n + 1)

        // Desviación de path: por step (natural sobre path).
        val segDevSum = FloatArray(3)
        val segDevCount = IntArray(3)

        val idealSlope = m.toFloat() / n
        val normDenom = max(n, m).toFloat()

        var directSum = 0f
        var mirrorSum = 0f
        var pathSteps = 0

        var ci = n; var cj = m
        while (ci > 0 && cj > 0) {
            val cost = normalizedEuclideanDist(uSmooth[ci - 1], rSmooth[cj - 1], featureSize)
            val mirrorCost = normalizedEuclideanDist(uSmooth[ci - 1], rMirrored[cj - 1], featureSize)

            userFrameCostSum[ci] += cost
            userFrameCount[ci]++
            directSum += cost
            mirrorSum += mirrorCost
            pathSteps++

            val seg = ((ci - 1) * 3 / n).coerceIn(0, 2)
            val idealJ = ci * idealSlope
            segDevSum[seg] += abs(cj - idealJ) / normDenom
            segDevCount[seg]++

            when (parent[ci][cj].toInt()) {
                0 -> { ci--; cj-- }
                1 -> { ci-- }
                2 -> { cj-- }
                else -> break
            }
        }

        val pathLen = pathSteps.coerceAtLeast(1)
        val totalCost = dtw[n][m]

        // Costo promedio por user-frame (cada frame pesa igual sin importar cuántos
        // ref-frames matcheó). Luego agrupo por segmento balanceado.
        val segCostSum = FloatArray(3)
        val segFrameCount = IntArray(3)
        for (i in 1..n) {
            if (userFrameCount[i] > 0) {
                val frameAvg = userFrameCostSum[i] / userFrameCount[i]
                val seg = ((i - 1) * 3 / n).coerceIn(0, 2)
                segCostSum[seg] += frameAvg
                segFrameCount[seg]++
            }
        }

        // ── Cobertura de movimiento (detecta ejecución incompleta) ───────
        val userEnergy = motionEnergy(uSmooth, featureSize)
        val refEnergy = motionEnergy(rSmooth, featureSize)
        val coverageRatio = if (refEnergy > 1e-4f) {
            (userEnergy / refEnergy).coerceAtLeast(0f)
        } else 1f
        val coverageFactor = coverageToFactor(coverageRatio)

        // ── Detección de ejecución especular ─────────────────────────────
        val directAvg = directSum / pathLen
        val mirrorAvg = mirrorSum / pathLen
        val mirrorFactor = mirrorToFactor(directAvg, mirrorAvg)

        // Factor combinado aplicado a alignment; rhythm sólo lleva cobertura.
        val alignFactor = coverageFactor * mirrorFactor

        // ── Scores por segmento ─────────────────────────────────────────
        val segAlignment = IntArray(3) { s ->
            if (segFrameCount[s] == 0) 0
            else applyFactor(costToAlignScore(segCostSum[s] / segFrameCount[s]), alignFactor)
        }
        val segRhythm = IntArray(3) { s ->
            if (segDevCount[s] == 0) 0
            else applyFactor(deviationToRhythmScore(segDevSum[s] / segDevCount[s]), coverageFactor)
        }

        // ── Scores globales ──────────────────────────────────────────────
        val totalFrames = segFrameCount.sum().coerceAtLeast(1)
        val alignmentAvg = segCostSum.sum() / totalFrames
        val alignmentScore = applyFactor(costToAlignScore(alignmentAvg), alignFactor)

        val overallDev = segDevSum.sum() / pathLen
        val rhythmScore = applyFactor(deviationToRhythmScore(overallDev), coverageFactor)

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

    private fun costToAlignScore(cost: Float): Int {
        if (cost <= ALIGN_NOISE_FLOOR) return 100
        if (cost >= ALIGN_MAX) return 0
        val linearF = 1f - (cost - ALIGN_NOISE_FLOOR) / (ALIGN_MAX - ALIGN_NOISE_FLOOR)
        val curved = linearF.toDouble().pow(ALIGN_CURVE_POWER.toDouble()).toFloat()
        return (curved * 100).toInt().coerceIn(0, 100)
    }

    private fun deviationToRhythmScore(dev: Float): Int {
        val f = when {
            dev <= RHYTHM_FULL_DEV -> 1f
            dev >= RHYTHM_ZERO_DEV -> 0f
            else -> 1f - (dev - RHYTHM_FULL_DEV) / (RHYTHM_ZERO_DEV - RHYTHM_FULL_DEV)
        }
        return (f * 100).toInt().coerceIn(0, 100)
    }

    private fun coverageToFactor(ratio: Float): Float {
        return when {
            ratio >= COVERAGE_FULL_RATIO -> 1f
            ratio <= COVERAGE_ZERO_RATIO -> COVERAGE_MIN_FACTOR
            else -> {
                val t = (ratio - COVERAGE_ZERO_RATIO) / (COVERAGE_FULL_RATIO - COVERAGE_ZERO_RATIO)
                COVERAGE_MIN_FACTOR + t * (1f - COVERAGE_MIN_FACTOR)
            }
        }
    }

    private fun applyFactor(score: Int, factor: Float): Int =
        (score * factor).toInt().coerceIn(0, 100)

    /**
     * Si el cost contra referencia espejada es sensiblemente menor que contra la
     * directa, el user ejecutó el movimiento con el lado incorrecto.
     * severity = (direct - mirror) / direct.
     */
    private fun mirrorToFactor(directAvg: Float, mirrorAvg: Float): Float {
        if (directAvg <= 1e-4f || mirrorAvg >= directAvg) return 1f
        val severity = ((directAvg - mirrorAvg) / directAvg).coerceIn(0f, 1f)
        return when {
            severity >= MIRROR_FULL_SEVERITY -> MIRROR_MIN_FACTOR
            else -> {
                val t = severity / MIRROR_FULL_SEVERITY
                1f - t * (1f - MIRROR_MIN_FACTOR)
            }
        }
    }

    private fun motionEnergy(frames: List<FloatArray>, featureSize: Int): Float {
        if (frames.size < 2) return 0f
        var total = 0f
        for (i in 1 until frames.size) {
            total += normalizedEuclideanDist(frames[i], frames[i - 1], featureSize)
        }
        return total / (frames.size - 1)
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
