package com.eliceo.offlineai.home

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eliceo.offlineai.data.ChatMessage
import com.eliceo.offlineai.data.ChatSession
import com.eliceo.offlineai.data.ChatStorage
import com.eliceo.offlineai.data.DeviceFit
import com.eliceo.offlineai.data.DeviceHardwareInfo
import com.eliceo.offlineai.data.LocalModel
import com.eliceo.offlineai.data.ModelError
import com.eliceo.offlineai.data.ModelErrorReason
import com.eliceo.offlineai.data.ModelOperationException
import com.eliceo.offlineai.data.ModelRepository
import com.eliceo.offlineai.strings.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class ModelDownloadState(
    val modelId: String,
    val progress: Float
)

enum class ScanError { NO_TEXT, FAILED }

private fun Throwable.toModelError(): ModelError =
    (this as? ModelOperationException)?.error ?: ModelError(ModelErrorReason.UNKNOWN)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val modelRepository = ModelRepository(application)
    private val llm = LlmEngine(application, modelRepository)
    private val storage = ChatStorage(application)

    val modelState: StateFlow<ModelState> = llm.state

    private val _hardwareInfo = MutableStateFlow(modelRepository.getHardwareInfo())
    val hardwareInfo: StateFlow<DeviceHardwareInfo> = _hardwareInfo.asStateFlow()

    private val _models = MutableStateFlow(modelRepository.getAllModels())
    val models: StateFlow<List<LocalModel>> = _models.asStateFlow()

    private val _activeModel = MutableStateFlow(modelRepository.getActiveModel())
    val activeModel: StateFlow<LocalModel> = _activeModel.asStateFlow()

    private val _totalStorageBytes = MutableStateFlow(modelRepository.getTotalStorageBytes())
    val totalStorageBytes: StateFlow<Long> = _totalStorageBytes.asStateFlow()

    private val _importProgress = MutableStateFlow<Float?>(null)
    val importProgress: StateFlow<Float?> = _importProgress.asStateFlow()

    private val _importError = MutableStateFlow<ModelError?>(null)
    val importError: StateFlow<ModelError?> = _importError.asStateFlow()

    private val _downloadState = MutableStateFlow<ModelDownloadState?>(null)
    val downloadState: StateFlow<ModelDownloadState?> = _downloadState.asStateFlow()

    private val _downloadError = MutableStateFlow<ModelError?>(null)
    val downloadError: StateFlow<ModelError?> = _downloadError.asStateFlow()

    private val _taskMode = MutableStateFlow(TaskMode.GENERAL)
    val taskMode: StateFlow<TaskMode> = _taskMode.asStateFlow()

    private val _isScanningOcr = MutableStateFlow(false)
    val isScanningOcr: StateFlow<Boolean> = _isScanningOcr.asStateFlow()

    // Kept in the ViewModel (not the composable) so a rotation during OCR doesn't lose the result.
    private val _scanPreview = MutableStateFlow<String?>(null)
    val scanPreview: StateFlow<String?> = _scanPreview.asStateFlow()

    private val _scanError = MutableStateFlow<ScanError?>(null)
    val scanError: StateFlow<ScanError?> = _scanError.asStateFlow()

    private val _sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val sessions: StateFlow<List<ChatSession>> = _sessions.asStateFlow()

    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isReplying = MutableStateFlow(false)
    val isReplying: StateFlow<Boolean> = _isReplying.asStateFlow()

    private val _isPrivateSession = MutableStateFlow(false)
    val isPrivateSession: StateFlow<Boolean> = _isPrivateSession.asStateFlow()

    private data class QueuedRequest(
        val messageIds: List<String>,
        val prompt: String,
        val language: Language,
        val mode: TaskMode
    )

    private var queuedRequest: QueuedRequest? = null
    private var generationJob: Job? = null
    private var downloadJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _sessions.value = storage.loadAll()
        }

        viewModelScope.launch {
            llm.load(_activeModel.value)
        }

        viewModelScope.launch {
            llm.state.collect { state ->
                when (state) {
                    is ModelState.Ready -> {
                        refreshModels()
                        val pending = queuedRequest ?: return@collect
                        queuedRequest = null
                        pending.messageIds.forEach(::markMessageSent)
                        runGeneration(pending.prompt, pending.language, pending.mode)
                    }
                    is ModelState.Error, ModelState.NotInstalled -> {
                        // Don't leave queued messages stuck on "Sends when ready" forever.
                        val pending = queuedRequest ?: return@collect
                        queuedRequest = null
                        pending.messageIds.forEach(::markMessageSent)
                        _messages.update { it + ChatMessage(text = unavailableReply(pending.language), isUser = false) }
                        persistCurrentSession()
                    }
                    else -> Unit
                }
            }
        }
    }

    fun setTaskMode(mode: TaskMode) {
        _taskMode.value = mode
    }

    fun evaluateFit(model: LocalModel): DeviceFit {
        return modelRepository.evaluateFit(model, _hardwareInfo.value)
    }

    fun refreshModels() {
        _hardwareInfo.value = modelRepository.getHardwareInfo()
        _models.value = modelRepository.getAllModels()
        _activeModel.value = modelRepository.getActiveModel()
        _totalStorageBytes.value = modelRepository.getTotalStorageBytes()
    }

    fun selectModel(modelId: String) {
        val target = _models.value.firstOrNull { it.id == modelId } ?: return
        if (!target.isInstalled && !target.isBuiltIn) return
        if (target.id == _activeModel.value.id && llm.state.value is ModelState.Ready) return

        stopGeneration()
        modelRepository.setActiveModelId(target.id)
        refreshModels()
        viewModelScope.launch {
            llm.load(target, forceReload = true)
        }
    }

    fun fallbackToBuiltIn() {
        selectModel(ModelRepository.BUILT_IN_ID)
    }

    fun downloadModel(modelId: String) {
        if (_downloadState.value != null) return
        val target = _models.value.firstOrNull { it.id == modelId } ?: return
        if (target.isInstalled) {
            selectModel(target.id)
            return
        }

        _downloadError.value = null
        _downloadState.value = ModelDownloadState(modelId = target.id, progress = 0f)

        val previous = downloadJob
        downloadJob = viewModelScope.launch {
            // A just-cancelled download may still be unwinding; let it finish touching the files first.
            previous?.cancelAndJoin()
            try {
                val result = modelRepository.downloadModel(target) { progress ->
                    _downloadState.value = ModelDownloadState(modelId = target.id, progress = progress)
                }
                _downloadState.value = null
                result.onSuccess { downloaded ->
                    refreshModels()
                    selectModel(downloaded.id)
                }.onFailure { err ->
                    _downloadError.value = err.toModelError()
                }
            } catch (e: CancellationException) {
                _downloadState.value = null
                throw e
            }
        }
    }

    fun cancelDownload() {
        val job = downloadJob ?: return
        val modelId = _downloadState.value?.modelId
        _downloadState.value = null
        job.cancel()
        // The cleanup becomes the "current" job, so a Download tapped right away waits for it
        // (downloadModel joins the previous job) instead of resuming a file that is being deleted.
        downloadJob = viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                job.join()
                // An explicit cancel throws away the partial file; a dropped connection keeps it to resume.
                if (modelId != null) modelRepository.discardPartialDownload(modelId)
            }
        }
    }

    fun clearDownloadError() {
        _downloadError.value = null
    }

    fun importCustomModel(uri: Uri) {
        if (_importProgress.value != null) return
        _importError.value = null
        _importProgress.value = 0f

        viewModelScope.launch {
            val result = modelRepository.importCustomModel(uri) { progress ->
                _importProgress.value = progress
            }
            _importProgress.value = null
            result.onSuccess { imported ->
                refreshModels()
                selectModel(imported.id)
            }.onFailure { err ->
                _importError.value = err.toModelError()
            }
        }
    }

    fun clearImportError() {
        _importError.value = null
    }

    fun deleteCustomModel(modelId: String) {
        val wasActive = _activeModel.value.id == modelId
        if (wasActive) stopGeneration()
        modelRepository.deleteModel(modelId)
        refreshModels()
        if (wasActive) {
            viewModelScope.launch {
                llm.load(_activeModel.value, forceReload = true)
            }
        }
    }

    fun scanDocument(uri: Uri, tempFileToDelete: File? = null) {
        if (_isScanningOcr.value) {
            tempFileToDelete?.delete()
            return
        }
        _isScanningOcr.value = true
        _scanError.value = null
        viewModelScope.launch {
            val result = OcrHelper.extractText(getApplication(), uri, tempFileToDelete)
            _isScanningOcr.value = false
            result.onSuccess { _scanPreview.value = it }
                .onFailure { err ->
                    Log.w(TAG, "OCR failed", err)
                    _scanError.value = if (err is OcrNoTextException) ScanError.NO_TEXT else ScanError.FAILED
                }
        }
    }

    fun dismissScanPreview() {
        _scanPreview.value = null
    }

    fun clearScanError() {
        _scanError.value = null
    }

    /**
     * Private mode always starts from an empty chat, in both directions. Otherwise messages typed
     * in private mode would stay on screen after turning it off and get saved with the next reply,
     * and a saved chat left on screen would keep being shown during a "private" session.
     */
    fun togglePrivateSession() {
        stopGeneration() // persists the current (non-private) chat before we switch
        queuedRequest = null
        _isPrivateSession.value = !_isPrivateSession.value
        _currentSessionId.value = null
        _messages.value = emptyList()
    }

    fun openSession(sessionId: String) {
        val target = _sessions.value.firstOrNull { it.id == sessionId } ?: return
        stopGeneration()
        queuedRequest = null
        _isPrivateSession.value = false
        _currentSessionId.value = target.id
        _messages.value = target.messages
    }

    fun deleteSession(sessionId: String) {
        val updated = _sessions.value.filterNot { it.id == sessionId }
        _sessions.value = updated
        if (_currentSessionId.value == sessionId) {
            stopGeneration()
            queuedRequest = null
            _currentSessionId.value = null
            _messages.value = emptyList()
        }
        viewModelScope.launch(Dispatchers.IO) {
            storage.saveAll(updated)
        }
    }

    fun clearAllSessions() {
        stopGeneration()
        queuedRequest = null
        _currentSessionId.value = null
        _messages.value = emptyList()
        _sessions.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            storage.saveAll(emptyList())
        }
    }

    fun sendMessage(
        text: String,
        language: Language,
        modeOverride: TaskMode? = null
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _isReplying.value) return

        val activeMode = modeOverride ?: _taskMode.value
        val state = llm.state.value
        val isBusyLoading = state is ModelState.Extracting ||
                state is ModelState.Loading ||
                state is ModelState.Unloaded

        if (isBusyLoading) {
            val userMsg = ChatMessage(text = trimmed, isUser = true, isQueued = true)
            _messages.update { it + userMsg }
            // Several messages sent while loading are answered together instead of the earlier
            // ones being silently dropped and left marked as queued.
            val existing = queuedRequest
            queuedRequest = if (existing == null) {
                QueuedRequest(listOf(userMsg.id), trimmed, language, activeMode)
            } else {
                existing.copy(
                    messageIds = existing.messageIds + userMsg.id,
                    prompt = existing.prompt + "\n\n" + trimmed,
                    language = language,
                    mode = activeMode
                )
            }
            persistCurrentSession()
            return
        }

        val userMsg = ChatMessage(text = trimmed, isUser = true)
        _messages.update { it + userMsg }
        persistCurrentSession()

        if (state !is ModelState.Ready) {
            _messages.update { it + ChatMessage(text = unavailableReply(language), isUser = false) }
            persistCurrentSession()
            return
        }

        runGeneration(trimmed, language, activeMode)
    }

    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        _isReplying.value = false
        _messages.update { list ->
            val last = list.lastOrNull()
            if (last != null && !last.isUser && last.text.isBlank()) list.dropLast(1) else list
        }
        persistCurrentSession()
    }

    fun clearChat() {
        stopGeneration()
        queuedRequest = null
        _currentSessionId.value = null
        _messages.value = emptyList()
    }

    private fun unavailableReply(language: Language): String =
        if (language == Language.ES) {
            "El modelo sin conexión no está disponible en este momento. Abre Modelos para revisarlo."
        } else {
            "The offline model isn't available right now. Open Models to check it."
        }

    private fun markMessageSent(id: String) {
        _messages.update { list ->
            list.map { msg -> if (msg.id == id) msg.copy(isQueued = false) else msg }
        }
    }

    private fun runGeneration(latestPrompt: String, language: Language, mode: TaskMode) {
        val contextPrompt = buildSlidingWindowPrompt(latestPrompt)
        val replyMessage = ChatMessage(text = "", isUser = false)
        _messages.update { it + replyMessage }
        _isReplying.value = true

        generationJob = viewModelScope.launch {
            val builder = StringBuilder()
            try {
                llm.generate(
                    prompt = contextPrompt,
                    systemInstruction = systemInstructionFor(language, mode),
                    taskMode = mode
                ).collect { chunk ->
                    builder.append(chunk)
                    val currentText = builder.toString()
                    setReplyText(replyMessage.id, currentText)

                    if (isStuckInLoop(currentText)) {
                        throw CancellationException("Repetition loop detected")
                    }
                }
                if (builder.isEmpty()) {
                    val emptyReply = if (language == Language.ES) {
                        "No pude generar una respuesta. Intenta preguntarlo de otra forma."
                    } else {
                        "I couldn't generate a reply. Try asking that a different way."
                    }
                    setReplyText(replyMessage.id, emptyReply)
                }
            } catch (e: CancellationException) {
                if (builder.isBlank()) {
                    _messages.update { list -> list.filterNot { it.id == replyMessage.id } }
                }
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Generation failed", e)
                val errReply = if (language == Language.ES) {
                    "Ocurrió un error al responder sin conexión."
                } else {
                    "Something went wrong while replying offline."
                }
                setReplyText(replyMessage.id, errReply)
            } finally {
                _isReplying.value = false
                generationJob = null
                persistCurrentSession()
            }
        }
    }

    private fun persistCurrentSession() {
        if (_isPrivateSession.value) return
        val saveableMessages = _messages.value.filter { it.text.isNotBlank() }
        if (saveableMessages.isEmpty()) return

        val sessionId = _currentSessionId.value ?: UUID.randomUUID().toString().also {
            _currentSessionId.value = it
        }

        val existing = _sessions.value.firstOrNull { it.id == sessionId }
        val title = existing?.title ?: run {
            val raw = saveableMessages.firstOrNull { it.isUser }?.text ?: "Chat"
            if (raw.length > MAX_TITLE_CHARS) raw.take(MAX_TITLE_CHARS).trimEnd() + "…" else raw
        }

        val updatedSession = ChatSession(
            id = sessionId,
            title = title,
            updatedAt = System.currentTimeMillis(),
            messages = saveableMessages.map { it.copy(isQueued = false) }
        )

        val updatedList = (_sessions.value.filterNot { it.id == sessionId } + updatedSession)
            .sortedByDescending { it.updatedAt }

        _sessions.value = updatedList
        viewModelScope.launch(Dispatchers.IO) {
            storage.saveAll(updatedList)
        }
    }

    private fun isStuckInLoop(text: String): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.length >= 24 }
        if (lines.size < 3) return false
        val counts = lines.groupingBy { it }.eachCount()
        return counts.values.any { it >= 3 }
    }

    private fun buildSlidingWindowPrompt(latestPrompt: String): String {
        val priorMessages = _messages.value
            .dropLast(1)
            .filter { it.text.isNotBlank() && !it.isQueued }
            .takeLast(MAX_HISTORY_MESSAGES)

        if (priorMessages.isEmpty()) return latestPrompt

        val sb = StringBuilder("Recent conversation:\n")
        for (msg in priorMessages) {
            val role = if (msg.isUser) "User" else "Assistant"
            val snippet = if (msg.text.length > MAX_TURN_CHARS) {
                msg.text.take(MAX_TURN_CHARS) + "…"
            } else {
                msg.text
            }
            sb.append(role).append(": ").append(snippet).append('\n')
        }
        sb.append("User: ").append(latestPrompt).append("\nAssistant:")
        return sb.toString()
    }

    private fun setReplyText(id: String, text: String) {
        _messages.update { list ->
            list.map { message -> if (message.id == id) message.copy(text = text) else message }
        }
    }

    private fun systemInstructionFor(language: Language, mode: TaskMode): String {
        return when (language) {
            Language.EN -> when (mode) {
                TaskMode.GENERAL ->
                    "You are AlmanoOS, a concise, practical offline assistant. Answer directly in plain English. " +
                            "Never repeat the user's question, never ramble, and say briefly if you are unsure."
                TaskMode.PLAIN_WORDS ->
                    "Explain the user's text in simple, everyday English at a 6th-grade reading level. " +
                            "Start with a 1-sentence summary, then list key dates, amounts, or actions as short bullet points."
                TaskMode.TRANSLATE ->
                    "You are a precise English and Spanish translator. If the user writes in English, translate to natural Latin American Spanish. " +
                            "If the user writes in Spanish, translate to natural English. Output only the translation without extra commentary."
                TaskMode.DRAFT_REPLY ->
                    "Write a clear, polite, ready-to-send message based on the user's request in English. " +
                            "Keep it concise and natural. Output only the message text so the user can copy or share it immediately."
                TaskMode.CHECKLIST ->
                    "Turn the user's request into a clear, ordered step-by-step checklist in English. " +
                            "Keep each step short, concrete, and actionable. No filler intro or outro."
            }
            Language.ES -> when (mode) {
                TaskMode.GENERAL ->
                    "Eres AlmanoOS, un asistente sin conexión conciso y práctico. Responde directamente en español latinoamericano claro. " +
                            "Nunca repitas la pregunta del usuario, no divagues y dilo brevemente si no estás seguro."
                TaskMode.PLAIN_WORDS ->
                    "Explica el texto del usuario en español sencillo y cotidiano. " +
                            "Empieza con un resumen de una oración y luego lista fechas, cantidades o acciones importantes en viñetas cortas."
                TaskMode.TRANSLATE ->
                    "Eres un traductor preciso entre inglés y español. Si el usuario escribe en español, traduce al inglés natural. " +
                            "Si escribe en inglés, traduce al español latinoamericano natural. Entrega solo la traducción sin comentarios extra."
                TaskMode.DRAFT_REPLY ->
                    "Redacta un mensaje claro, amable y listo para enviar en español según lo que pida el usuario. " +
                            "Mantenlo breve y natural. Entrega solo el mensaje para que pueda copiarlo o compartirlo al instante."
                TaskMode.CHECKLIST ->
                    "Convierte la solicitud del usuario en una lista ordenada de pasos claros en español. " +
                            "Haz cada paso corto y práctico. Sin introducciones ni despedidas innecesarias."
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        downloadJob?.cancel()
        Thread { llm.close() }.start()
    }

    private companion object {
        const val TAG = "ChatViewModel"
        const val MAX_HISTORY_MESSAGES = 4
        const val MAX_TURN_CHARS = 260
        const val MAX_TITLE_CHARS = 42
    }
}
