package moe.styx.views.anime

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dokar.sonner.TextToastAction
import com.dokar.sonner.Toast
import com.dokar.sonner.ToastType
import com.russhwolf.settings.get
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import moe.styx.common.compose.components.anime.*
import moe.styx.common.compose.components.buttons.FavouriteIconButton
import moe.styx.common.compose.components.buttons.IconButtonWithTooltip
import moe.styx.common.compose.components.layout.MainScaffold
import moe.styx.common.compose.components.misc.OnlineUsersIcon
import moe.styx.common.compose.extensions.joinAndSyncProgress
import moe.styx.common.compose.files.Storage
import moe.styx.common.compose.files.updateList
import moe.styx.common.compose.http.login
import moe.styx.common.compose.navigation.Screen
import moe.styx.common.compose.navigation.ScreenKey
import moe.styx.common.compose.navigation.rememberNavigatorScreenModel
import moe.styx.common.compose.settings
import moe.styx.common.compose.threads.DownloadQueue
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.utils.LocalToaster
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.data.MediaEntry
import moe.styx.common.data.MediaWatched
import moe.styx.common.extension.currentUnixSeconds
import moe.styx.common.extension.eqI
import moe.styx.common.extension.toBoolean
import moe.styx.common.util.SYSTEMFILES
import moe.styx.common.util.launchThreaded
import moe.styx.components.anime.AppendDialog
import moe.styx.logic.runner.currentPlayer
import moe.styx.logic.runner.launchMPV
import moe.styx.logic.utils.pushMediaView
import moe.styx.logic.utils.readableSize
import moe.styx.logic.utils.removeSomeHTMLTags
import moe.styx.views.settings.SettingsView

class MovieDetailView(private val mediaID: String) : Screen {

    override val key: ScreenKey
        get() = mediaID


    @Composable
    override fun Content() {
        val nav = LocalGlobalNavigator.current
        val toaster = LocalToaster.current
        val sm = nav.rememberNavigatorScreenModel("main-vm") { MainDataViewModel() }
        val storage by sm.storageFlow.collectAsState()
        val mediaStorage = remember(mediaID, storage) { sm.getMediaStorageForID(mediaID, storage) }
        val movieEntry = mediaStorage.entries.getOrNull(0)

        LaunchedEffect(mediaStorage.image) {
            if (mediaStorage.image == null) {
                nav.pop()
            }
        }
        if (mediaStorage.image == null) {
            return
        }

        val watchedFlow = remember(movieEntry?.GUID) {
            val entryId = movieEntry?.GUID
            if (entryId == null) {
                null
            } else {
                Storage.stores.watchedStore.updates
                    .map { list -> list?.find { it.entryID eqI entryId } }
                    .distinctUntilChanged()
            }
        }
        val watched by watchedFlow?.collectAsState(
            movieEntry?.let { storage.watchedByEntryId[it.GUID.lowercase()] }
        ) ?: remember { mutableStateOf(null) }
        var showMediaInfoDialog by remember { mutableStateOf(false) }
        if (showMediaInfoDialog && movieEntry != null) {
            MediaInfoDialog(movieEntry) { showMediaInfoDialog = false }
        }

        MainScaffold(title = mediaStorage.media.name, actions = {
            OnlineUsersIcon { nav.replace(if (it.isSeries.toBoolean()) AnimeDetailView(it.GUID) else MovieDetailView(it.GUID)) }
            MediaPreferencesIconButton(mediaStorage.preferences, mediaStorage.media, sm)
            FavouriteIconButton(mediaStorage.media, sm, storage)
        }) {
            val scrollState = rememberScrollState()
            ElevatedCard(
                Modifier.padding(8.dp).fillMaxSize(),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                var failedToPlayMessage by remember { mutableStateOf("") }
                LaunchedEffect(failedToPlayMessage) {
                    if (failedToPlayMessage.isNotBlank()) {
                        toaster.show(Toast(failedToPlayMessage, type = ToastType.Error, action = TextToastAction("Open Settings") {
                            nav.push(SettingsView())
                        }))
                        failedToPlayMessage = ""
                    }
                }
                var showAppendDialog by remember { mutableStateOf(false) }
                if (showAppendDialog && movieEntry != null) {
                    AppendDialog(movieEntry, sm, Modifier.fillMaxWidth(0.6F), Modifier.align(Alignment.CenterHorizontally), {
                        showAppendDialog = false
                    }) { result ->
                        if (!result.isOK)
                            failedToPlayMessage = result.message
                        else
                            sm.updateData(true).also { job -> result.lastEntry?.let { job.joinAndSyncProgress(it, sm) } }
                    }
                }

                Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                    StupidImageNameArea(
                        mediaStorage,
                        requiredMaxHeight = 535.dp,
                        mappingIconModifier = Modifier.padding(8.dp, 5.dp, 8.dp, 12.dp).size(30.dp),
                        enforceConstraints = true
                    ) {
                        Column(Modifier.padding(6.dp).widthIn(0.dp, 560.dp).fillMaxWidth()) {
                            Row(Modifier.padding(3.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton({
                                    if (movieEntry == null)
                                        return@IconButton
                                    if (currentPlayer == null) {
                                        launchMPV(movieEntry, sm, false) { result ->
                                            if (!result.isOK)
                                                failedToPlayMessage = result.message
                                            else
                                                sm.updateData(true).also { job -> result.lastEntry?.let { job.joinAndSyncProgress(it, sm) } }
                                        }
                                    } else {
                                        showAppendDialog = true
                                    }
                                }) { Icon(Icons.Filled.PlayArrow, "Play this movie") }
                                IconButton({
                                    showMediaInfoDialog = !showMediaInfoDialog
                                }) { Icon(Icons.Filled.Info, "Media information") }

                                IconButton(onClick = {
                                    movieEntry?.let {
                                        launchThreaded {
                                            RequestQueue.updateWatched(
                                                MediaWatched(movieEntry.GUID, login?.userID ?: "", currentUnixSeconds(), 0, 0F, 100F)
                                            ).first.join()
                                            sm.updateData(true).joinAndSyncProgress(movieEntry, sm)
                                        }
                                    }
                                }) { Icon(Icons.Default.Visibility, "Set Watched") }

                                IconButton(onClick = {
                                    movieEntry?.let {
                                        launchThreaded {
                                            RequestQueue.removeWatched(movieEntry).first.join()
                                            sm.updateData(true).joinAndSyncProgress(movieEntry, sm)
                                        }
                                    }
                                }) { Icon(Icons.Default.VisibilityOff, "Set Unwatched") }

                                Spacer(Modifier.weight(1f))
                                val readableFileSize = remember(movieEntry?.fileSize) { movieEntry?.fileSize?.readableSize() ?: "" }
                                Text(readableFileSize, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (movieEntry != null)
                                DownloadRow(movieEntry)
                            watched?.let {
                                WatchedIndicator(it, Modifier.fillMaxWidth().padding(0.dp, 2.dp, 0.dp, 5.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    Text("About", Modifier.padding(6.dp, 2.dp), style = MaterialTheme.typography.titleLarge)
                    MediaGenreListing(mediaStorage.media)
                    val preferGerman = remember { settings["prefer-german-metadata", false] }
                    val synopsis =
                        if (!mediaStorage.media.synopsisDE.isNullOrBlank() && preferGerman) mediaStorage.media.synopsisDE else mediaStorage.media.synopsisEN
                    val cleanedSynopsis = remember(synopsis) { synopsis?.removeSomeHTMLTags() }
                    if (!cleanedSynopsis.isNullOrBlank())
                        SelectionContainer {
                            Text(cleanedSynopsis, Modifier.padding(6.dp), style = MaterialTheme.typography.bodyMedium)
                        }

                    if (mediaStorage.sequel != null || mediaStorage.prequel != null) {
                        HorizontalDivider(Modifier.fillMaxWidth().padding(8.dp, 6.dp), thickness = 2.dp)
                        MediaRelations(mediaStorage) {
                            nav.pushMediaView(
                                it,
                                true
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun DownloadRow(entry: MediaEntry) {
        val downloadedEntryFlow = remember(entry.GUID) {
            Storage.stores.downloadedStore.updates
                .map { list -> list?.find { it.entryID eqI entry.GUID } }
                .distinctUntilChanged()
        }
        val downloadedEntry by downloadedEntryFlow.collectAsState(null)
        val progressFlow = remember(entry.GUID) {
            DownloadQueue.currentDownload
                .map { it?.takeIf { d -> d.entryID eqI entry.GUID } }
                .distinctUntilChanged()
        }
        val progress by progressFlow.collectAsState(null)
        val isQueuedFlow = remember(entry.GUID) {
            DownloadQueue.queuedEntries
                .map { it.contains(entry.GUID) }
                .distinctUntilChanged()
        }
        val isQueued by isQueuedFlow.collectAsState(false)
        Row(Modifier.padding(8.dp, 5.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val isDownloaded = downloadedEntry != null
            val activeProgress = progress
            if (isQueued || activeProgress != null) {
                if (isQueued) {
                    Icon(Icons.Default.Downloading, "Queued", modifier = Modifier.size(20.dp))
                } else {
                    val progressValue = activeProgress!!.progressPercent.toFloat() / 100
                    Box {
                        Icon(Icons.Default.Download, "Downloading", modifier = Modifier.size(14.dp).zIndex(1F).align(Alignment.Center))
                        CircularProgressIndicator(
                            { progressValue },
                            modifier = Modifier.size(23.dp).zIndex(2F).align(Alignment.Center),
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(0.4F),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 3.dp
                        )
                    }
                }
            }
            if (activeProgress == null) {
                if (isDownloaded || isQueued) {
                    IconButtonWithTooltip(Icons.Default.Delete, "Delete") {
                        if (isQueued) {
                            launchThreaded {
                                val currentQueue = DownloadQueue.queuedEntries.value
                                DownloadQueue.queuedEntries.emit(currentQueue.filterNot { it eqI entry.GUID })
                            }
                        }
                        val currentDownloaded = downloadedEntry
                        launchThreaded {
                            if (currentDownloaded != null) {
                                SYSTEMFILES.delete(currentDownloaded.okioPath)
                            }
                            Storage.stores.downloadedStore.updateList { list ->
                                list.removeAll { it.entryID eqI entry.GUID }
                            }
                        }
                    }
                } else {
                    IconButtonWithTooltip(Icons.Default.DownloadForOffline, "Download") {
                        DownloadQueue.addToQueue(entry)
                    }
                }
            }
        }
    }
}