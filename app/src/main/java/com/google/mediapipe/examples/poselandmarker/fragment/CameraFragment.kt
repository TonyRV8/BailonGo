package com.google.mediapipe.examples.poselandmarker.fragment

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Toast
import androidx.camera.core.Preview
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Camera
import androidx.camera.core.AspectRatio
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.Navigation
import androidx.navigation.fragment.findNavController
import com.google.mediapipe.examples.poselandmarker.PoseLandmarkerHelper
import com.google.mediapipe.examples.poselandmarker.MainViewModel
import com.google.mediapipe.examples.poselandmarker.R
import com.google.mediapipe.examples.poselandmarker.databinding.FragmentCameraBinding
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

class CameraFragment : Fragment(), PoseLandmarkerHelper.LandmarkerListener {

    companion object {
        private const val TAG = "CameraFragment"
        /** Umbral estricto: ambos brazos deben superar este valor simultáneamente */
        private const val ARM_SIMILARITY_THRESHOLD = 0.96
    }

    private var _fragmentCameraBinding: FragmentCameraBinding? = null
    private val fragmentCameraBinding get() = _fragmentCameraBinding!!

    private lateinit var poseLandmarkerHelper: PoseLandmarkerHelper
    private val viewModel: MainViewModel by activityViewModels()
    private var preview: Preview? = null
    private var imageAnalyzer: ImageAnalysis? = null
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraFacing = CameraSelector.LENS_FACING_FRONT

    private var moveType: String = "all"
    private var referenceLandmarks: List<NormalizedLandmark>? = null
    private var referenceBitmap: Bitmap? = null


    private lateinit var backgroundExecutor: ExecutorService

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    override fun onResume() {
        super.onResume()
        if (!PermissionsFragment.hasPermissions(requireContext())) {
            Navigation.findNavController(requireActivity(), R.id.fragment_container)
                .navigate(R.id.action_camera_to_permissions)
        }
        backgroundExecutor.execute {
            if (this::poseLandmarkerHelper.isInitialized && poseLandmarkerHelper.isClose()) {
                poseLandmarkerHelper.setupPoseLandmarker()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (this::poseLandmarkerHelper.isInitialized) {
            viewModel.setMinPoseDetectionConfidence(poseLandmarkerHelper.minPoseDetectionConfidence)
            viewModel.setMinPoseTrackingConfidence(poseLandmarkerHelper.minPoseTrackingConfidence)
            viewModel.setMinPosePresenceConfidence(poseLandmarkerHelper.minPosePresenceConfidence)
            viewModel.setDelegate(poseLandmarkerHelper.currentDelegate)
            backgroundExecutor.execute { poseLandmarkerHelper.clearPoseLandmarker() }
        }
    }

    override fun onDestroyView() {
        _fragmentCameraBinding = null
        super.onDestroyView()
        backgroundExecutor.shutdown()
        backgroundExecutor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _fragmentCameraBinding = FragmentCameraBinding.inflate(inflater, container, false)
        return fragmentCameraBinding.root
    }

    @SuppressLint("MissingPermission")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        moveType = arguments?.getString("move_type") ?: "all"

        backgroundExecutor = Executors.newSingleThreadExecutor()

        fragmentCameraBinding.viewFinder.post { setUpCamera() }

        backgroundExecutor.execute {
            poseLandmarkerHelper = PoseLandmarkerHelper(
                context = requireContext(),
                runningMode = RunningMode.LIVE_STREAM,
                minPoseDetectionConfidence = viewModel.currentMinPoseDetectionConfidence,
                minPoseTrackingConfidence = viewModel.currentMinPoseTrackingConfidence,
                minPosePresenceConfidence = viewModel.currentMinPosePresenceConfidence,
                currentDelegate = viewModel.currentDelegate,
                poseLandmarkerHelperListener = this
            )
            if (isPostureTestMode()) loadReferenceImage()
        }

        fragmentCameraBinding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        if (isPostureTestMode()) {
            fragmentCameraBinding.btnShowReference.visibility = View.VISIBLE
            fragmentCameraBinding.btnShowReference.setOnClickListener {
                val overlay = fragmentCameraBinding.referenceOverlay
                if (overlay.visibility == View.VISIBLE) {
                    overlay.visibility = View.GONE
                    fragmentCameraBinding.btnShowReference.text = "Ver Referencia"
                } else {
                    referenceBitmap?.let {
                        fragmentCameraBinding.ivReference.setImageBitmap(it)
                        overlay.visibility = View.VISIBLE
                        fragmentCameraBinding.btnShowReference.text = "Cerrar Referencia"
                    }
                }
            }
            val closeOverlay = {
                fragmentCameraBinding.referenceOverlay.visibility = View.GONE
                fragmentCameraBinding.btnShowReference.text = "Ver Referencia"
            }
            fragmentCameraBinding.btnHideReferenceCenter.setOnClickListener { closeOverlay() }
            fragmentCameraBinding.btnCloseReference.setOnClickListener { closeOverlay() }
        }

        initBottomSheetControls()
    }

    // -------------------------------------------------------------------------
    // Posture test helpers
    // -------------------------------------------------------------------------

    private fun isPostureTestMode() =
        moveType == "posture_test" || moveType == "posture_test_2" || moveType == "posture_test_3"

    private fun loadReferenceImage() {
        val fileName = when (moveType) {
            "posture_test_2" -> "pruebita2.jpg"
            "posture_test_3" -> "pruebita3.jpg"
            else -> "pruebita.jpg"
        }
        try {
            val internalFile = File(requireContext().filesDir, fileName)
            referenceBitmap = if (internalFile.exists()) {
                BitmapFactory.decodeFile(internalFile.absolutePath)
            } else {
                requireContext().assets.open(fileName).use { BitmapFactory.decodeStream(it) }
            }

            val imageHelper = PoseLandmarkerHelper(
                context = requireContext(),
                runningMode = RunningMode.IMAGE,
                minPoseDetectionConfidence = 0.5f,
                currentDelegate = PoseLandmarkerHelper.DELEGATE_CPU
            )
            referenceBitmap?.let { bmp ->
                val result = imageHelper.detectImage(bmp)
                if (result != null && result.results.isNotEmpty() &&
                    result.results[0].landmarks().isNotEmpty()
                ) {
                    referenceLandmarks = result.results[0].landmarks()[0]
                    activity?.runOnUiThread {
                        Toast.makeText(requireContext(), "Referencia cargada", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    activity?.runOnUiThread {
                        Toast.makeText(requireContext(), "No se detectó pose en la referencia", Toast.LENGTH_LONG).show()
                    }
                }
            }
            imageHelper.clearPoseLandmarker()
        } catch (e: Exception) {
            Log.e(TAG, "Error cargando imagen de referencia $fileName: ${e.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Similarity: coseno de vectores de brazos (escala-invariante)
    // -------------------------------------------------------------------------

    private data class ArmSimilarityResult(
        val leftArm: Double,
        val rightArm: Double,
        val overall: Double,
        val bothCorrect: Boolean
    )

    /**
     * Compara solo los vectores de los brazos (Hombro→Codo y Codo→Muñeca).
     * La similitud coseno es invariante a la escala, por lo que la distancia
     * del usuario a la cámara no afecta el resultado.
     * Requiere que AMBOS brazos superen el umbral simultáneamente.
     */
    private fun calculateArmSimilarity(
        current: List<NormalizedLandmark>,
        reference: List<NormalizedLandmark>
    ): ArmSimilarityResult {
        fun vec(p1: Int, p2: Int, list: List<NormalizedLandmark>): Pair<Double, Double> =
            Pair(
                (list[p2].x() - list[p1].x()).toDouble(),
                (list[p2].y() - list[p1].y()).toDouble()
            )

        fun cosineSim(v1: Pair<Double, Double>, v2: Pair<Double, Double>): Double {
            val dot = v1.first * v2.first + v1.second * v2.second
            val mag1 = sqrt(v1.first * v1.first + v1.second * v1.second)
            val mag2 = sqrt(v2.first * v2.first + v2.second * v2.second)
            if (mag1 == 0.0 || mag2 == 0.0) return 0.0
            return (dot / (mag1 * mag2)).coerceIn(0.0, 1.0)
        }

        // Brazo izquierdo: hombro(11)→codo(13), codo(13)→muñeca(15)
        val leftShoulderElbow = cosineSim(vec(11, 13, current), vec(11, 13, reference))
        val leftElbowWrist    = cosineSim(vec(13, 15, current), vec(13, 15, reference))
        val leftArm = (leftShoulderElbow + leftElbowWrist) / 2.0

        // Brazo derecho: hombro(12)→codo(14), codo(14)→muñeca(16)
        val rightShoulderElbow = cosineSim(vec(12, 14, current), vec(12, 14, reference))
        val rightElbowWrist    = cosineSim(vec(14, 16, current), vec(14, 16, reference))
        val rightArm = (rightShoulderElbow + rightElbowWrist) / 2.0

        val overall = (leftArm + rightArm) / 2.0
        val bothCorrect = leftArm >= ARM_SIMILARITY_THRESHOLD && rightArm >= ARM_SIMILARITY_THRESHOLD

        return ArmSimilarityResult(leftArm, rightArm, overall, bothCorrect)
    }


    // -------------------------------------------------------------------------
    // Camera results callback
    // -------------------------------------------------------------------------

    override fun onResults(resultBundle: PoseLandmarkerHelper.ResultBundle) {
        activity?.runOnUiThread {
            if (_fragmentCameraBinding == null) return@runOnUiThread

            fragmentCameraBinding.bottomSheetLayout.inferenceTimeVal.text =
                String.format("%d ms", resultBundle.inferenceTime)

            val poseLandmarkerResult = resultBundle.results.first()

            fragmentCameraBinding.overlay.setResults(
                poseLandmarkerResult,
                resultBundle.inputImageHeight,
                resultBundle.inputImageWidth,
                RunningMode.LIVE_STREAM
            )

            if (poseLandmarkerResult.landmarks().isNotEmpty()) {
                val landmarks = poseLandmarkerResult.landmarks()[0]
                if (landmarks.size > 32) {
                    val statusText = if (isPostureTestMode() && referenceLandmarks != null) {
                        handlePostureTest(landmarks)
                    } else {
                        handleMovementDetection(landmarks)
                    }

                    if (statusText.isNotEmpty()) {
                        fragmentCameraBinding.tvLegStatus.text = statusText
                        fragmentCameraBinding.tvLegStatus.visibility = View.VISIBLE
                    } else {
                        fragmentCameraBinding.tvLegStatus.visibility = View.GONE
                    }
                }
            } else {
                fragmentCameraBinding.tvLegStatus.visibility = View.GONE
            }

            fragmentCameraBinding.overlay.invalidate()
        }
    }

    private fun handlePostureTest(landmarks: List<NormalizedLandmark>): String {
        val result = calculateArmSimilarity(landmarks, referenceLandmarks!!)
        val leftPct  = (result.leftArm  * 100).toInt()
        val rightPct = (result.rightArm * 100).toInt()
        val totalPct = (result.overall  * 100).toInt()

        if (result.bothCorrect) {
            fragmentCameraBinding.overlay.setCustomColor(android.graphics.Color.GREEN)
            return "✓  Izq: $leftPct%  |  Der: $rightPct%  |  Total: $totalPct%"
        } else {
            fragmentCameraBinding.overlay.setCustomColor(android.graphics.Color.RED)
            return "Izq: $leftPct%  |  Der: $rightPct%  |  Total: $totalPct%"
        }
    }

    private fun handleMovementDetection(landmarks: List<NormalizedLandmark>): String {
        fragmentCameraBinding.overlay.setCustomColor(null)

        val leftAnkle    = landmarks[27]
        val rightAnkle   = landmarks[28]
        val leftKnee     = landmarks[25]
        val rightKnee    = landmarks[26]
        val leftHip      = landmarks[23]
        val rightHip     = landmarks[24]
        val leftShoulder = landmarks[11]
        val rightShoulder = landmarks[12]
        val leftIndex    = landmarks[19]
        val rightIndex   = landmarks[20]
        val leftWrist    = landmarks[15]
        val leftPinky    = landmarks[17]
        val rightWrist   = landmarks[16]
        val rightPinky   = landmarks[18]

        val threshold = 0.08f

        val isLeftLegLifted  = (leftAnkle.y()  < rightAnkle.y() - threshold) || (leftKnee.y()  < leftHip.y()  - threshold / 2)
        val isRightLegLifted = (rightAnkle.y() < leftAnkle.y()  - threshold) || (rightKnee.y() < rightHip.y() - threshold / 2)
        val areFeetCrossed   = abs(leftAnkle.x() - rightAnkle.x()) < 0.05f

        val isLeftKneeFlexed  = leftKnee.y()  > leftHip.y()  + 0.1f && leftAnkle.y()  > leftKnee.y()  + 0.05f
        val isRightKneeFlexed = rightKnee.y() > rightHip.y() + 0.1f && rightAnkle.y() > rightKnee.y() + 0.05f
        val areKneesFlexed    = isLeftKneeFlexed && isRightKneeFlexed

        fun dist2D(ax: Float, ay: Float, bx: Float, by: Float) =
            sqrt(((ax - bx) * (ax - bx) + (ay - by) * (ay - by)).toDouble())

        val touchThreshold = 0.1f
        val isTouchingShoulder =
            dist2D(leftIndex.x(), leftIndex.y(), leftShoulder.x(), leftShoulder.y())   < touchThreshold ||
            dist2D(leftIndex.x(), leftIndex.y(), rightShoulder.x(), rightShoulder.y()) < touchThreshold ||
            dist2D(rightIndex.x(), rightIndex.y(), leftShoulder.x(), leftShoulder.y())  < touchThreshold ||
            dist2D(rightIndex.x(), rightIndex.y(), rightShoulder.x(), rightShoulder.y()) < touchThreshold

        return when (moveType) {
            "both_legs" -> when {
                isLeftLegLifted && isRightLegLifted -> "¡Ambas piernas levantadas!"
                isLeftLegLifted  -> "Pierna IZQUIERDA levantada"
                isRightLegLifted -> "Pierna DERECHA levantada"
                else -> ""
            }
            "right_leg"      -> if (isRightLegLifted) "Pierna DERECHA levantada" else ""
            "left_leg"       -> if (isLeftLegLifted)  "Pierna IZQUIERDA levantada" else ""
            "crossed_feet"   -> if (areFeetCrossed)   "Pies CRUZADOS" else ""
            "knees_flexed"   -> if (areKneesFlexed)   "Rodillas FLEXIONADAS" else ""
            "touch_shoulder" -> if (isTouchingShoulder) "Tocando HOMBRO" else ""
            else -> ""
        }
    }

    override fun onError(error: String, errorCode: Int) {
        activity?.runOnUiThread {
            Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show()
            if (errorCode == PoseLandmarkerHelper.GPU_ERROR) {
                fragmentCameraBinding.bottomSheetLayout.spinnerDelegate.setSelection(
                    PoseLandmarkerHelper.DELEGATE_CPU, false
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Camera setup
    // -------------------------------------------------------------------------

    private fun setUpCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(requireContext())
        cameraProviderFuture.addListener(
            {
                cameraProvider = cameraProviderFuture.get()
                bindCameraUseCases()
            },
            ContextCompat.getMainExecutor(requireContext())
        )
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun bindCameraUseCases() {
        val cameraProvider = cameraProvider
            ?: throw IllegalStateException("Camera initialization failed.")

        val cameraSelector = CameraSelector.Builder().requireLensFacing(cameraFacing).build()

        preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setTargetRotation(fragmentCameraBinding.viewFinder.display.rotation)
            .build()

        imageAnalyzer = ImageAnalysis.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setTargetRotation(fragmentCameraBinding.viewFinder.display.rotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
            .also { it.setAnalyzer(backgroundExecutor) { image -> detectPose(image) } }

        cameraProvider.unbindAll()
        try {
            camera = cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
            preview?.setSurfaceProvider(fragmentCameraBinding.viewFinder.surfaceProvider)
        } catch (exc: Exception) {
            Log.e(TAG, "Use case binding failed", exc)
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        imageAnalyzer?.targetRotation = fragmentCameraBinding.viewFinder.display.rotation
    }

    // -------------------------------------------------------------------------
    // Bottom sheet controls
    // -------------------------------------------------------------------------

    private fun initBottomSheetControls() {
        fragmentCameraBinding.bottomSheetLayout.detectionThresholdValue.text =
            String.format(Locale.US, "%.2f", viewModel.currentMinPoseDetectionConfidence)
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdValue.text =
            String.format(Locale.US, "%.2f", viewModel.currentMinPoseTrackingConfidence)
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdValue.text =
            String.format(Locale.US, "%.2f", viewModel.currentMinPosePresenceConfidence)

        fragmentCameraBinding.bottomSheetLayout.detectionThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseDetectionConfidence >= 0.2) {
                poseLandmarkerHelper.minPoseDetectionConfidence -= 0.1f
                updateControlsUi()
            }
        }
        fragmentCameraBinding.bottomSheetLayout.detectionThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseDetectionConfidence <= 0.8) {
                poseLandmarkerHelper.minPoseDetectionConfidence += 0.1f
                updateControlsUi()
            }
        }
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseTrackingConfidence >= 0.2) {
                poseLandmarkerHelper.minPoseTrackingConfidence -= 0.1f
                updateControlsUi()
            }
        }
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseTrackingConfidence <= 0.8) {
                poseLandmarkerHelper.minPoseTrackingConfidence += 0.1f
                updateControlsUi()
            }
        }
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPosePresenceConfidence >= 0.2) {
                poseLandmarkerHelper.minPosePresenceConfidence -= 0.1f
                updateControlsUi()
            }
        }
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPosePresenceConfidence <= 0.8) {
                poseLandmarkerHelper.minPosePresenceConfidence += 0.1f
                updateControlsUi()
            }
        }

        fragmentCameraBinding.bottomSheetLayout.spinnerDelegate.setSelection(viewModel.currentDelegate, false)
        fragmentCameraBinding.bottomSheetLayout.spinnerDelegate.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                    try {
                        poseLandmarkerHelper.currentDelegate = p2
                        updateControlsUi()
                    } catch (e: UninitializedPropertyAccessException) {
                        Log.e(TAG, "PoseLandmarkerHelper no inicializado.")
                    }
                }
                override fun onNothingSelected(p0: AdapterView<*>?) {}
            }

        fragmentCameraBinding.bottomSheetLayout.spinnerModel.setSelection(viewModel.currentModel, false)
        fragmentCameraBinding.bottomSheetLayout.spinnerModel.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                    poseLandmarkerHelper.currentModel = p2
                    updateControlsUi()
                }
                override fun onNothingSelected(p0: AdapterView<*>?) {}
            }
    }

    private fun updateControlsUi() {
        if (this::poseLandmarkerHelper.isInitialized) {
            fragmentCameraBinding.bottomSheetLayout.detectionThresholdValue.text =
                String.format(Locale.US, "%.2f", poseLandmarkerHelper.minPoseDetectionConfidence)
            fragmentCameraBinding.bottomSheetLayout.trackingThresholdValue.text =
                String.format(Locale.US, "%.2f", poseLandmarkerHelper.minPoseTrackingConfidence)
            fragmentCameraBinding.bottomSheetLayout.presenceThresholdValue.text =
                String.format(Locale.US, "%.2f", poseLandmarkerHelper.minPosePresenceConfidence)
            backgroundExecutor.execute {
                poseLandmarkerHelper.clearPoseLandmarker()
                poseLandmarkerHelper.setupPoseLandmarker()
            }
            fragmentCameraBinding.overlay.clear()
        }
    }
}
