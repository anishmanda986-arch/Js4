package com.jarvis.app.ai

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class LocalAIProvider(private val context: Context) : AIProvider {
    private var nativePtr = 0L
    private var activeUri: Uri? = null
    private var localModel: File? = null

    private external fun nativeInitModel(path: String, contextSize: Int, threads: Int): Long
    private external fun nativeGenerateToken(ptr: Long, prompt: String, callback: TokenCallback): Boolean
    private external fun nativeStop(ptr: Long)
    private external fun nativeFree(ptr: Long)

    interface TokenCallback { fun onTokenGenerated(token: String) }

    companion object {
        init { System.loadLibrary("jarvis_native") }
    }

    override fun isModelLoaded() = nativePtr != 0L
    override fun getLoadedModelUri() = activeUri

    override suspend fun loadModel(uri: Uri, contextSize: Int, threads: Int): Boolean = withContext(Dispatchers.IO) {
        unloadModel()
        try {
            val name = (context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex("_display_name")
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            } ?: "model.gguf")
            if (!name.lowercase().endsWith(".gguf")) return@withContext false

            val dst = File(context.filesDir, "models/${System.currentTimeMillis()}_$name")
            dst.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dst).use { output -> input.copyTo(output, 1024 * 1024) }
            } ?: return@withContext false

            if (dst.length() < 1024L * 1024L) { dst.delete(); return@withContext false }
            val ptr = nativeInitModel(dst.absolutePath, contextSize, threads)
            if (ptr == 0L) { dst.delete(); return@withContext false }
            nativePtr = ptr
            activeUri = uri
            localModel = dst
            true
        } catch (_: Throwable) { false }
    }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        if (nativePtr != 0L) { nativeFree(nativePtr); nativePtr = 0L }
        localModel?.delete()
        localModel = null
        activeUri = null
    }

    override fun generateStream(prompt: String): Flow<GenerationChunk> = callbackFlow {
        if (nativePtr == 0L) { close(IllegalStateException("Model not loaded")); return@callbackFlow }
        val start = System.currentTimeMillis(); var count = 0
        val callback = object : TokenCallback {
            override fun onTokenGenerated(token: String) {
                count++
                val sec = (System.currentTimeMillis() - start) / 1000.0
                trySend(GenerationChunk(token, count, if (sec > 0) count / sec else 0.0))
            }
        }
        withContext(Dispatchers.Default) { nativeGenerateToken(nativePtr, prompt, callback) }
        close()
        awaitClose { stopGeneration() }
    }

    override fun stopGeneration() { if (nativePtr != 0L) nativeStop(nativePtr) }
}
