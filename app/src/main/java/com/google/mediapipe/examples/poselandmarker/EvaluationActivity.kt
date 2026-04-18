package com.google.mediapipe.examples.poselandmarker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mediapipe.examples.poselandmarker.databinding.ActivityEvaluationBinding
import com.google.mediapipe.examples.poselandmarker.evaluation.DTWComparator
import com.google.mediapipe.examples.poselandmarker.evaluation.FeatureExtractor
import com.google.mediapipe.examples.poselandmarker.evaluation.ReferenceManager
import com.google.mediapipe.tasks.vision.core.RunningMode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class EvaluationActivity : AppCompatActivity(), PoseLandmarkerHelper.LandmarkerListener {

    companion object {
        private const val TAG = "EvaluationActivity"
        private const val RECORDING_DURATION_MS = 5000L
        private const val COUNTDOWN_SECONDS = 3
    }

    private lateinit var binding: ActivityEvaluationBinding
    private lateinit var backgroundExecutor: ExecutorService

    private var stepId: String = ""
    private var stepName: String = ""
    private var cameraFacing = CameraSelector.LENS_FACING_FRONT

    private lateinit var poseLandmarkerHelper: PoseLandmarkerHelper
    private var cameraProvider: ProcessCameraProvider? = null

    private val handler = Handler(Looper.getMainLooper())

    // Real-time feature capture
    @Volatile private var isCapturing = false
    private val capturedFrames = mutableListOf<FloatArray>()
    private var totalLiveFrames = 0
    private var captureStartTime = 0L

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCameraFlow() else {
            Toast.makeText(this, "Se necesita permiso de cámara", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEvaluationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        stepId = intent.getStringExtra("step_id") ?: ""
        stepName = intent.getStringExtra("step_name") ?: ""
        binding.tvStepName.text = stepName

        backgroundExecutor = Executors.newSingleThreadExecutor()

        binding.btnBack.setOnClickListener { finish() }
        binding.btnFlipCamera.setOnClickListener {
            cameraFacing = if (cameraFacing == CameraSelector.LENS_FACING_BACK)
                CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            startCamera()
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCameraFlow()
        } else {
            requestPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCameraFlow() {
        backgroundExecutor.execute {
            poseLandmarkerHelper = PoseLandmarkerHelper(
                context = this,
                runningMode = RunningMode.LIVE_STREAM,
                minPoseDetectionConfidence = 0.5f,
                minPoseTrackingConfidence = 0.5f,
                minPosePresenceConfidence = 0.5f,
                currentDelegate = PoseLandmarkerHelper.DELEGATE_CPU,
                poseLandmarkerHelperListener = this
            )
        }
        startCamera()
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
            bindCameraUseCases()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCameraUseCases() {
        val cp = cameraProvider ?: return
        cp.unbindAll()

        val selector = CameraSelector.Builder().requireLensFacing(cameraFacing).build()

        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .build()

        val imageAnalysis = ImageAnalysis.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
            .also { it.setAnalyzer(backgroundExecutor) { image -> detectPose(image) } }

        try {
            cp.bindToLifecycle(this, selector, preview, imageAnalysis)
            preview.setSurfaceProvider(binding.viewFinder.surfaceProvider)
            binding.overlay.scaleX = 1f
            startCountdown()
        } catch (e: Exception) {
            Log.e(TAG, "Camera bind failed", e)
            Toast.makeText(this, "Error al iniciar la cámara", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun detectPose(imageProxy: ImageProxy) {
        if (this::poseLandmarkerHelper.isInitialized) {
            // Se mantiene el flip para que overlay quede alineado con preview.
            // El desfase L/R vs referencia se corrige en FeatureExtractor con isMirrored=true.
            poseLandmarkerHelper.detectLiveStream(
                imageProxy = imageProxy,
                isFrontCamera = cameraFacing == CameraSelector.LENS_FACING_FRONT
            )
        }
    }

    // ── Countdown ────────────────────────────────────────────────────────

    private fun startCountdown() {
        binding.tvCountdown.visibility = View.VISIBLE
        binding.tvStatus.visibility = View.VISIBLE
        binding.tvStatus.text = "Prepárate..."

        object : CountDownTimer((COUNTDOWN_SECONDS * 1000).toLong(), 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val secondsLeft = (millisUntilFinished / 1000).toInt() + 1
                binding.tvCountdown.text = secondsLeft.toString()
            }

            override fun onFinish() {
                binding.tvCountdown.visibility = View.GONE
                binding.tvStatus.visibility = View.GONE
                startCapture()
            }
        }.start()
    }

    // ── Capture ─────────────────────────────────────────────────────────

    private fun startCapture() {
        synchronized(capturedFrames) {
            capturedFrames.clear()
            totalLiveFrames = 0
        }
        captureStartTime = System.currentTimeMillis()
        isCapturing = true

        binding.recordingBar.visibility = View.VISIBLE
        startProgressTimer()

        handler.postDelayed({ stopCapture() }, RECORDING_DURATION_MS)
    }

    private fun stopCapture() {
        isCapturing = false
        onCaptureFinished()
    }

    private fun startProgressTimer() {
        val startTime = System.currentTimeMillis()
        val updater = object : Runnable {
            override fun run() {
                val elapsed = System.currentTimeMillis() - startTime
                val progress = ((elapsed.toFloat() / RECORDING_DURATION_MS) * 100).toInt().coerceIn(0, 100)
                binding.progressRecording.progress = progress
                binding.tvTimer.text = String.format("%.1f / 5.0 s", elapsed / 1000f)
                if (elapsed < RECORDING_DURATION_MS) {
                    handler.postDelayed(this, 100)
                }
            }
        }
        handler.post(updater)
    }

    // ── Post-capture processing ─────────────────────────────────────────

    private fun onCaptureFinished() {
        binding.recordingBar.visibility = View.GONE
        binding.analyzingOverlay.visibility = View.VISIBLE

        cameraProvider?.unbindAll()

        backgroundExecutor.execute {
            try {
                val processingStart = System.currentTimeMillis()

                val userFrames: List<FloatArray>
                val total: Int
                synchronized(capturedFrames) {
                    userFrames = capturedFrames.toList()
                    total = totalLiveFrames
                }

                val validCount = userFrames.size
                val invalidRatio = if (total > 0) 1f - (validCount.toFloat() / total) else 1f

                if (invalidRatio > 0.3f) {
                    runOnUiThread {
                        binding.analyzingOverlay.visibility = View.GONE
                        Toast.makeText(
                            this,
                            "No se pudo analizar. Asegúrate de que tus piernas sean visibles.",
                            Toast.LENGTH_LONG
                        ).show()
                        finish()
                    }
                    return@execute
                }

                val refFrames = ReferenceManager.loadReference(this, stepId)
                if (refFrames == null || refFrames.isEmpty()) {
                    runOnUiThread {
                        Toast.makeText(this, "No se encontró la referencia", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    return@execute
                }

                val dtwResult = DTWComparator.compare(userFrames, refFrames)
                val processingTimeMs = System.currentTimeMillis() - processingStart
                val resultWithTime = dtwResult.copy(processingTimeMs = processingTimeMs)

                runOnUiThread {
                    navigateToResults(resultWithTime)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Processing error", e)
                runOnUiThread {
                    Toast.makeText(this, "Error al procesar: ${e.message}", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
    }

    private fun navigateToResults(result: com.google.mediapipe.examples.poselandmarker.evaluation.DTWResult) {
        val intent = Intent(this, ResultActivity::class.java).apply {
            putExtra("step_id", stepId)
            putExtra("step_name", stepName)
            putExtra("score", result.score)
            putExtra("rhythm_score", result.rhythmScore)
            putExtra("alignment_score", result.alignmentScore)
            putExtra("normalized_cost", result.normalizedCost)
            putExtra("segment_rhythm", result.segmentRhythm.toIntArray())
            putExtra("segment_alignment", result.segmentAlignment.toIntArray())
            putExtra("component_errors", result.componentErrors)
            putExtra("worst_component", result.worstComponentIndex)
            putExtra("processing_time_ms", result.processingTimeMs)
        }
        startActivity(intent)
        finish()
    }

    // ── PoseLandmarkerHelper callbacks ───────────────────────────────────

    override fun onResults(resultBundle: PoseLandmarkerHelper.ResultBundle) {
        val poseLandmarkerResult = resultBundle.results.first()

        // Capture features in real-time during recording
        if (isCapturing && poseLandmarkerResult.landmarks().isNotEmpty()) {
            synchronized(capturedFrames) {
                totalLiveFrames++
                val isMirrored = cameraFacing == CameraSelector.LENS_FACING_FRONT
                val features = FeatureExtractor.extractFeatures(
                    poseLandmarkerResult.landmarks()[0],
                    isMirrored = isMirrored
                )
                if (features != null) {
                    capturedFrames.add(features)
                }
            }
        }

        runOnUiThread {
            binding.overlay.setResults(
                poseLandmarkerResult,
                resultBundle.inputImageHeight,
                resultBundle.inputImageWidth,
                RunningMode.LIVE_STREAM
            )
            binding.overlay.invalidate()
        }
    }

    override fun onError(error: String, errorCode: Int) {
        runOnUiThread {
            Log.e(TAG, "PoseLandmarker error: $error")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (this::poseLandmarkerHelper.isInitialized) {
            poseLandmarkerHelper.clearPoseLandmarker()
        }
        backgroundExecutor.shutdown()
    }
}
