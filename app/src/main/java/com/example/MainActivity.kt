package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.ai.configureAppCheck
import com.example.ui.ClearCutViewModel
import com.example.ui.screens.MegaDownloaderScreen
import com.example.ui.screens.MusicStudioScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.screens.WatermarkStudioScreen
import com.example.ui.theme.ClearCutTheme
import kotlinx.coroutines.launch

enum class AppTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    STUDIO(
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.AutoFixHigh,
        unselectedIcon = Icons.Outlined.AutoFixHigh,
        testTag = "tab_studio"
    ),
    MUSIC(
        labelRes = R.string.nav_music,
        selectedIcon = Icons.Rounded.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq,
        testTag = "tab_music"
    ),
    MEGA(
        labelRes = R.string.nav_mega,
        selectedIcon = Icons.Rounded.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "tab_mega"
    ),
    VAULT(
        labelRes = R.string.nav_vault,
        selectedIcon = Icons.Rounded.Collections,
        unselectedIcon = Icons.Outlined.Collections,
        testTag = "tab_vault"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb())
        )
        setContent {
            ClearCutTheme(darkTheme = true, dynamicColor = false) {
                ClearCutRootScreen()
            }
        }
    }
}

@Composable
fun ClearCutRootScreen(
    viewModel: ClearCutViewModel = viewModel()
) {
    var currentTab by rememberSaveable { mutableStateOf(AppTab.STUDIO) }
    val studioState by viewModel.studioState.collectAsStateWithLifecycle()
    val musicState by viewModel.musicState.collectAsStateWithLifecycle()
    val downloaderState by viewModel.downloaderState.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val vaultMedia by viewModel.vaultMedia.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(studioState.snackbarMessage) {
        studioState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    if (currentTab != AppTab.STUDIO) {
        BackHandler {
            currentTab = AppTab.STUDIO
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        Spacer(Modifier.weight(1f))
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }

                val shareFile: (String, String) -> Unit = { path, mime ->
                    runCatching {
                        val intent = viewModel.createShareIntent(path, mime)
                        context.startActivity(Intent.createChooser(intent, "Share via"))
                    }.onFailure {
                        uiScope.launch { snackbarHostState.showSnackbar("Unable to share file.") }
                    }
                }

                val openFile: (String, String) -> Unit = { path, mime ->
                    runCatching {
                        val intent = viewModel.createOpenIntent(path, mime)
                        context.startActivity(intent)
                    }.onFailure {
                        uiScope.launch { snackbarHostState.showSnackbar("No app installed to open $mime") }
                    }
                }

                val sendToStudio: (String, String) -> Unit = { path, mime ->
                    viewModel.loadLocalFileInStudio(path, mime)
                    currentTab = AppTab.STUDIO
                }

                when (currentTab) {
                    AppTab.STUDIO -> {
                        WatermarkStudioScreen(
                            state = studioState,
                            onLoadMediaUri = viewModel::loadMediaFromUri,
                            onLoadDemoSample = viewModel::loadDemoSample,
                            onSeekVideoFrame = viewModel::seekVideoFrame,
                            onBoxUpdated = viewModel::updateBox,
                            onBoxSelected = viewModel::selectBox,
                            onNudgeBox = viewModel::nudgeSelectedBox,
                            onResizeBox = viewModel::resizeSelectedBox,
                            onAddBox = viewModel::addBox,
                            onRemoveSelectedBox = viewModel::removeSelectedBox,
                            onResetToOriginal = viewModel::resetToOriginal,
                            onSetEngineMode = viewModel::setEngineMode,
                            onDownloadNeuralModel = viewModel::downloadOfflineNeuralModel,
                            onImportNeuralModel = viewModel::importOfflineNeuralModel,
                            onSetMaskMode = viewModel::setMaskMode,
                            onSetFeatherPx = viewModel::setFeatherPx,
                            onToggleBeforeAfter = viewModel::toggleBeforeAfterSlider,
                            onRunPreview = viewModel::runWatermarkRemovalPreview,
                            onExportMedia = viewModel::exportCleanedMedia,
                            onCancelVideoExport = viewModel::cancelVideoExport,
                            onClearMedia = viewModel::clearStudioMedia,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    AppTab.MUSIC -> {
                        MusicStudioScreen(
                            state = musicState,
                            onPromptChange = viewModel::updateSongPrompt,
                            onComposeWithAi = viewModel::composeSongWithAi,
                            onTogglePlayback = viewModel::toggleMusicPlayback,
                            onApplyPreset = viewModel::applyMusicPreset,
                            onUpdateBpm = viewModel::updateMusicBpm,
                            onUpdateSwing = viewModel::updateMusicSwing,
                            onUpdateReverb = viewModel::updateMusicReverb,
                            onUpdateExportBars = viewModel::updateMusicExportBars,
                            onToggleDrumStep = viewModel::toggleDrumStep,
                            onCycleBassNote = viewModel::cycleBassNote,
                            onCycleLeadNote = viewModel::cycleLeadNote,
                            onCycleChordSlot = viewModel::cycleChordSlot,
                            onToggleTrackMute = { d, b, c, l ->
                                viewModel.updateTrackMix(
                                    drumMuted = d,
                                    bassMuted = b,
                                    chordsMuted = c,
                                    leadMuted = l
                                )
                            },
                            onUpdateTrackVolume = { d, b, c, l ->
                                viewModel.updateTrackMix(
                                    drumVolume = d,
                                    bassVolume = b,
                                    chordVolume = c,
                                    leadVolume = l
                                )
                            },
                            onUpdateLyrics = viewModel::updateLyrics,
                            onToggleSpeakLyrics = viewModel::toggleSpeakLyricsPreview,
                            onExportTrack = viewModel::exportSongTrack,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    AppTab.MEGA -> {
                        MegaDownloaderScreen(
                            state = downloaderState,
                            downloads = downloads,
                            onUrlChange = viewModel::updateUrlInput,
                            onStreamsChange = viewModel::setStreamsCount,
                            onAnalyzeLink = viewModel::analyzeUrl,
                            onStartResolvedMegaDownload = viewModel::startResolvedMegaDownload,
                            onDownloadFolderEntry = viewModel::downloadFolderEntry,
                            onStartSocialStreamDownload = viewModel::startSocialStreamDownload,
                            onPauseDownload = viewModel::pauseDownload,
                            onResumeDownload = viewModel::resumeDownload,
                            onDeleteDownload = viewModel::deleteDownload,
                            onClearCompleted = viewModel::clearCompletedDownloads,
                            onSendToWatermarkStudio = sendToStudio,
                            onOpenFile = openFile,
                            onShareFile = shareFile,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    AppTab.VAULT -> {
                        VaultScreen(
                            items = vaultMedia,
                            onReEditInStudio = sendToStudio,
                            onOpenItem = openFile,
                            onShareItem = shareFile,
                            onDeleteItem = viewModel::deleteVaultItem,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
