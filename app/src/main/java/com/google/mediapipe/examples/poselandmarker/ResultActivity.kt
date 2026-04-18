package com.google.mediapipe.examples.poselandmarker

import android.content.Intent
import android.os.Bundle
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.mediapipe.examples.poselandmarker.databinding.ActivityResultBinding
import com.google.mediapipe.examples.poselandmarker.evaluation.DTWResult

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
        val rhythmScore = intent.getIntExtra("rhythm_score", 0)
        val alignmentScore = intent.getIntExtra("alignment_score", 0)
        val segRhythm = intent.getIntArrayExtra("segment_rhythm") ?: intArrayOf(0, 0, 0)
        val segAlignment = intent.getIntArrayExtra("segment_alignment") ?: intArrayOf(0, 0, 0)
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

        if (processingTimeMs > 0) {
            val secs = processingTimeMs / 1000f
            binding.tvProcessingTime.text = String.format("Análisis completado en %.1f s", secs)
            binding.tvProcessingTime.visibility = android.view.View.VISIBLE
        }

        // ── Rhythm + Alignment globales ──────────────────────────────────
        binding.progressRhythm.progress = rhythmScore
        binding.tvRhythm.text = "${rhythmScore}%"
        tintProgress(binding.progressRhythm, rhythmScore)

        binding.progressAlignment.progress = alignmentScore
        binding.tvAlignment.text = "${alignmentScore}%"
        tintProgress(binding.progressAlignment, alignmentScore)

        // ── Segmentos de ritmo ───────────────────────────────────────────
        setSegment(binding.progressRhythmSeg1, binding.tvRhythmSeg1, segRhythm.getOrElse(0) { 0 })
        setSegment(binding.progressRhythmSeg2, binding.tvRhythmSeg2, segRhythm.getOrElse(1) { 0 })
        setSegment(binding.progressRhythmSeg3, binding.tvRhythmSeg3, segRhythm.getOrElse(2) { 0 })

        // ── Segmentos de alineación ──────────────────────────────────────
        setSegment(binding.progressAlignSeg1, binding.tvAlignSeg1, segAlignment.getOrElse(0) { 0 })
        setSegment(binding.progressAlignSeg2, binding.tvAlignSeg2, segAlignment.getOrElse(1) { 0 })
        setSegment(binding.progressAlignSeg3, binding.tvAlignSeg3, segAlignment.getOrElse(2) { 0 })

        // ── Feedback ─────────────────────────────────────────────────────
        val worstName = DTWResult.COMPONENT_NAMES.getOrElse(worstComponent) { "tu técnica" }

        val worstAlignIdx = segAlignment.indices.minByOrNull { segAlignment[it] } ?: 0
        val segLabel = when (worstAlignIdx) {
            0 -> "el inicio"
            1 -> "la parte media"
            else -> "el final"
        }

        val weakestAspect = when {
            rhythmScore < alignmentScore - 10 -> "tu ritmo"
            alignmentScore < rhythmScore - 10 -> "tu alineación corporal"
            else -> null
        }

        binding.tvFeedback.text = buildString {
            if (weakestAspect != null) {
                append("Enfócate en $weakestAspect. ")
            }
            append("Presta atención a $worstName.")
            append(" Tu alineación más débil fue en $segLabel del video.")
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

    private fun setSegment(bar: ProgressBar, tv: android.widget.TextView, pct: Int) {
        bar.progress = pct
        tv.text = "${pct}%"
        tintProgress(bar, pct)
    }

    private fun tintProgress(bar: ProgressBar, pct: Int) {
        val tint = when {
            pct >= 80 -> R.color.difficulty_basic
            pct >= 60 -> R.color.difficulty_intermediate
            else -> R.color.difficulty_advanced
        }
        bar.progressTintList = ContextCompat.getColorStateList(this, tint)
    }
}
