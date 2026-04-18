package com.google.mediapipe.examples.poselandmarker.evaluation

import android.content.Context
import android.net.Uri
import com.google.mediapipe.examples.poselandmarker.PoseLandmarkerHelper
import com.google.mediapipe.tasks.vision.core.RunningMode

data class VideoProcessingResult(
    val frames: List<FloatArray>,
    val fps: Int,
    val totalFrames: Int,
    val validFrames: Int,
    val invalidRatio: Float
)

object VideoProcessor {

    private const val INFERENCE_INTERVAL_MS = 33L   // ~30 fps

    /**
     * Procesa un video con MediaPipe en modo VIDEO, extrayendo un vector
     * de 15 características por frame usando FeatureExtractor.
     */
    fun processVideo(context: Context, videoUri: Uri): VideoProcessingResult {
        val helper = PoseLandmarkerHelper(
            context = context,
            runningMode = RunningMode.VIDEO,
            minPoseDetectionConfidence = 0.5f,
            minPoseTrackingConfidence = 0.5f,
            minPosePresenceConfidence = 0.5f,
            currentDelegate = PoseLandmarkerHelper.DELEGATE_CPU
        )

        val resultBundle = helper.detectVideoFile(videoUri, INFERENCE_INTERVAL_MS)
        helper.clearPoseLandmarker()

        if (resultBundle == null) {
            return VideoProcessingResult(emptyList(), 30, 0, 0, 1f)
        }

        val allResults = resultBundle.results
        val features = mutableListOf<FloatArray>()
        var validCount = 0

        for (result in allResults) {
            if (result.landmarks().isNotEmpty()) {
                val featureVec = FeatureExtractor.extractFeatures(result.landmarks()[0])
                if (featureVec != null) {
                    features.add(featureVec)
                    validCount++
                }
            }
        }

        val totalFrames = allResults.size
        val invalidRatio = if (totalFrames > 0) 1f - (validCount.toFloat() / totalFrames) else 1f

        return VideoProcessingResult(features, (1000 / INFERENCE_INTERVAL_MS).toInt(), totalFrames, validCount, invalidRatio)
    }
}
