package com.jarvis.app.ai

import android.net.Uri
import kotlinx.coroutines.flow.Flow

data class GenerationChunk(val token: String, val tokenCount: Int, val tokensPerSec: Double)

interface AIProvider {
    fun isModelLoaded(): Boolean
    fun getLoadedModelUri(): Uri?
    suspend fun loadModel(uri: Uri, contextSize: Int, threads: Int): Boolean
    suspend fun unloadModel()
    fun generateStream(prompt: String): Flow<GenerationChunk>
    fun stopGeneration()
}
