package com.google.mediapipe.examples.poselandmarker.evaluation

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.acos
import kotlin.math.sqrt

object FeatureExtractor {

    private const val LEFT_HIP = 23
    private const val RIGHT_HIP = 24
    private const val LEFT_KNEE = 25
    private const val RIGHT_KNEE = 26
    private const val LEFT_ANKLE = 27
    private const val RIGHT_ANKLE = 28
    private const val LEFT_HEEL = 29
    private const val RIGHT_HEEL = 30
    private const val LEFT_FOOT_INDEX = 31
    private const val RIGHT_FOOT_INDEX = 32

    private const val MIN_VISIBILITY = 0.5f
    private const val MIN_VISIBILITY_FEET = 0.3f
    private val CRITICAL_INDICES = listOf(LEFT_HIP, RIGHT_HIP, LEFT_KNEE, RIGHT_KNEE, LEFT_ANKLE, RIGHT_ANKLE)

    /**
     * Extrae un vector de 15 características del frame actual:
     *  0: ángulo rodilla izq (grados)
     *  1: ángulo rodilla der (grados)
     *  2: inclinación pierna izq (cos vs vertical)
     *  3: inclinación pierna der (cos vs vertical)
     *  4: distancia relativa pies (normalizada por dist caderas)
     *  5: altura relativa pie izq (Y)
     *  6: altura relativa pie der (Y)
     *  7: posición X tobillo izq relativa al centro de caderas
     *  8: posición X tobillo der relativa al centro de caderas
     *  9: posición X rodilla izq relativa al centro de caderas
     * 10: posición X rodilla der relativa al centro de caderas
     * 11: orientación pie izq (dir X heel→toe, norm por hipDist)
     * 12: orientación pie der
     * 13: elevación pie izq (heel.y - toe.y, norm por hipDist; + = punta arriba)
     * 14: elevación pie der
     */
    fun extractFeatures(
        landmarks: List<NormalizedLandmark>,
        isMirrored: Boolean = false
    ): FloatArray? {
        if (landmarks.size < 33) return null

        for (idx in CRITICAL_INDICES) {
            if (landmarks[idx].visibility().orElse(0f) < MIN_VISIBILITY) return null
        }

        val lHip = landmarks[LEFT_HIP]
        val rHip = landmarks[RIGHT_HIP]
        val lKnee = landmarks[LEFT_KNEE]
        val rKnee = landmarks[RIGHT_KNEE]
        val lAnkle = landmarks[LEFT_ANKLE]
        val rAnkle = landmarks[RIGHT_ANKLE]

        val hipDist = euclidean(lHip.x(), lHip.y(), rHip.x(), rHip.y())
        if (hipDist < 0.001f) return null

        val hipCenterX = (lHip.x() + rHip.x()) / 2f

        val (lFootDir, lFootPitch) = footFeatures(landmarks[LEFT_HEEL], landmarks[LEFT_FOOT_INDEX], hipDist)
        val (rFootDir, rFootPitch) = footFeatures(landmarks[RIGHT_HEEL], landmarks[RIGHT_FOOT_INDEX], hipDist)

        val raw = floatArrayOf(
            angleDeg(lHip, lKnee, lAnkle),                                         // 0
            angleDeg(rHip, rKnee, rAnkle),                                          // 1
            cosineWithVertical(lAnkle.x(), lAnkle.y(), lKnee.x(), lKnee.y()),       // 2
            cosineWithVertical(rAnkle.x(), rAnkle.y(), rKnee.x(), rKnee.y()),       // 3
            euclidean(lAnkle.x(), lAnkle.y(), rAnkle.x(), rAnkle.y()) / hipDist,    // 4
            (lAnkle.y() - lHip.y()) / hipDist,                                      // 5
            (rAnkle.y() - rHip.y()) / hipDist,                                      // 6
            (lAnkle.x() - hipCenterX) / hipDist,                                    // 7
            (rAnkle.x() - hipCenterX) / hipDist,                                    // 8
            (lKnee.x() - hipCenterX) / hipDist,                                     // 9
            (rKnee.x() - hipCenterX) / hipDist,                                     // 10
            lFootDir,                                                                // 11
            rFootDir,                                                                // 12
            lFootPitch,                                                              // 13
            rFootPitch                                                               // 14
        )

        return if (isMirrored) mirrorFeatures(raw) else raw
    }

    /**
     * Si la fuente fue una imagen espejada (cámara frontal con flip), MediaPipe
     * etiqueta L/R invertido respecto a la anatomía del usuario. Aquí invertimos
     * el vector para dejar los valores como si provinieran de una imagen sin espejar:
     *   - Pares L/R se intercambian (heights, angles, etc.).
     *   - Features de posición X relativa se intercambian Y se niegan (lateralidad).
     *
     * Público para que DTWComparator pueda generar una variante espejada de la
     * referencia y detectar ejecuciones con lateralidad incorrecta (lift de rodilla
     * contraria, apertura de pie contrario, etc).
     */
    fun mirrorFeatures(f: FloatArray): FloatArray {
        val m = FloatArray(f.size)
        m[0] = f[1]         // knee angle L↔R
        m[1] = f[0]
        m[2] = f[3]         // leg inclination cos-vertical L↔R (Y-only, solo swap)
        m[3] = f[2]
        m[4] = f[4]         // feet distance (simétrico)
        m[5] = f[6]         // ankle Y height L↔R
        m[6] = f[5]
        m[7] = -f[8]        // ankle X rel hipCenter: swap + negar (invierte lateralidad)
        m[8] = -f[7]
        m[9] = -f[10]       // knee X rel hipCenter
        m[10] = -f[9]
        if (f.size >= 15) {
            m[11] = -f[12]  // foot dir X
            m[12] = -f[11]
            m[13] = f[14]   // foot pitch Y (solo swap)
            m[14] = f[13]
        }
        return m
    }

    /**
     * Si talón o punta no visible, devuelve (0, 0) — pie "neutro".
     * Ambos frames (user y ref) aplican la misma regla, así que tienden a coincidir.
     */
    private fun footFeatures(
        heel: NormalizedLandmark,
        toe: NormalizedLandmark,
        hipDist: Float
    ): Pair<Float, Float> {
        val heelVis = heel.visibility().orElse(0f)
        val toeVis = toe.visibility().orElse(0f)
        if (heelVis < MIN_VISIBILITY_FEET || toeVis < MIN_VISIBILITY_FEET) return 0f to 0f

        val dirX = (toe.x() - heel.x()) / hipDist
        val pitch = (heel.y() - toe.y()) / hipDist
        return dirX to pitch
    }

    private fun angleDeg(a: NormalizedLandmark, b: NormalizedLandmark, c: NormalizedLandmark): Float {
        val v1x = (a.x() - b.x()).toDouble()
        val v1y = (a.y() - b.y()).toDouble()
        val v2x = (c.x() - b.x()).toDouble()
        val v2y = (c.y() - b.y()).toDouble()
        val dot = v1x * v2x + v1y * v2y
        val mag1 = sqrt(v1x * v1x + v1y * v1y)
        val mag2 = sqrt(v2x * v2x + v2y * v2y)
        if (mag1 == 0.0 || mag2 == 0.0) return 0f
        return Math.toDegrees(acos((dot / (mag1 * mag2)).coerceIn(-1.0, 1.0))).toFloat()
    }

    private fun cosineWithVertical(fromX: Float, fromY: Float, toX: Float, toY: Float): Float {
        val vx = (toX - fromX).toDouble()
        val vy = (toY - fromY).toDouble()
        val mag = sqrt(vx * vx + vy * vy)
        if (mag == 0.0) return 0f
        return ((-vy) / mag).toFloat()
    }

    private fun euclidean(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        return sqrt(dx * dx + dy * dy).toFloat()
    }
}
