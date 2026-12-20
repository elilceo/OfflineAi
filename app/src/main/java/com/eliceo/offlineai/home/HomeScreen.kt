package com.eliceo.offlineai.home

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.eliceo.offlineai.AppViewModel
import com.eliceo.offlineai.data.ChatMessage
import com.eliceo.offlineai.data.LocalModel
import com.eliceo.offlineai.strings.Language
import com.eliceo.offlineai.strings.Strings
import com.eliceo.offlineai.ui.theme.AppBackground
import com.eliceo.offlineai.ui.theme.AppBorder
import com.eliceo.offlineai.ui.theme.AppCream
import com.eliceo.offlineai.ui.theme.AppMuted
import com.eliceo.offlineai.ui.theme.AppSurface
import com.eliceo.offlineai.ui.theme.AppSurfaceHigh
import java.io.File
import java.util.Locale

@Composable
fun HomeScreen(
    appViewModel: AppViewModel,
    chatViewModel: ChatViewModel,
    onOpenDrawer: () -> Unit,
    onOpenModels: () -> Unit
) {
    val strings by appViewModel.strings.collectAsState()
    val language by appViewModel.language.collectAsState()
    val messages by chatViewModel.messages.collectAsState()
    val isReplying by chatViewModel.isReplying.collectAsState()
    val modelState by chatViewModel.modelState.collectAsState()
    val models by chatViewModel.models.collectAsState()
    val activeModel by chatViewModel.activeModel.collectAsState()
    val taskMode by chatViewModel.taskMode.collectAsState()
    val isScanningOcr by chatViewModel.isScanningOcr.collectAsState()
    val isPrivate by chatViewModel.isPrivateSession.collectAsState()
    val scannedTextPreview by chatViewModel.scanPreview.collectAsState()
    val scanError by chatViewModel.scanError.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var speakingMessageId by remember { mutableStateOf<String?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    // Saveable: the camera app often triggers a rotation / activity recreation, and plain remember
    // would lose the target file so the photo could never be scanned.
    var pendingCameraUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // Offline Text-to-Speech setup with lifecycle cleanup
    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context.applicationContext) { status ->
            mainHandler.post {
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) {
                    instance?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            mainHandler.post {
                                if (speakingMessageId == utteranceId) speakingMessageId = null
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            mainHandler.post {
                                if (speakingMessageId == utteranceId) speakingMessageId = null
                            }
                        }
                    })
                }
            }
        }
        instance
    }

    // SpeechRecognizer setup with lifecycle cleanup
    val speechRecognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                tts.stop()
                tts.shutdown()
            } catch (_: Throwable) {
            }
            try {
                speechRecognizer?.destroy()
            } catch (_: Throwable) {
            }
        }
    }

    fun startVoiceListening() {
        val recognizer = speechRecognizer
        if (recognizer == null) {
            Toast.makeText(context, strings.voiceUnavailable, Toast.LENGTH_SHORT).show()
            return
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening = false
            }
            override fun onError(error: Int) {
                isListening = false
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        Toast.makeText(context, strings.voiceNoSpeech, Toast.LENGTH_SHORT).show()
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        Toast.makeText(context, strings.voicePermissionDenied, Toast.LENGTH_SHORT).show()
                    // ERROR_CLIENT is what stopListening() reports after the user taps the mic again.
                    SpeechRecognizer.ERROR_CLIENT -> Unit
                    // Network / language-unavailable / busy: offline speech pack missing, etc.
                    else -> Toast.makeText(context, strings.voiceError, Toast.LENGTH_LONG).show()
                }
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) {
                    inputText = spoken
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!partial.isNullOrEmpty()) {
                    inputText = partial
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val localeTag = if (language == Language.ES) "es-MX" else "en-US"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            recognizer.startListening(intent)
        } catch (_: Throwable) {
            isListening = false
            Toast.makeText(context, strings.voiceUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceListening()
        } else {
            Toast.makeText(context, strings.voicePermissionDenied, Toast.LENGTH_SHORT).show()
        }
    }

    fun handleMicToggle() {
        if (isListening) {
            try {
                speechRecognizer?.stopListening()
            } catch (_: Throwable) {
            }
            isListening = false
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // OCR Camera and Gallery Launchers
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        val file = pendingCameraPath?.let { File(it) }
        pendingCameraUri = null
        pendingCameraPath = null
        if (success && uri != null) {
            chatViewModel.scanDocument(uri, file)
        } else {
            try {
                file?.delete()
            } catch (_: Throwable) {
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            chatViewModel.scanDocument(uri)
        }
    }

    LaunchedEffect(scanError) {
        val err = scanError ?: return@LaunchedEffect
        val msg = if (err == ScanError.NO_TEXT) strings.scanFailed else strings.scanError
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        chatViewModel.clearScanError()
    }

    fun handleReadAloud(message: ChatMessage) {
        if (!ttsReady) {
            Toast.makeText(context, strings.ttsUnavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (speakingMessageId == message.id) {
            tts.stop()
            speakingMessageId = null
            return
        }
        val locale = if (language == Language.ES) Locale("es", "MX") else Locale.US
        var langResult = tts.setLanguage(locale)
        if (language == Language.ES &&
            (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED)
        ) {
            langResult = tts.setLanguage(Locale("es")) // any Spanish voice beats none
        }
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(context, strings.ttsLanguageMissing, Toast.LENGTH_LONG).show()
            return
        }
        val cleanText = message.text.replace("**", "").replace("*", "")
        // Long replies can exceed the engine's max input; trim instead of failing silently.
        val maxLen = TextToSpeech.getMaxSpeechInputLength()
        val spoken = if (cleanText.length > maxLen) cleanText.take(maxLen) else cleanText
        speakingMessageId = message.id
        if (tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, message.id) == TextToSpeech.ERROR) {
            speakingMessageId = null
            Toast.makeText(context, strings.ttsUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun handleShare(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            context.startActivity(Intent.createChooser(sendIntent, strings.shareLabel))
        } catch (_: Throwable) {
            Toast.makeText(context, strings.shareUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    val keepAwake = isReplying ||
            modelState is ModelState.Loading ||
            modelState is ModelState.Extracting

    DisposableEffect(keepAwake) {
        val window = (context as? Activity)?.window
        if (keepAwake) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val showsLoadingCard = modelState is ModelState.Extracting ||
            modelState is ModelState.Loading ||
            modelState is ModelState.Unloaded

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length, showsLoadingCard) {
        if (messages.isNotEmpty()) {
            // The list starts with a "loading" card while the model loads; offset past it so the
            // newest message (not the one before it) is what scrolls into view.
            listState.animateScrollToItem(messages.lastIndex + if (showsLoadingCard) 1 else 0)
        }
    }

    fun submit(prompt: String, modeOverride: TaskMode? = null) {
        if (prompt.isBlank() || isReplying) return
        if (isListening) {
            try {
                speechRecognizer?.stopListening()
            } catch (_: Throwable) {
            }
            isListening = false
        }
        chatViewModel.sendMessage(prompt, language, modeOverride)
        inputText = ""
    }

    // OCR preview dialog
    val previewText = scannedTextPreview
    if (previewText != null) {
        AlertDialog(
            onDismissRequest = { chatViewModel.dismissScanPreview() },
            containerColor = AppSurface,
            titleContentColor = AppCream,
            textContentColor = AppMuted,
            title = { Text(strings.scanPreviewTitle) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppCream
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            chatViewModel.dismissScanPreview()
                            inputText = previewText
                        }
                    ) {
                        Text(strings.scanInsertAction, color = AppMuted)
                    }
                    TextButton(
                        onClick = {
                            chatViewModel.dismissScanPreview()
                            chatViewModel.setTaskMode(TaskMode.TRANSLATE)
                            submit(previewText, TaskMode.TRANSLATE)
                        }
                    ) {
                        Text(strings.scanTranslateAction, color = AppCream)
                    }
                    TextButton(
                        onClick = {
                            chatViewModel.dismissScanPreview()
                            chatViewModel.setTaskMode(TaskMode.PLAIN_WORDS)
                            submit(previewText, TaskMode.PLAIN_WORDS)
                        }
                    ) {
                        Text(strings.scanExplainAction, color = AppCream)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { chatViewModel.dismissScanPreview() }) {
                    Text(strings.cancel, color = AppMuted)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
            .imePadding()
    ) {
        TopBar(
            strings = strings,
            installedModels = models.filter { it.isInstalled || it.isBuiltIn },
            activeModel = activeModel,
            isPrivate = isPrivate,
            onOpenDrawer = onOpenDrawer,
            onSelectModel = { chatViewModel.selectModel(it) },
            onOpenModels = onOpenModels,
            onTogglePrivate = { chatViewModel.togglePrivateSession() }
        )

        if (isPrivate) {
            PrivateSessionBanner(text = strings.privateBanner)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (messages.isEmpty()) {
                HeroEmptyState(
                    strings = strings,
                    isPrivate = isPrivate,
                    modelState = modelState,
                    onFallbackToBuiltIn = { chatViewModel.fallbackToBuiltIn() }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (showsLoadingCard) {
                        item(key = "loading-card") {
                            ModelLoadingCard(strings = strings, modelState = modelState)
                        }
                    }
                    items(messages, key = { it.id }) { message ->
                        MessageItem(
                            message = message,
                            strings = strings,
                            isSpeaking = speakingMessageId == message.id,
                            onShare = { handleShare(message.text) },
                            onToggleReadAloud = { handleReadAloud(message) }
                        )
                    }
                }
            }
        }

        if (isScanningOcr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppSurface)
                    .border(1.dp, AppBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.scanningDocument,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppCream,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (messages.isEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(strings.suggestionChips) { chip ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(AppSurface)
                            .border(1.dp, AppBorder, CircleShape)
                            .clickable { submit(chip) }
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = chip,
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppCream
                        )
                    }
                }
            }
        }

        TaskModeRow(
            strings = strings,
            selectedMode = taskMode,
            onSelectMode = { chatViewModel.setTaskMode(it) }
        )

        FloatingComposer(
            value = inputText,
            placeholder = if (isListening) strings.listeningHint else strings.chatHint,
            strings = strings,
            isReplying = isReplying,
            isListening = isListening,
            canSend = inputText.isNotBlank() && !isReplying,
            onValueChange = { inputText = it },
            onNewChat = { chatViewModel.clearChat() },
            onTakePhoto = {
                try {
                    val (uri, file) = OcrHelper.createTempScanFile(context)
                    pendingCameraUri = uri
                    pendingCameraPath = file.absolutePath
                    cameraLauncher.launch(uri)
                } catch (_: Throwable) { // ActivityNotFoundException: no camera app
                    pendingCameraPath?.let { File(it).delete() }
                    pendingCameraUri = null
                    pendingCameraPath = null
                    Toast.makeText(context, strings.cameraUnavailable, Toast.LENGTH_SHORT).show()
                }
            },
            onPickPhoto = {
                try {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                } catch (_: Throwable) {
                    Toast.makeText(context, strings.scanError, Toast.LENGTH_SHORT).show()
                }
            },
            onMicClick = { handleMicToggle() },
            onSend = { submit(inputText) },
            onStop = { chatViewModel.stopGeneration() }
        )

        Text(
            text = strings.disclaimer,
            style = MaterialTheme.typography.labelSmall,
            color = AppMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 10.dp, start = 16.dp, end = 16.dp)
        )
    }
}

@Composable
private fun TaskModeRow(
    strings: Strings,
    selectedMode: TaskMode,
    onSelectMode: (TaskMode) -> Unit
) {
    val items = listOf(
        TaskMode.GENERAL to strings.modeGeneral,
        TaskMode.PLAIN_WORDS to strings.modePlainWords,
        TaskMode.TRANSLATE to strings.modeTranslate,
        TaskMode.DRAFT_REPLY to strings.modeDraftReply,
        TaskMode.CHECKLIST to strings.modeChecklist
    )
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(items, key = { it.first.name }) { (mode, label) ->
            val selected = mode == selectedMode
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) AppCream else AppSurface)
                    .border(1.dp, if (selected) AppCream else AppBorder, CircleShape)
                    .clickable { onSelectMode(mode) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) AppBackground else AppMuted
                )
            }
        }
    }
}

@Composable
private fun TopBar(
    strings: Strings,
    installedModels: List<LocalModel>,
    activeModel: LocalModel,
    isPrivate: Boolean,
    onOpenDrawer: () -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenModels: () -> Unit,
    onTogglePrivate: () -> Unit
) {
    var modelMenuOpen by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.align(Alignment.CenterStart)
        ) {
            Icon(
                imageVector = Icons.Filled.Menu,
                contentDescription = strings.drawerChats,
                tint = AppCream
            )
        }

        Box(modifier = Modifier.align(Alignment.Center)) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { modelMenuOpen = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.modelShortName,
                    style = MaterialTheme.typography.titleMedium,
                    color = AppCream
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AppMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            DropdownMenu(
                expanded = modelMenuOpen,
                onDismissRequest = { modelMenuOpen = false },
                containerColor = AppSurface
            ) {
                installedModels.forEach { model ->
                    val isSelected = model.id == activeModel.id
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(model.displayName, color = AppCream)
                                    Text(
                                        strings.modelOnDeviceTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AppMuted
                                    )
                                }
                                if (isSelected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = AppCream,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        },
                        onClick = {
                            modelMenuOpen = false
                            onSelectModel(model.id)
                        }
                    )
                }
                HorizontalDivider(color = AppBorder)
                DropdownMenuItem(
                    text = {
                        Text(
                            strings.manageModels,
                            style = MaterialTheme.typography.bodySmall,
                            color = AppCream
                        )
                    },
                    onClick = {
                        modelMenuOpen = false
                        onOpenModels()
                    }
                )
            }
        }

        IconButton(
            onClick = onTogglePrivate,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isPrivate) AppSurfaceHigh else AppBackground)
        ) {
            Icon(
                imageVector = if (isPrivate) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = strings.privateToggleLabel,
                tint = if (isPrivate) AppCream else AppMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun PrivateSessionBanner(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = null,
            tint = AppMuted,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = AppMuted
        )
    }
}

@Composable
private fun HeroEmptyState(
    strings: Strings,
    isPrivate: Boolean,
    modelState: ModelState,
    onFallbackToBuiltIn: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (isPrivate) strings.heroPrivateTitle else strings.heroTitle,
            style = MaterialTheme.typography.headlineLarge,
            color = AppCream,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = strings.heroSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = AppMuted,
            textAlign = TextAlign.Center
        )

        if (modelState is ModelState.Extracting ||
            modelState is ModelState.Loading ||
            modelState is ModelState.Unloaded
        ) {
            Spacer(modifier = Modifier.height(24.dp))
            ModelLoadingCard(strings = strings, modelState = modelState)
        } else if (modelState is ModelState.NotInstalled || modelState is ModelState.Error) {
            Spacer(modifier = Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppSurface)
                    .border(1.dp, AppBorder, RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Text(
                        text = if (modelState is ModelState.Error) strings.modelStatusError else strings.modelNotInstalledTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = AppCream
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when {
                            modelState is ModelState.Error && modelState.isOutOfMemory -> strings.modelOutOfMemory
                            modelState is ModelState.Error -> modelState.message
                            else -> strings.modelNotInstalledSubtitle
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = AppMuted
                    )
                    if (modelState is ModelState.Error && modelState.isOutOfMemory) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onFallbackToBuiltIn,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AppCream,
                                contentColor = AppBackground
                            )
                        ) {
                            Text(strings.switchToBuiltIn)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelLoadingCard(strings: Strings, modelState: ModelState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppSurface)
            .border(1.dp, AppBorder, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        val title = if (modelState is ModelState.Extracting) {
            val pct = (modelState.progress * 100).toInt()
            "${strings.extractingModel} $pct%"
        } else {
            strings.settingUpModel
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = AppCream
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (modelState is ModelState.Extracting) {
            LinearProgressIndicator(
                progress = { modelState.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = AppCream,
                trackColor = AppBorder
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = AppCream,
                trackColor = AppBorder
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = strings.settingUpSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = AppMuted
        )
    }
}

@Composable
private fun MessageItem(
    message: ChatMessage,
    strings: Strings,
    isSpeaking: Boolean,
    onShare: () -> Unit,
    onToggleReadAloud: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    if (message.isUser) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppSurface)
                    .border(1.dp, AppBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = AppCream
                )
            }
            if (message.isQueued) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.sendsWhenReady,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppMuted,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 20.dp)
        ) {
            val formatted = remember(message.text) { formatSimpleMarkdown(message.text) }
            Text(
                text = if (message.text.isEmpty()) AnnotatedString("…") else formatted,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                color = AppCream
            )
            if (message.text.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MessageActionPill(
                        icon = Icons.Outlined.ContentCopy,
                        label = strings.copyLabel,
                        active = false,
                        onClick = {
                            clipboardManager.setText(AnnotatedString(message.text))
                            Toast.makeText(context, strings.copiedToast, Toast.LENGTH_SHORT).show()
                        }
                    )
                    MessageActionPill(
                        icon = Icons.Outlined.Share,
                        label = strings.shareLabel,
                        active = false,
                        onClick = onShare
                    )
                    MessageActionPill(
                        icon = if (isSpeaking) Icons.Outlined.StopCircle else Icons.Outlined.VolumeUp,
                        label = if (isSpeaking) strings.stopReadingLabel else strings.readAloudLabel,
                        active = isSpeaking,
                        onClick = onToggleReadAloud
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) AppCream else AppMuted,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) AppCream else AppMuted
        )
    }
}

@Composable
private fun FloatingComposer(
    value: String,
    placeholder: String,
    strings: Strings,
    isReplying: Boolean,
    isListening: Boolean,
    canSend: Boolean,
    onValueChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onMicClick: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    var actionsMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(AppSurface)
            .border(1.dp, AppBorder, RoundedCornerShape(28.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            IconButton(
                onClick = { actionsMenuOpen = true },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(AppSurfaceHigh)
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = strings.moreActionsLabel,
                    tint = AppCream,
                    modifier = Modifier.size(20.dp)
                )
            }

            DropdownMenu(
                expanded = actionsMenuOpen,
                onDismissRequest = { actionsMenuOpen = false },
                containerColor = AppSurface
            ) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.CameraAlt,
                            contentDescription = null,
                            tint = AppCream,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = { Text(strings.actionTakePhoto, color = AppCream) },
                    onClick = {
                        actionsMenuOpen = false
                        onTakePhoto()
                    }
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.PhotoLibrary,
                            contentDescription = null,
                            tint = AppCream,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = { Text(strings.actionPickPhoto, color = AppCream) },
                    onClick = {
                        actionsMenuOpen = false
                        onPickPhoto()
                    }
                )
                HorizontalDivider(color = AppBorder)
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            tint = AppMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = { Text(strings.actionNewChat, color = AppMuted) },
                    onClick = {
                        actionsMenuOpen = false
                        onNewChat()
                    }
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isListening) AppCream else AppMuted
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = AppCream),
                cursorBrush = SolidColor(AppCream),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        IconButton(
            onClick = onMicClick,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (isListening) AppCream else AppSurfaceHigh)
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = strings.micLabel,
                tint = if (isListening) AppBackground else AppMuted,
                modifier = Modifier.size(19.dp)
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        IconButton(
            onClick = if (isReplying) onStop else onSend,
            enabled = isReplying || canSend,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (isReplying || canSend) AppCream else AppSurfaceHigh)
        ) {
            Icon(
                imageVector = if (isReplying) Icons.Filled.Stop else Icons.Filled.ArrowUpward,
                contentDescription = if (isReplying) strings.stopGeneratingLabel else strings.sendLabel,
                tint = if (isReplying || canSend) AppBackground else AppMuted,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

private fun formatSimpleMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    val lines = raw.lines()
    lines.forEachIndexed { lineIdx, rawLine ->
        val line = when {
            rawLine.trimStart().startsWith("* ") -> "• " + rawLine.trimStart().removePrefix("* ")
            rawLine.trimStart().startsWith("- ") -> "• " + rawLine.trimStart().removePrefix("- ")
            else -> rawLine
        }

        var i = 0
        while (i < line.length) {
            when {
                line.startsWith("**", i) -> {
                    val end = line.indexOf("**", i + 2)
                    if (end != -1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(line.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append(line[i])
                        i++
                    }
                }
                line[i] == '*' -> {
                    val end = line.indexOf('*', i + 1)
                    if (end != -1 && end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(line.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        append(line[i])
                        i++
                    }
                }
                else -> {
                    append(line[i])
                    i++
                }
            }
        }
        if (lineIdx < lines.lastIndex) append('\n')
    }
}
