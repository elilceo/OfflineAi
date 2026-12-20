package com.eliceo.offlineai

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.eliceo.offlineai.data.ChatSession
import com.eliceo.offlineai.data.DeviceFit
import com.eliceo.offlineai.data.DeviceHardwareInfo
import com.eliceo.offlineai.data.LocalModel
import com.eliceo.offlineai.data.ModelError
import com.eliceo.offlineai.data.ModelErrorReason
import com.eliceo.offlineai.home.ChatViewModel
import com.eliceo.offlineai.home.HomeScreen
import com.eliceo.offlineai.home.ModelDownloadState
import com.eliceo.offlineai.home.ModelState
import com.eliceo.offlineai.strings.Language
import com.eliceo.offlineai.strings.Strings
import com.eliceo.offlineai.ui.theme.AppBackground
import com.eliceo.offlineai.ui.theme.AppBorder
import com.eliceo.offlineai.ui.theme.AppCream
import com.eliceo.offlineai.ui.theme.AppMuted
import com.eliceo.offlineai.ui.theme.AppSurface
import com.eliceo.offlineai.ui.theme.AppSurfaceHigh
import kotlinx.coroutines.launch
import java.util.Locale

private object Routes {
    const val HOME = "home"
    const val MODELS = "models"
    const val SETTINGS = "settings"
}

// ============================================================================================
// TODO(play-store): PRIVACY POLICY URL - swap in your final GitHub Pages link once published.
// The page itself lives in docs/index.html. After enabling GitHub Pages (Settings > Pages >
// Deploy from branch > main /docs) it is served at https://<github-user>.github.io/<repo>/
// Use the exact same URL in Play Console > App content > Privacy policy.
// ============================================================================================
private const val PRIVACY_POLICY_URL = "https://eliceo.github.io/almanoos-privacy/"

@Composable
fun AppNavigation(
    appViewModel: AppViewModel,
    chatViewModel: ChatViewModel = viewModel()
) {
    val navController = rememberNavController()
    val strings by appViewModel.strings.collectAsState()
    val language by appViewModel.language.collectAsState()
    val modelState by chatViewModel.modelState.collectAsState()
    val models by chatViewModel.models.collectAsState()
    val activeModel by chatViewModel.activeModel.collectAsState()
    val hardwareInfo by chatViewModel.hardwareInfo.collectAsState()
    val totalStorageBytes by chatViewModel.totalStorageBytes.collectAsState()
    val importProgress by chatViewModel.importProgress.collectAsState()
    val importError by chatViewModel.importError.collectAsState()
    val downloadState by chatViewModel.downloadState.collectAsState()
    val downloadError by chatViewModel.downloadError.collectAsState()
    val sessions by chatViewModel.sessions.collectAsState()
    val currentSessionId by chatViewModel.currentSessionId.collectAsState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    fun openDrawer() {
        scope.launch { drawerState.open() }
    }

    fun closeDrawer() {
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = drawerState.isOpen) { closeDrawer() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ChatsDrawer(
                strings = strings,
                sessions = sessions,
                currentSessionId = currentSessionId,
                onClose = { closeDrawer() },
                onNewChat = {
                    chatViewModel.clearChat()
                    navController.popBackStack(Routes.HOME, inclusive = false)
                    closeDrawer()
                },
                onSelectSession = { sessionId ->
                    chatViewModel.openSession(sessionId)
                    navController.popBackStack(Routes.HOME, inclusive = false)
                    closeDrawer()
                },
                onDeleteSession = { sessionId ->
                    chatViewModel.deleteSession(sessionId)
                },
                onClearAllSessions = {
                    chatViewModel.clearAllSessions()
                },
                onModels = {
                    navController.navigate(Routes.MODELS) { launchSingleTop = true }
                    closeDrawer()
                },
                onSettings = {
                    navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                    closeDrawer()
                }
            )
        }
    ) {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier.padding(innerPadding)
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        appViewModel = appViewModel,
                        chatViewModel = chatViewModel,
                        onOpenDrawer = { openDrawer() },
                        onOpenModels = {
                            navController.navigate(Routes.MODELS) { launchSingleTop = true }
                        }
                    )
                }
                composable(Routes.MODELS) {
                    ModelsScreen(
                        strings = strings,
                        modelState = modelState,
                        models = models,
                        activeModel = activeModel,
                        hardwareInfo = hardwareInfo,
                        importProgress = importProgress,
                        importError = importError,
                        downloadState = downloadState,
                        downloadError = downloadError,
                        evaluateFit = { chatViewModel.evaluateFit(it) },
                        onSelectModel = { chatViewModel.selectModel(it) },
                        onDownloadModel = { chatViewModel.downloadModel(it) },
                        onCancelDownload = { chatViewModel.cancelDownload() },
                        onDismissDownloadError = { chatViewModel.clearDownloadError() },
                        onDeleteModel = { chatViewModel.deleteCustomModel(it) },
                        onImportUri = { chatViewModel.importCustomModel(it) },
                        onDismissImportError = { chatViewModel.clearImportError() },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        strings = strings,
                        currentLanguage = language,
                        totalStorageBytes = totalStorageBytes,
                        onSelectLanguage = { appViewModel.setLanguage(it) },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatsDrawer(
    strings: Strings,
    sessions: List<ChatSession>,
    currentSessionId: String?,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onClearAllSessions: () -> Unit,
    onModels: () -> Unit,
    onSettings: () -> Unit
) {
    var showClearAllDialog by remember { mutableStateOf(false) }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            containerColor = AppSurface,
            titleContentColor = AppCream,
            textContentColor = AppMuted,
            title = { Text(strings.clearAllTitle) },
            text = { Text(strings.clearAllBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllDialog = false
                        onClearAllSessions()
                    }
                ) {
                    Text(strings.delete, color = AppCream)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text(strings.cancel, color = AppMuted)
                }
            }
        )
    }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.background,
        drawerContentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.drawerChats,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.close,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Text(
                text = strings.drawerSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = onNewChat,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(text = strings.drawerNewChat, style = MaterialTheme.typography.titleMedium)
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (sessions.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = strings.drawerNoChats, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.drawerNoChatsHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        val isSelected = session.id == currentSessionId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) AppSurface else AppBackground)
                                .then(
                                    if (isSelected) Modifier.border(1.dp, AppBorder, RoundedCornerShape(12.dp))
                                    else Modifier
                                )
                                .clickable { onSelectSession(session.id) }
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = session.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isSelected) AppCream else AppMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDeleteSession(session.id) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = strings.delete,
                                    tint = AppMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { showClearAllDialog = true },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = strings.drawerClearAll,
                        style = MaterialTheme.typography.labelMedium,
                        color = AppMuted
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            DrawerRow(icon = Icons.Outlined.Psychology, label = strings.drawerModels, onClick = onModels)
            DrawerRow(icon = Icons.Outlined.Settings, label = strings.drawerSettings, onClick = onSettings)
        }
    }
}

@Composable
private fun DrawerRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModelsScreen(
    strings: Strings,
    modelState: ModelState,
    models: List<LocalModel>,
    activeModel: LocalModel,
    hardwareInfo: DeviceHardwareInfo,
    importProgress: Float?,
    importError: ModelError?,
    downloadState: ModelDownloadState?,
    downloadError: ModelError?,
    evaluateFit: (LocalModel) -> DeviceFit,
    onSelectModel: (String) -> Unit,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onDismissDownloadError: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onImportUri: (android.net.Uri) -> Unit,
    onDismissImportError: () -> Unit,
    onBack: () -> Unit
) {
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
    }

    val statusText = when (modelState) {
        is ModelState.Ready -> "${strings.modelStatusReady} · ${modelState.modelName}"
        is ModelState.Extracting -> "${strings.modelStatusExtracting} ${(modelState.progress * 100).toInt()}%"
        ModelState.Loading, ModelState.Unloaded -> strings.modelStatusLoading
        ModelState.NotInstalled -> strings.modelStatusNotInstalled
        is ModelState.Error -> if (modelState.isOutOfMemory) {
            strings.modelOutOfMemory
        } else {
            "${strings.modelStatusError}: ${modelState.message}"
        }
    }

    var pendingDelete by remember { mutableStateOf<LocalModel?>(null) }
    pendingDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = AppSurface,
            titleContentColor = AppCream,
            textContentColor = AppMuted,
            title = { Text(strings.deleteModelTitle) },
            text = { Text("${model.displayName} · ${formatBytes(model.sizeBytes)}\n\n${strings.deleteModelBody}") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDeleteModel(model.id)
                }) {
                    Text(strings.delete, color = AppCream)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(strings.cancel, color = AppMuted)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        ScreenHeader(title = strings.modelsTitle, backLabel = strings.back, onBack = onBack)
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = AppMuted
        )
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AppSurface)
                .border(1.dp, AppBorder, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.deviceSpecsTitle,
                style = MaterialTheme.typography.labelMedium,
                color = AppMuted
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.1f GB RAM · %.1f GB %s",
                    hardwareInfo.totalRamGb,
                    hardwareInfo.freeStorageGb,
                    strings.freeStorageLabel
                ),
                style = MaterialTheme.typography.bodySmall,
                color = AppCream
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (importProgress != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppSurface)
                    .border(1.dp, AppBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "${strings.importingModel} ${(importProgress * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppCream
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { importProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = AppCream,
                    trackColor = AppBorder
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        val activeError = (downloadError ?: importError)?.let { modelErrorText(it, strings) }
        if (activeError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppSurfaceHigh)
                    .border(1.dp, AppBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = activeError,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppCream,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        onDismissDownloadError()
                        onDismissImportError()
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.close,
                        tint = AppMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(models, key = { it.id }) { model ->
                val isSelected = model.id == activeModel.id && (model.isInstalled || model.isBuiltIn)
                val isDownloadingThis = downloadState?.modelId == model.id
                val fitLabel = when (evaluateFit(model)) {
                    DeviceFit.RECOMMENDED -> strings.fitRecommended
                    DeviceFit.TIGHT_RAM -> strings.fitTight
                    DeviceFit.HIGH_RAM_REQUIRED -> strings.fitHighRam
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(AppSurface)
                        .border(1.dp, if (isSelected) AppCream else AppBorder, RoundedCornerShape(16.dp))
                        .clickable(enabled = model.isInstalled || model.isBuiltIn) {
                            onSelectModel(model.id)
                        }
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = model.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = AppCream
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${formatBytes(model.sizeBytes)} · $fitLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = AppMuted
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        if (isSelected) {
                            Text(
                                text = strings.activeTag,
                                style = MaterialTheme.typography.labelSmall,
                                color = AppBackground,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(AppCream)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        when {
                            model.isInstalled -> {
                                // Downloaded / imported models can be deleted even while active;
                                // the ViewModel falls back to the built-in model.
                                if (!model.isBuiltIn) {
                                    IconButton(
                                        onClick = { pendingDelete = model },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = strings.delete,
                                            tint = AppMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            isSelected -> Unit
                            isDownloadingThis -> {
                                TextButton(onClick = onCancelDownload) {
                                    Text(strings.cancel, color = AppMuted)
                                }
                            }
                            model.downloadUrl != null -> {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (downloadState == null) AppSurfaceHigh else AppBackground)
                                        .border(1.dp, AppBorder, CircleShape)
                                        .clickable(enabled = downloadState == null) {
                                            onDownloadModel(model.id)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = null,
                                        tint = if (downloadState == null) AppCream else AppMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = strings.downloadButton,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (downloadState == null) AppCream else AppMuted
                                    )
                                }
                            }
                        }
                    }

                    if (isDownloadingThis && downloadState != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "${strings.downloadingLabel} ${(downloadState.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = AppCream
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { downloadState.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape),
                            color = AppCream,
                            trackColor = AppBorder
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = strings.modelsDescription,
            style = MaterialTheme.typography.bodySmall,
            color = AppMuted
        )

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = { filePicker.launch(arrayOf("*/*")) },
            enabled = importProgress == null && downloadState == null,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = AppCream,
                contentColor = AppBackground
            )
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = strings.importModelButton, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun SettingsScreen(
    strings: Strings,
    currentLanguage: Language,
    totalStorageBytes: Long,
    onSelectLanguage: (Language) -> Unit,
    onBack: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        ScreenHeader(title = strings.settingsTitle, backLabel = strings.back, onBack = onBack)
        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = strings.settingsLanguageLabel,
            style = MaterialTheme.typography.titleMedium,
            color = AppCream
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = strings.settingsLanguageDescription,
            style = MaterialTheme.typography.bodySmall,
            color = AppMuted
        )
        Spacer(modifier = Modifier.height(14.dp))

        LanguageOptionRow(
            label = strings.languageEnglish,
            selected = currentLanguage == Language.EN,
            onClick = { onSelectLanguage(Language.EN) }
        )
        Spacer(modifier = Modifier.height(10.dp))
        LanguageOptionRow(
            label = strings.languageSpanish,
            selected = currentLanguage == Language.ES,
            onClick = { onSelectLanguage(Language.ES) }
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = strings.privacyTitle,
            style = MaterialTheme.typography.titleMedium,
            color = AppCream
        )
        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppSurface)
                .border(1.dp, AppBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(strings.storageLabel, style = MaterialTheme.typography.bodyMedium, color = AppMuted)
                Text(formatBytes(totalStorageBytes), style = MaterialTheme.typography.bodyMedium, color = AppCream)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = strings.privacySummary,
                style = MaterialTheme.typography.bodySmall,
                color = AppMuted
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = strings.modelAttribution,
                style = MaterialTheme.typography.labelSmall,
                color = AppMuted
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = AppBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            uriHandler.openUri(PRIVACY_POLICY_URL)
                        } catch (_: Throwable) { // ActivityNotFoundException on devices with no browser
                            android.widget.Toast
                                .makeText(context, strings.openLinkFailed, android.widget.Toast.LENGTH_SHORT)
                                .show()
                        }
                    }
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.privacyPolicyLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppCream,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = AppMuted
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        HorizontalDivider(color = AppBorder)
        Spacer(modifier = Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = strings.creditsLabel,
                style = MaterialTheme.typography.labelSmall,
                color = AppMuted
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = strings.creditsText,
                style = MaterialTheme.typography.bodySmall,
                color = AppCream
            )
        }
    }
}

@Composable
private fun ScreenHeader(title: String, backLabel: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backLabel,
                tint = AppCream
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = AppCream
        )
    }
}

@Composable
private fun LanguageOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AppSurface)
            .border(1.dp, if (selected) AppCream else AppBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = AppCream,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = AppCream,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun modelErrorText(error: ModelError, strings: Strings): String = when (error.reason) {
    ModelErrorReason.NO_URL -> strings.errNoUrl
    ModelErrorReason.NOT_ENOUGH_STORAGE -> strings.errNotEnoughStorage
    ModelErrorReason.HTTP_ERROR -> String.format(Locale.US, strings.errHttp, error.httpCode ?: 0)
    ModelErrorReason.NETWORK -> strings.errNetwork
    ModelErrorReason.INCOMPLETE -> strings.errIncomplete
    ModelErrorReason.SAVE_FAILED -> strings.errSaveFailed
    ModelErrorReason.INVALID_FILE_TYPE -> strings.errInvalidFileType
    ModelErrorReason.FILE_TOO_SMALL -> strings.errFileTooSmall
    ModelErrorReason.OPEN_FAILED -> strings.errOpenFailed
    ModelErrorReason.UNKNOWN -> strings.errUnknown
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f MB", mb)
    }
}
