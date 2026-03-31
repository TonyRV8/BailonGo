package com.google.mediapipe.examples.poselandmarker.fragment

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.MediaController
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.mediapipe.examples.poselandmarker.EvaluationActivity
import com.google.mediapipe.examples.poselandmarker.R
import com.google.mediapipe.examples.poselandmarker.databinding.FragmentStepDetailBinding
import com.google.mediapipe.examples.poselandmarker.evaluation.ReferenceManager
import com.google.mediapipe.examples.poselandmarker.evaluation.VideoProcessor
import java.util.concurrent.Executors

class StepDetailFragment : Fragment() {

    private var _binding: FragmentStepDetailBinding? = null
    private val binding get() = _binding!!

    private var stepId: String = ""
    private var stepName: String = ""
    private var stepDifficulty: String = ""
    private var moveType: String = ""

    private val executor = Executors.newSingleThreadExecutor()

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri -> processReferenceVideo(uri) }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentStepDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        stepId = arguments?.getString("step_id") ?: ""
        stepName = arguments?.getString("step_name") ?: ""
        stepDifficulty = arguments?.getString("step_difficulty") ?: "Básico"
        moveType = arguments?.getString("move_type") ?: stepId

        binding.tvStepName.text = stepName
        binding.tvHeaderTitle.text = stepName

        // Difficulty badge
        binding.tvDifficulty.text = stepDifficulty
        val (txtColor, bgColor) = when (stepDifficulty) {
            "Intermedio" -> Pair(R.color.difficulty_intermediate, R.color.difficulty_intermediate_bg)
            "Avanzado" -> Pair(R.color.difficulty_advanced, R.color.difficulty_advanced_bg)
            else -> Pair(R.color.difficulty_basic, R.color.difficulty_basic_bg)
        }
        binding.tvDifficulty.setTextColor(ContextCompat.getColor(requireContext(), txtColor))
        binding.tvDifficulty.setBackgroundColor(ContextCompat.getColor(requireContext(), bgColor))

        binding.btnBack.setOnClickListener { findNavController().navigateUp() }

        binding.btnUploadReference.setOnClickListener {
            val intent = Intent(Intent.ACTION_PICK).apply { type = "video/*" }
            pickVideoLauncher.launch(intent)
        }

        binding.btnStartEvaluation.setOnClickListener {
            val intent = Intent(requireContext(), EvaluationActivity::class.java).apply {
                putExtra("step_id", stepId)
                putExtra("step_name", stepName)
            }
            startActivity(intent)
        }

        binding.btnLivePractice.setOnClickListener {
            val bundle = Bundle().apply { putString("move_type", moveType) }
            findNavController().navigate(R.id.action_step_detail_to_permissions, bundle)
        }

        refreshUI()
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    private fun refreshUI() {
        val hasRef = ReferenceManager.hasReference(requireContext(), stepId)
        binding.btnStartEvaluation.isEnabled = hasRef

        val videoFile = ReferenceManager.getVideoFile(requireContext(), stepId)
        if (videoFile != null) {
            binding.tvNoVideo.visibility = View.GONE
            binding.videoReference.setVideoPath(videoFile.absolutePath)
            val mc = MediaController(requireContext())
            mc.setAnchorView(binding.videoReference)
            binding.videoReference.setMediaController(mc)
            binding.videoReference.setOnPreparedListener { mp ->
                mp.isLooping = true
                mp.start()
            }
        } else {
            binding.tvNoVideo.visibility = View.VISIBLE
        }
    }

    private fun processReferenceVideo(uri: Uri) {
        binding.processingContainer.visibility = View.VISIBLE
        binding.btnUploadReference.isEnabled = false
        binding.tvProcessingStatus.text = "Procesando video de referencia..."

        executor.execute {
            try {
                // Save original video file
                ReferenceManager.saveVideoFile(requireContext(), stepId, uri)

                // Process with MediaPipe
                val result = VideoProcessor.processVideo(requireContext(), uri)

                if (result.invalidRatio > 0.3f) {
                    activity?.runOnUiThread {
                        binding.processingContainer.visibility = View.GONE
                        binding.btnUploadReference.isEnabled = true
                        Toast.makeText(
                            requireContext(),
                            "No se pudo procesar el video. Asegúrate de que las piernas sean visibles.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return@execute
                }

                ReferenceManager.saveReference(requireContext(), stepId, result.frames, result.fps)

                activity?.runOnUiThread {
                    binding.processingContainer.visibility = View.GONE
                    binding.btnUploadReference.isEnabled = true
                    Toast.makeText(requireContext(), "Referencia guardada (${result.validFrames} frames)", Toast.LENGTH_SHORT).show()
                    refreshUI()
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    binding.processingContainer.visibility = View.GONE
                    binding.btnUploadReference.isEnabled = true
                    Toast.makeText(requireContext(), "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
