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

    private const val MIN_VISIBILITY = 0.5f
    private val CRITICAL_INDICES = listOf(LEFT_HIP, RIGHT_HIP, LEFT_KNEE, RIGHT_KNEE, LEFT_ANKLE, RIGHT_ANKLE)

    /**
     * Extrae un vector de 11 características del frame actual:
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
     */
    fun extractFeatures(landmarks: List<NormalizedLandmark>): FloatArray? {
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

        return floatArrayOf(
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
            (rKnee.x() - hipCenterX) / hipDist                                      // 10
        )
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
