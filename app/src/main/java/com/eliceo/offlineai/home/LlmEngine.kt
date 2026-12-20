package com.eliceo.offlineai.home

import android.content.Context
import com.eliceo.offlineai.data.LocalModel
import com.eliceo.offlineai.data.ModelRepository
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class TaskMode {
    GENERAL,
    PLAIN_WORDS,
    TRANSLATE,
    DRAFT_REPLY,
    CHECKLIST
}

sealed interface ModelState {
    data object Unloaded : ModelState
    data class Extracting(val progress: Float) : ModelState
    data object NotInstalled : ModelState
    data object Loading : ModelState
    data class Ready(val modelName: String) : ModelState
    data class Error(val message: String, val isOutOfMemory: Boolean = false) : ModelState
}

class LlmEngine(
    context: Context,
    private val repository: ModelRepository
) {

    private val appContext = context.applicationContext
    private val loadMutex = Mutex()

    // Held for the whole life of a native Conversation. load()/close() take it before releasing the
    // Engine so a model switch can never free native memory while a reply is still streaming.
    private val engineUseMutex = Mutex()

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var loadedModelId: String? = null

    private val _state = MutableStateFlow<ModelState>(ModelState.Unloaded)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    suspend fun load(model: LocalModel = repository.getActiveModel(), forceReload: Boolean = false) {
        loadMutex.withLock {
            if (!forceReload && _state.value is ModelState.Ready && loadedModelId == model.id) {
                return
            }

            engineUseMutex.withLock { releaseEngineInternal() }

            val resolvedFile: File? = if (model.isBuiltIn && !model.isInstalled) {
                _state.value = ModelState.Extracting(0f)
                try {
                    repository.ensureBuiltInExtracted { progress ->
                        _state.value = ModelState.Extracting(progress)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _state.value = ModelState.Error(e.message ?: "Failed to prepare built-in model")
                    return
                }
            } else {
                model.filePath?.let { File(it) }?.takeIf { it.exists() }
            }

            if (resolvedFile == null || !resolvedFile.exists()) {
                _state.value = ModelState.NotInstalled
                return
            }

            _state.value = ModelState.Loading
            withContext(Dispatchers.Default) {
                var newEngine: Engine? = null
                try {
                    val config = EngineConfig(
                        modelPath = resolvedFile.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = appContext.cacheDir.path
                    )
                    newEngine = Engine(config)
                    newEngine.initialize()
                    engine = newEngine
                    loadedModelId = model.id
                    _state.value = ModelState.Ready(model.displayName)
                } catch (e: CancellationException) {
                    closeQuietly(newEngine)
                    throw e
                } catch (e: OutOfMemoryError) {
                    closeQuietly(newEngine)
                    releaseEngineInternal()
                    _state.value = ModelState.Error(
                        message = "Not enough memory for ${model.displayName}. Switch back to Gemma 3 1B (Light).",
                        isOutOfMemory = true
                    )
                } catch (e: Throwable) {
                    closeQuietly(newEngine)
                    releaseEngineInternal()
                    val isOom = e.message?.contains("memory", ignoreCase = true) == true ||
                            e.message?.contains("alloc", ignoreCase = true) == true
                    _state.value = ModelState.Error(
                        message = e.message ?: e.javaClass.simpleName,
                        isOutOfMemory = isOom
                    )
                }
            }
        }
    }

    fun generate(
        prompt: String,
        systemInstruction: String,
        taskMode: TaskMode = TaskMode.GENERAL
    ): Flow<String> = flow {
        engineUseMutex.withLock {
            val activeEngine = engine ?: throw IllegalStateException("Model is not loaded")
            val config = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                samplerConfig = samplerFor(taskMode)
            )
            activeEngine.createConversation(config).use { conversation ->
                conversation.sendMessageAsync(prompt).collect { message ->
                    emit(message.toString())
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    /** Blocking: call from a background thread (see ChatViewModel.onCleared). */
    fun close() {
        runBlocking { engineUseMutex.withLock { releaseEngineInternal() } }
        _state.value = ModelState.Unloaded
    }

    private fun samplerFor(mode: TaskMode): SamplerConfig = when (mode) {
        TaskMode.GENERAL -> SamplerConfig(topK = 32, topP = 0.85, temperature = 0.40)
        TaskMode.PLAIN_WORDS -> SamplerConfig(topK = 24, topP = 0.80, temperature = 0.25)
        TaskMode.TRANSLATE -> SamplerConfig(topK = 20, topP = 0.75, temperature = 0.20)
        TaskMode.DRAFT_REPLY -> SamplerConfig(topK = 36, topP = 0.88, temperature = 0.45)
        TaskMode.CHECKLIST -> SamplerConfig(topK = 24, topP = 0.80, temperature = 0.30)
    }

    private fun closeQuietly(candidate: Engine?) {
        if (candidate == null || candidate === engine) return
        try {
            candidate.close()
        } catch (_: Throwable) {
        }
    }

    private fun releaseEngineInternal() {
        try {
            engine?.close()
        } catch (_: Throwable) {
        }
        engine = null
        loadedModelId = null
    }
}
