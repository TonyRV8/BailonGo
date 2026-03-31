package com.google.mediapipe.examples.poselandmarker

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.mediapipe.examples.poselandmarker.databinding.ActivityResultBinding
import com.google.mediapipe.examples.poselandmarker.evaluation.DTWResult
import kotlin.math.max
import kotlin.math.roundToInt

class ResultActivity : AppCompatActivity() {

    private lateinit var binding: ActivityResultBinding

    private var stepId = ""
    private var stepName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityResultBinding.inflate(layoutInflater)
        setContentView(binding.root)

        stepId = intent.getStringExtra("step_id") ?: ""
        stepName = intent.getStringExtra("step_name") ?: ""
        val score = intent.getIntExtra("score", 0)
        val segmentCosts = intent.getFloatArrayExtra("segment_costs") ?: floatArrayOf(0f, 0f, 0f)
        val componentErrors = intent.getFloatArrayExtra("component_errors") ?: FloatArray(7)
        val worstComponent = intent.getIntExtra("worst_component", 0)
        val processingTimeMs = intent.getLongExtra("processing_time_ms", 0)

        // ── Score ────────────────────────────────────────────────────────
        binding.tvScore.text = "${score}%"

        val (verdictText, scoreColor) = when {
            score >= 80 -> Pair("¡Excelente! Dominaste este paso.", R.color.difficulty_basic)
            score >= 60 -> Pair("Bien. Sigue practicando.", R.color.difficulty_intermediate)
            else -> Pair("Necesitas más práctica.", R.color.difficulty_advanced)
        }
        binding.tvVerdict.text = verdictText
        binding.tvScore.setTextColor(ContextCompat.getColor(this, scoreColor))
        binding.tvVerdict.setTextColor(ContextCompat.getColor(this, scoreColor))

        // ── Tiempo de procesamiento ──────────────────────────────────────
        if (processingTimeMs > 0) {
            val secs = processingTimeMs / 1000f
            binding.tvProcessingTime.text = String.format("Análisis completado en %.1f s", secs)
            binding.tvProcessingTime.visibility = android.view.View.VISIBLE
        }

        // ── Segments ─────────────────────────────────────────────────────
        val maxCost = 0.30f
        fun segPercent(cost: Float): Int = max(0f, (1f - cost / maxCost) * 100f).roundToInt().coerceIn(0, 100)

        val seg1 = segPercent(segmentCosts.getOrElse(0) { 0f })
        val seg2 = segPercent(segmentCosts.getOrElse(1) { 0f })
        val seg3 = segPercent(segmentCosts.getOrElse(2) { 0f })

        binding.progressSeg1.progress = seg1
        binding.tvSeg1.text = "${seg1}%"
        binding.progressSeg2.progress = seg2
        binding.tvSeg2.text = "${seg2}%"
        binding.progressSeg3.progress = seg3
        binding.tvSeg3.text = "${seg3}%"

        // Color progress bars
        val segColors = listOf(seg1 to binding.progressSeg1, seg2 to binding.progressSeg2, seg3 to binding.progressSeg3)
        for ((pct, bar) in segColors) {
            val tint = when {
                pct >= 80 -> R.color.difficulty_basic
                pct >= 60 -> R.color.difficulty_intermediate
                else -> R.color.difficulty_advanced
            }
            bar.progressTintList = ContextCompat.getColorStateList(this, tint)
        }

        // ── Feedback ─────────────────────────────────────────────────────
        val worstName = DTWResult.COMPONENT_NAMES.getOrElse(worstComponent) { "tu técnica" }

        // Find worst segment
        val segArr = listOf(seg1, seg2, seg3)
        val worstSegIdx = segArr.indexOf(segArr.min())
        val segLabel = when (worstSegIdx) {
            0 -> "el inicio"
            1 -> "la parte media"
            else -> "el final"
        }

        binding.tvFeedback.text = buildString {
            append("Presta atención a $worstName.")
            append(" Tu punto más débil fue en $segLabel del video.")
            if (score >= 80) {
                append("\n\n¡Gran trabajo! Intenta mantener esta consistencia.")
            } else if (score >= 60) {
                append("\n\nVas por buen camino. Practica ese segmento específico.")
            } else {
                append("\n\nEnfócate en replicar los movimientos del video de referencia con más precisión.")
            }
        }

        // ── Buttons ──────────────────────────────────────────────────────
        binding.btnRetry.setOnClickListener {
            val intent = Intent(this, EvaluationActivity::class.java).apply {
                putExtra("step_id", stepId)
                putExtra("step_name", stepName)
            }
            startActivity(intent)
            finish()
        }

        binding.btnBackCatalog.setOnClickListener {
            finish()
        }
    }
}
