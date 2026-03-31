package com.google.mediapipe.examples.poselandmarker.fragment

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.mediapipe.examples.poselandmarker.R
import com.google.mediapipe.examples.poselandmarker.databinding.FragmentCatalogBinding
import java.io.File
import java.io.FileOutputStream

class CatalogFragment : Fragment() {

    private var _binding: FragmentCatalogBinding? = null
    private val binding get() = _binding!!

    private var currentEditingType: String? = null

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val imageUri: Uri? = result.data?.data
            if (imageUri != null && currentEditingType != null) {
                saveImageLocally(imageUri, currentEditingType!!)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentCatalogBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnBackHome.setOnClickListener { findNavController().navigateUp() }

        val moves = listOf(
            Move("Piernas Levantadas",   "both_legs",      Difficulty.BASIC,        "87%"),
            Move("Pie Derecho Arriba",   "right_leg",      Difficulty.BASIC,        "91%"),
            Move("Pie Izquierdo Arriba", "left_leg",       Difficulty.BASIC,        "89%"),
            Move("Pies Cruzados",        "crossed_feet",   Difficulty.INTERMEDIATE, "76%"),
            Move("Rodillas Flexionadas", "knees_flexed",   Difficulty.INTERMEDIATE, "82%"),
            Move("Tocar Hombro",         "touch_shoulder", Difficulty.BASIC,        "94%"),
            Move("Postura 1",            "posture_test",   Difficulty.ADVANCED,     "—"),
            Move("Postura 2",            "posture_test_2", Difficulty.ADVANCED,     "—"),
            Move("Postura 3",            "posture_test_3", Difficulty.ADVANCED,     "—")
        )

        binding.rvCatalog.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvCatalog.adapter = CatalogAdapter(
            moves = moves,
            onCardClick = { move ->
                val bundle = Bundle().apply {
                    putString("step_id", move.type)
                    putString("step_name", move.name)
                    putString("step_difficulty", move.difficulty.label)
                    putString("move_type", move.type)
                }
                findNavController().navigate(R.id.action_catalog_to_step_detail, bundle)
            },
            onTryClick = { moveType ->
                val bundle = Bundle().apply { putString("move_type", moveType) }
                findNavController().navigate(R.id.action_catalog_to_permissions, bundle)
            },
            onEditClick = { moveType ->
                currentEditingType = moveType
                val intent = Intent(Intent.ACTION_PICK).apply { type = "image/*" }
                pickImageLauncher.launch(intent)
            }
        )
    }

    private fun saveImageLocally(uri: Uri, type: String) {
        try {
            val inputStream = requireContext().contentResolver.openInputStream(uri)
            val bitmap = BitmapFactory.decodeStream(inputStream)
            val fileName = when (type) {
                "posture_test_2" -> "pruebita2.jpg"
                "posture_test_3" -> "pruebita3.jpg"
                else -> "pruebita.jpg"
            }
            val file = File(requireContext().filesDir, fileName)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }
            Toast.makeText(requireContext(), "Referencia actualizada", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Error al guardar la imagen", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    // -------------------------------------------------------------------------
    enum class Difficulty(val label: String) {
        BASIC("Básico"),
        INTERMEDIATE("Intermedio"),
        ADVANCED("Avanzado")
    }

    data class Move(
        val name: String,
        val type: String,
        val difficulty: Difficulty,
        val bestAccuracy: String
    )

    class CatalogAdapter(
        private val moves: List<Move>,
        private val onCardClick: (Move) -> Unit,
        private val onTryClick: (String) -> Unit,
        private val onEditClick: (String) -> Unit
    ) : RecyclerView.Adapter<CatalogAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val card: MaterialCardView = view as MaterialCardView
            val tvName: TextView = view.findViewById(R.id.tv_move_name)
            val tvDifficulty: TextView = view.findViewById(R.id.tv_difficulty)
            val tvBestAccuracy: TextView = view.findViewById(R.id.tv_best_accuracy)
            val btnTry: MaterialButton = view.findViewById(R.id.btn_try_move)
            val btnEdit: MaterialButton = view.findViewById(R.id.btn_edit_reference)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_move, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val move = moves[position]
            val ctx = holder.itemView.context

            holder.tvName.text = move.name
            holder.tvBestAccuracy.text = move.bestAccuracy

            holder.tvDifficulty.text = move.difficulty.label
            val (textColor, bgColor) = when (move.difficulty) {
                Difficulty.BASIC -> Pair(R.color.difficulty_basic, R.color.difficulty_basic_bg)
                Difficulty.INTERMEDIATE -> Pair(R.color.difficulty_intermediate, R.color.difficulty_intermediate_bg)
                Difficulty.ADVANCED -> Pair(R.color.difficulty_advanced, R.color.difficulty_advanced_bg)
            }
            holder.tvDifficulty.setTextColor(ContextCompat.getColor(ctx, textColor))
            holder.tvDifficulty.setBackgroundColor(ContextCompat.getColor(ctx, bgColor))

            val isPostureTest = move.type.startsWith("posture_test")
            holder.btnEdit.visibility = if (isPostureTest) View.VISIBLE else View.GONE

            // Tap card → step detail (video evaluation)
            holder.card.setOnClickListener { onCardClick(move) }
            // "Practicar" → live camera
            holder.btnTry.setOnClickListener { onTryClick(move.type) }
            // "Referencia" → pick image
            holder.btnEdit.setOnClickListener { onEditClick(move.type) }
        }

        override fun getItemCount() = moves.size
    }
}
