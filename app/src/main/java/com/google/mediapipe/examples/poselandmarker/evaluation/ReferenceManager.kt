package com.google.mediapipe.examples.poselandmarker.evaluation

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import java.io.File

data class ReferenceData(
    val stepId: String,
    val frameCount: Int,
    val fps: Int,
    val frames: List<List<Float>>
)

object ReferenceManager {

    private const val DIR = "references"
    private val gson = Gson()

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun saveReference(ctx: Context, stepId: String, frames: List<FloatArray>, fps: Int) {
        val data = ReferenceData(stepId, frames.size, fps, frames.map { it.toList() })
        File(dir(ctx), "${stepId}_reference.json").writeText(gson.toJson(data))
    }

    fun loadReference(ctx: Context, stepId: String): List<FloatArray>? {
        val file = File(dir(ctx), "${stepId}_reference.json")
        if (!file.exists()) return null
        return try {
            val data = gson.fromJson(file.readText(), ReferenceData::class.java)
            data.frames.map { it.toFloatArray() }
        } catch (_: Exception) { null }
    }

    fun hasReference(ctx: Context, stepId: String): Boolean =
        File(dir(ctx), "${stepId}_reference.json").exists()

    fun saveVideoFile(ctx: Context, stepId: String, sourceUri: Uri) {
        val dest = File(dir(ctx), "${stepId}_reference.mp4")
        ctx.contentResolver.openInputStream(sourceUri)?.use { inp ->
            dest.outputStream().use { out -> inp.copyTo(out) }
        }
    }

    fun getVideoFile(ctx: Context, stepId: String): File? {
        val f = File(dir(ctx), "${stepId}_reference.mp4")
        return if (f.exists()) f else null
    }
}
