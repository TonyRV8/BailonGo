package com.google.mediapipe.examples.poselandmarker

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.google.mediapipe.examples.poselandmarker.databinding.ActivityEvaluationBinding
import com.google.mediapipe.examples.poselandmarker.evaluation.DTWComparator
import com.google.mediapipe.examples.poselandmarker.evaluation.ReferenceManager
import com.google.mediapipe.examples.poselandmarker.evaluation.VideoProcessor
import com.google.mediapipe.tasks.vision.core.RunningMode
import java.io.File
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
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var recordingFile: File? = null

    private val handler = Handler(Looper.getMainLooper())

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

    @SuppressLint("UnsafeOptInUsageError")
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

        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD))
            .build()
        videoCapture = VideoCapture.withOutput(recorder)

        try {
            cp.bindToLifecycle(this, selector, preview, imageAnalysis, videoCapture)
            preview.setSurfaceProvider(binding.viewFinder.surfaceProvider)
            startCountdown()
        } catch (e: Exception) {
            // Fallback: sin ImageAnalysis si el dispositivo no soporta 3 use cases
            Log.w(TAG, "3 use cases not supported, falling back to 2", e)
            cp.unbindAll()
            try {
                cp.bindToLifecycle(this, selector, preview, videoCapture)
                preview.setSurfaceProvider(binding.viewFinder.surfaceProvider)
                startCountdown()
            } catch (e2: Exception) {
                Log.e(TAG, "Camera bind failed", e2)
                Toast.makeText(this, "Error al iniciar la cámara", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun detectPose(imageProxy: ImageProxy) {
        if (this::poseLandmarkerHelper.isInitialized) {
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
                startRecording()
            }
        }.start()
    }

    // ── Recording ────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = videoCapture ?: return

        recordingFile = File(cacheDir, "user_recording_${System.currentTimeMillis()}.mp4")
        val outputOptions = FileOutputOptions.Builder(recordingFile!!).build()

        activeRecording = vc.output
            .prepareRecording(this, outputOptions)
            .start(ContextCompat.getMainExecutor(this)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    if (event.hasError()) {
                        Log.e(TAG, "Recording error: ${event.error}")
                        Toast.makeText(this, "Error al grabar", Toast.LENGTH_SHORT).show()
                    } else {
                        onRecordingFinished()
                    }
                }
            }

        binding.recordingBar.visibility = View.VISIBLE
        startProgressTimer()

        handler.postDelayed({ stopRecording() }, RECORDING_DURATION_MS)
    }

    private fun stopRecording() {
        activeRecording?.stop()
        activeRecording = null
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

    // ── Post-recording processing ────────────────────────────────────────

    private fun onRecordingFinished() {
        binding.recordingBar.visibility = View.GONE
        binding.analyzingOverlay.visibility = View.VISIBLE

        // Unbind camera to free resources for video processing
        cameraProvider?.unbindAll()

        backgroundExecutor.execute {
            try {
                val processingStart = System.currentTimeMillis()

                val file = recordingFile ?: return@execute
                val videoUri = android.net.Uri.fromFile(file)

                val userResult = VideoProcessor.processVideo(this, videoUri)

                // Clean up temp file
                file.delete()

                if (userResult.invalidRatio > 0.3f) {
                    runOnUiThread {
                        binding.analyzingOverlay.visibility = View.GONE
                        Toast.makeText(
                            this,
                            "No se pudo analizar el video. Asegúrate de que tus piernas sean visibles.",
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

                val dtwResult = DTWComparator.compare(userResult.frames, refFrames)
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
            putExtra("normalized_cost", result.normalizedCost)
            putExtra("segment_costs", result.segmentCosts.toFloatArray())
            putExtra("component_errors", result.componentErrors)
            putExtra("worst_component", result.worstComponentIndex)
            putExtra("processing_time_ms", result.processingTimeMs)
        }
        startActivity(intent)
        finish()
    }

    // ── PoseLandmarkerHelper callbacks ───────────────────────────────────

    override fun onResults(resultBundle: PoseLandmarkerHelper.ResultBundle) {
        runOnUiThread {
            val poseLandmarkerResult = resultBundle.results.first()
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
