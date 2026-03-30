/*
 * Copyright 2023 The TensorFlow Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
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
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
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
        private const val TAG = "Pose Landmarker"
    }

    private var _fragmentCameraBinding: FragmentCameraBinding? = null

    private val fragmentCameraBinding
        get() = _fragmentCameraBinding!!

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

    /** Blocking ML operations are performed using this executor */
    private lateinit var backgroundExecutor: ExecutorService

    override fun onResume() {
        super.onResume()
        // Make sure that all permissions are still present, since the
        // user could have removed them while the app was in paused state.
        if (!PermissionsFragment.hasPermissions(requireContext())) {
            Navigation.findNavController(
                requireActivity(), R.id.fragment_container
            ).navigate(R.id.action_camera_to_permissions)
        }

        // Start the PoseLandmarkerHelper again when users come back
        // to the foreground.
        backgroundExecutor.execute {
            if(this::poseLandmarkerHelper.isInitialized) {
                if (poseLandmarkerHelper.isClose()) {
                    poseLandmarkerHelper.setupPoseLandmarker()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if(this::poseLandmarkerHelper.isInitialized) {
            viewModel.setMinPoseDetectionConfidence(poseLandmarkerHelper.minPoseDetectionConfidence)
            viewModel.setMinPoseTrackingConfidence(poseLandmarkerHelper.minPoseTrackingConfidence)
            viewModel.setMinPosePresenceConfidence(poseLandmarkerHelper.minPosePresenceConfidence)
            viewModel.setDelegate(poseLandmarkerHelper.currentDelegate)

            // Close the PoseLandmarkerHelper and release resources
            backgroundExecutor.execute { poseLandmarkerHelper.clearPoseLandmarker() }
        }
    }

    override fun onDestroyView() {
        _fragmentCameraBinding = null
        super.onDestroyView()

        // Shut down our background executor
        backgroundExecutor.shutdown()
        backgroundExecutor.awaitTermination(
            Long.MAX_VALUE, TimeUnit.NANOSECONDS
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _fragmentCameraBinding =
            FragmentCameraBinding.inflate(inflater, container, false)

        return fragmentCameraBinding.root
    }

    @SuppressLint("MissingPermission")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        moveType = arguments?.getString("move_type") ?: "all"

        // Initialize our background executor
        backgroundExecutor = Executors.newSingleThreadExecutor()

        // Wait for the views to be properly laid out
        fragmentCameraBinding.viewFinder.post {
            // Set up the camera and its use cases
            setUpCamera()
        }

        // Create the PoseLandmarkerHelper that will handle the inference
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
            
            if (isPostureTestMode()) {
                loadReferenceImage()
            }
        }

        fragmentCameraBinding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }
        
        if (isPostureTestMode()) {
            fragmentCameraBinding.btnShowReference.visibility = View.VISIBLE
            fragmentCameraBinding.btnShowReference.setOnClickListener {
                referenceBitmap?.let {
                    fragmentCameraBinding.ivReference.setImageBitmap(it)
                    fragmentCameraBinding.referenceOverlay.visibility = View.VISIBLE
                }
            }
            
            fragmentCameraBinding.btnHideReferenceCenter.setOnClickListener {
                fragmentCameraBinding.referenceOverlay.visibility = View.GONE
            }
        }

        // Attach listeners to UI control widgets
        initBottomSheetControls()
    }
    
    private fun isPostureTestMode(): Boolean {
        return moveType == "posture_test" || moveType == "posture_test_2" || moveType == "posture_test_3"
    }
    
    private fun loadReferenceImage() {
        val fileName = when(moveType) {
            "posture_test_2" -> "pruebita2.jpg"
            "posture_test_3" -> "pruebita3.jpg"
            else -> "pruebita.jpg"
        }
        
        try {
            // Primero intentamos cargar desde el almacenamiento interno (si fue editada)
            val internalFile = File(requireContext().filesDir, fileName)
            if (internalFile.exists()) {
                referenceBitmap = BitmapFactory.decodeFile(internalFile.absolutePath)
            } else {
                // Si no existe, cargamos desde assets (original)
                val inputStream = requireContext().assets.open(fileName)
                referenceBitmap = BitmapFactory.decodeStream(inputStream)
            }
            
            // Temporary helper for image mode
            val imageHelper = PoseLandmarkerHelper(
                context = requireContext(),
                runningMode = RunningMode.IMAGE,
                minPoseDetectionConfidence = 0.5f,
                currentDelegate = PoseLandmarkerHelper.DELEGATE_CPU
            )
            
            referenceBitmap?.let {
                val result = imageHelper.detectImage(it)
                if (result != null && result.results.isNotEmpty() && result.results[0].landmarks().isNotEmpty()) {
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
            Log.e(TAG, "Error loading reference image $fileName: ${e.message}")
        }
    }

    private fun initBottomSheetControls() {
        // init bottom sheet settings

        fragmentCameraBinding.bottomSheetLayout.detectionThresholdValue.text =
            String.format(
                Locale.US, "%.2f", viewModel.currentMinPoseDetectionConfidence
            )
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdValue.text =
            String.format(
                Locale.US, "%.2f", viewModel.currentMinPoseTrackingConfidence
            )
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdValue.text =
            String.format(
                Locale.US, "%.2f", viewModel.currentMinPosePresenceConfidence
            )

        // When clicked, lower pose detection score threshold floor
        fragmentCameraBinding.bottomSheetLayout.detectionThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseDetectionConfidence >= 0.2) {
                poseLandmarkerHelper.minPoseDetectionConfidence -= 0.1f
                updateControlsUi()
            }
        }

        // When clicked, raise pose detection score threshold floor
        fragmentCameraBinding.bottomSheetLayout.detectionThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseDetectionConfidence <= 0.8) {
                poseLandmarkerHelper.minPoseDetectionConfidence += 0.1f
                updateControlsUi()
            }
        }

        // When clicked, lower pose tracking score threshold floor
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseTrackingConfidence >= 0.2) {
                poseLandmarkerHelper.minPoseTrackingConfidence -= 0.1f
                updateControlsUi()
            }
        }

        // When clicked, raise pose tracking score threshold floor
        fragmentCameraBinding.bottomSheetLayout.trackingThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPoseTrackingConfidence <= 0.8) {
                poseLandmarkerHelper.minPoseTrackingConfidence += 0.1f
                updateControlsUi()
            }
        }

        // When clicked, lower pose presence score threshold floor
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdMinus.setOnClickListener {
            if (poseLandmarkerHelper.minPosePresenceConfidence >= 0.2) {
                poseLandmarkerHelper.minPosePresenceConfidence -= 0.1f
                updateControlsUi()
            }
        }

        // When clicked, raise code presence score threshold floor
        fragmentCameraBinding.bottomSheetLayout.presenceThresholdPlus.setOnClickListener {
            if (poseLandmarkerHelper.minPosePresenceConfidence <= 0.8) {
                poseLandmarkerHelper.minPosePresenceConfidence += 0.1f
                updateControlsUi()
            }
        }

        // When clicked, change the underlying hardware used for inference.
        // Current options are CPU and GPU
        fragmentCameraBinding.bottomSheetLayout.spinnerDelegate.setSelection(
            viewModel.currentDelegate, false
        )
        fragmentCameraBinding.bottomSheetLayout.spinnerDelegate.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long
                ) {
                    try {
                        poseLandmarkerHelper.currentDelegate = p2
                        updateControlsUi()
                    } catch(e: UninitializedPropertyAccessException) {
                        Log.e(TAG, "PoseLandmarkerHelper has not been initialized yet.")
                    }
                }

                override fun onNothingSelected(p0: AdapterView<*>?) {
                    /* no op */
                }
            }

        // When clicked, change the underlying model used for object detection
        fragmentCameraBinding.bottomSheetLayout.spinnerModel.setSelection(
            viewModel.currentModel,
            false
        )
        fragmentCameraBinding.bottomSheetLayout.spinnerModel.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    p0: AdapterView<*>?,
                    p1: View?,
                    p2: Int,
                    p3: Long
                ) {
                    poseLandmarkerHelper.currentModel = p2
                    updateControlsUi()
                }

                override fun onNothingSelected(p0: AdapterView<*>?) {
                    /* no op */
                }
            }
    }

    // Update the values displayed in the bottom sheet. Reset Poselandmarker
    // helper.
    private fun updateControlsUi() {
        if(this::poseLandmarkerHelper.isInitialized) {
            fragmentCameraBinding.bottomSheetLayout.detectionThresholdValue.text =
                String.format(
                    Locale.US,
                    "%.2f",
                    poseLandmarkerHelper.minPoseDetectionConfidence
                )
            fragmentCameraBinding.bottomSheetLayout.trackingThresholdValue.text =
                String.format(
                    Locale.US,
                    "%.2f",
                    poseLandmarkerHelper.minPoseTrackingConfidence
                )
            fragmentCameraBinding.bottomSheetLayout.presenceThresholdValue.text =
                String.format(
                    Locale.US,
                    "%.2f",
                    poseLandmarkerHelper.minPosePresenceConfidence
                )

            // Needs to be cleared instead of reinitialized because the GPU
            // delegate needs to be initialized on the thread using it when applicable
            backgroundExecutor.execute {
                poseLandmarkerHelper.clearPoseLandmarker()
                poseLandmarkerHelper.setupPoseLandmarker()
            }
            fragmentCameraBinding.overlay.clear()
        }
    }

    // Initialize CameraX, and prepare to bind the camera use cases
    private fun setUpCamera() {
        val cameraProviderFuture =
            ProcessCameraProvider.getInstance(requireContext())
        cameraProviderFuture.addListener(
            {
                // CameraProvider
                cameraProvider = cameraProviderFuture.get()

                // Build and bind the camera use cases
                bindCameraUseCases()
            }, ContextCompat.getMainExecutor(requireContext())
        )
    }

    // Declare and bind preview, capture and analysis use cases
    @SuppressLint("UnsafeOptInUsageError")
    private fun bindCameraUseCases() {

        // CameraProvider
        val cameraProvider = cameraProvider
            ?: throw IllegalStateException("Camera initialization failed.")

        val cameraSelector =
            CameraSelector.Builder().requireLensFacing(cameraFacing).build()

        // Preview. Only using the 4:3 ratio because this is the closest to our models
        preview = Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setTargetRotation(fragmentCameraBinding.viewFinder.display.rotation)
            .build()

        // ImageAnalysis. Using RGBA 8888 to match how our models work
        imageAnalyzer =
            ImageAnalysis.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setTargetRotation(fragmentCameraBinding.viewFinder.display.rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                // The analyzer can then be assigned to the instance
                .also {
                    it.setAnalyzer(backgroundExecutor) { image ->
                        detectPose(image)
                    }
                }

        // Must unbind the use-cases before rebinding them
        cameraProvider.unbindAll()

        try {
            // A variable number of use-cases can be passed here -
            // camera provides access to CameraControl & CameraInfo
            camera = cameraProvider.bindToLifecycle(
                this, cameraSelector, preview, imageAnalyzer
            )

            // Attach the viewfinder's surface provider to preview use case
            preview?.setSurfaceProvider(fragmentCameraBinding.viewFinder.surfaceProvider)
        } catch (exc: Exception) {
            Log.e(TAG, "Use case binding failed", exc)
        }
    }

    private fun detectPose(imageProxy: ImageProxy) {
        if(this::poseLandmarkerHelper.isInitialized) {
            poseLandmarkerHelper.detectLiveStream(
                imageProxy = imageProxy,
                isFrontCamera = cameraFacing == CameraSelector.LENS_FACING_FRONT
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        imageAnalyzer?.targetRotation =
            fragmentCameraBinding.viewFinder.display.rotation
    }

    // Update UI after pose have been detected. Extracts original
    // image height/width to scale and place the landmarks properly through
    // OverlayView
    override fun onResults(
        resultBundle: PoseLandmarkerHelper.ResultBundle
    ) {
        activity?.runOnUiThread {
            if (_fragmentCameraBinding != null) {
                fragmentCameraBinding.bottomSheetLayout.inferenceTimeVal.text =
                    String.format("%d ms", resultBundle.inferenceTime)

                val poseLandmarkerResult = resultBundle.results.first()

                // Pass necessary information to OverlayView for drawing on the canvas
                fragmentCameraBinding.overlay.setResults(
                    poseLandmarkerResult,
                    resultBundle.inputImageHeight,
                    resultBundle.inputImageWidth,
                    RunningMode.LIVE_STREAM
                )

                if (poseLandmarkerResult.landmarks().isNotEmpty()) {
                    val landmarks = poseLandmarkerResult.landmarks()[0]
                    if (landmarks.size > 32) {
                        val leftAnkle = landmarks[27]
                        val rightAnkle = landmarks[28]
                        val leftKnee = landmarks[25]
                        val rightKnee = landmarks[26]
                        val leftHip = landmarks[23]
                        val rightHip = landmarks[24]
                        val leftShoulder = landmarks[11]
                        val rightShoulder = landmarks[12]
                        val leftIndex = landmarks[19]
                        val rightIndex = landmarks[20]
                        
                        // Hand landmarks for fist detection
                        val leftWrist = landmarks[15]
                        val leftPinky = landmarks[17]
                        val rightWrist = landmarks[16]
                        val rightPinky = landmarks[18]

                        val threshold = 0.08f

                        val isLeftLegLifted = (leftAnkle.y() < rightAnkle.y() - threshold) || (leftKnee.y() < leftHip.y() - threshold/2)
                        val isRightLegLifted = (rightAnkle.y() < leftAnkle.y() - threshold) || (rightKnee.y() < rightHip.y() - threshold/2)

                        // New detection: Crossed feet
                        val areFeetCrossed = abs(leftAnkle.x() - rightAnkle.x()) < 0.05f

                        // New detection: Knees flexed (squat-like)
                        val isLeftKneeFlexed = leftKnee.y() > leftHip.y() + 0.1f && leftAnkle.y() > leftKnee.y() + 0.05f
                        val isRightKneeFlexed = rightKnee.y() > rightHip.y() + 0.1f && rightAnkle.y() > rightKnee.y() + 0.05f
                        val areKneesFlexed = isLeftKneeFlexed && isRightKneeFlexed

                        // New detection: Closed fist (Heuristic: fingers close to wrist)
                        val isLeftFistClosed = abs(leftIndex.y() - leftWrist.y()) < 0.05f && abs(leftPinky.y() - leftWrist.y()) < 0.05f
                        val isRightFistClosed = abs(rightIndex.y() - rightWrist.y()) < 0.05f && abs(rightPinky.y() - rightWrist.y()) < 0.05f
                        val isAnyFistClosed = isLeftFistClosed || isRightFistClosed
                        
                        // New detection: Touch shoulder (distance between hand and shoulders)
                        val distLHandLShoulder = sqrt(Math.pow((leftIndex.x() - leftShoulder.x()).toDouble(), 2.0) + Math.pow((leftIndex.y() - leftShoulder.y()).toDouble(), 2.0))
                        val distLHandRShoulder = sqrt(Math.pow((leftIndex.x() - rightShoulder.x()).toDouble(), 2.0) + Math.pow((leftIndex.y() - rightShoulder.y()).toDouble(), 2.0))
                        val distRHandLShoulder = sqrt(Math.pow((rightIndex.x() - leftShoulder.x()).toDouble(), 2.0) + Math.pow((rightIndex.y() - leftShoulder.y()).toDouble(), 2.0))
                        val distRHandRShoulder = sqrt(Math.pow((rightIndex.x() - rightShoulder.x()).toDouble(), 2.0) + Math.pow((rightIndex.y() - rightShoulder.y()).toDouble(), 2.0))
                        
                        val touchThreshold = 0.1f
                        val isTouchingShoulder = distLHandLShoulder < touchThreshold || distLHandRShoulder < touchThreshold || 
                                                 distRHandLShoulder < touchThreshold || distRHandRShoulder < touchThreshold

                        var statusText = ""
                        
                        if (isPostureTestMode() && referenceLandmarks != null) {
                            val similarity = calculateSimilarity(landmarks, referenceLandmarks!!)
                            if (similarity > 0.95) { // Volviendo el sistema más estricto (95%)
                                statusText = "¡POSTURA CORRECTA! (${(similarity * 100).toInt()}%)"
                                fragmentCameraBinding.overlay.setCustomColor(android.graphics.Color.GREEN)
                            } else {
                                statusText = "Ajustando postura... (${(similarity * 100).toInt()}%)"
                                fragmentCameraBinding.overlay.setCustomColor(android.graphics.Color.RED)
                            }
                        } else {
                            fragmentCameraBinding.overlay.setCustomColor(null) // Reset to default
                            statusText = when (moveType) {
                                "both_legs" -> {
                                    when {
                                        isLeftLegLifted && isRightLegLifted -> "¡Ambas piernas levantadas!"
                                        isLeftLegLifted -> "Pierna IZQUIERDA levantada"
                                        isRightLegLifted -> "Pierna DERECHA levantada"
                                        else -> ""
                                    }
                                }
                                "right_leg" -> if (isRightLegLifted) "Pierna DERECHA levantada" else ""
                                "left_leg" -> if (isLeftLegLifted) "Pierna IZQUIERDA levantada" else ""
                                "crossed_feet" -> if (areFeetCrossed) "Pies CRUZADOS" else ""
                                "knees_flexed" -> if (areKneesFlexed) "Rodillas FLEXIONADAS" else ""
                                "touch_shoulder" -> if (isTouchingShoulder) "Tocando HOMBRO" else ""
                                else -> ""
                            }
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

                // Force a redraw
                fragmentCameraBinding.overlay.invalidate()
            }
        }
    }
    
    private fun calculateSimilarity(
        current: List<NormalizedLandmark>,
        reference: List<NormalizedLandmark>
    ): Double {
        // Points: Hips (23, 24), Shoulders (11, 12), Elbows (13, 14), Wrists (15, 16)
        
        fun getVector(p1Idx: Int, p2Idx: Int, list: List<NormalizedLandmark>): Pair<Double, Double> {
            return Pair(
                (list[p2Idx].x() - list[p1Idx].x()).toDouble(),
                (list[p2Idx].y() - list[p1Idx].y()).toDouble()
            )
        }
        
        fun cosineSimilarity(v1: Pair<Double, Double>, v2: Pair<Double, Double>): Double {
            val dotProduct = v1.first * v2.first + v1.second * v2.second
            val mag1 = sqrt(v1.first * v1.first + v1.second * v1.second)
            val mag2 = sqrt(v2.first * v2.first + v2.second * v2.second)
            if (mag1 == 0.0 || mag2 == 0.0) return 0.0
            return dotProduct / (mag1 * mag2)
        }

        // Vectors for arms and legs to make it more strict
        val vectors = listOf(
            Pair(11, 13), Pair(13, 15), // Left arm
            Pair(12, 14), Pair(14, 16), // Right arm
            Pair(23, 25), Pair(25, 27), // Left leg
            Pair(24, 26), Pair(26, 28)  // Right leg
        )
        
        var totalSimilarity = 0.0
        for (v in vectors) {
            val vCurr = getVector(v.first, v.second, current)
            val vRef = getVector(v.first, v.second, reference)
            totalSimilarity += cosineSimilarity(vCurr, vRef).coerceIn(0.0, 1.0)
        }
        
        return (totalSimilarity / vectors.size).coerceIn(0.0, 1.0)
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
}
