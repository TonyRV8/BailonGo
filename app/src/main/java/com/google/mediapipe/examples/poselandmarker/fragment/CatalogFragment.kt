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

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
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

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCatalogBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnBackHome.setOnClickListener {
            findNavController().navigateUp()
        }

        val moves = listOf(
            Move("Piernas levantadas", "both_legs"),
            Move("Pie derecho levantado", "right_leg"),
            Move("Pie izquierdo levantado", "left_leg"),
            Move("Pies cruzados", "crossed_feet"),
            Move("Rodillas flexionadas", "knees_flexed"),
            Move("Tocar hombro", "touch_shoulder"),
            Move("Prueba de Postura", "posture_test"),
            Move("Prueba de Postura 2", "posture_test_2"),
            Move("Prueba de Postura 3", "posture_test_3")
        )

        binding.rvCatalog.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvCatalog.adapter = CatalogAdapter(moves, 
            onTryClick = { moveType ->
                val bundle = Bundle().apply {
                    putString("move_type", moveType)
                }
                findNavController().navigate(R.id.action_catalog_to_permissions, bundle)
            },
            onEditClick = { moveType ->
                currentEditingType = moveType
                val intent = Intent(Intent.ACTION_PICK)
                intent.type = "image/*"
                pickImageLauncher.launch(intent)
            }
        )
    }

    private fun saveImageLocally(uri: Uri, type: String) {
        try {
            val inputStream = requireContext().contentResolver.openInputStream(uri)
            val bitmap = BitmapFactory.decodeStream(inputStream)
            
            val fileName = when(type) {
                "posture_test_2" -> "pruebita2.jpg"
                "posture_test_3" -> "pruebita3.jpg"
                else -> "pruebita.jpg"
            }

            // No podemos escribir directamente en assets en tiempo de ejecución.
            // Guardaremos la imagen en el almacenamiento interno de la app.
            val file = File(requireContext().filesDir, fileName)
            val out = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
            out.flush()
            out.close()
            
            Toast.makeText(requireContext(), "Referencia actualizada para $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(requireContext(), "Error al guardar la imagen", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    data class Move(val name: String, val type: String)

    class CatalogAdapter(
        private val moves: List<Move>,
        private val onTryClick: (String) -> Unit,
        private val onEditClick: (String) -> Unit
    ) : RecyclerView.Adapter<CatalogAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvName: TextView = view.findViewById(R.id.tv_move_name)
            val btnTry: Button = view.findViewById(R.id.btn_try_move)
            val btnEdit: Button = view.findViewById(R.id.btn_edit_reference)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_move, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val move = moves[position]
            holder.tvName.text = move.name
            
            val isPostureTest = move.type.startsWith("posture_test")
            holder.btnEdit.visibility = if (isPostureTest) View.VISIBLE else View.GONE
            
            holder.btnTry.setOnClickListener {
                onTryClick(move.type)
            }
            
            holder.btnEdit.setOnClickListener {
                onEditClick(move.type)
            }
        }

        override fun getItemCount() = moves.size
    }
}
