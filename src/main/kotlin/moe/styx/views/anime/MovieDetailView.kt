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
import com.russhwolf.settings.get
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import moe.styx.common.compose.components.anime.*
import moe.styx.common.compose.components.buttons.FavouriteIconButton
import moe.styx.common.compose.components.layout.MainScaffold
import moe.styx.common.compose.components.misc.OnlineUsersIcon
import moe.styx.common.compose.extensions.joinAndSyncProgress
import moe.styx.common.compose.extensions.localizedSynopsis
import moe.styx.common.compose.extensions.readableSize
import moe.styx.common.compose.files.Storage
import moe.styx.common.compose.http.login
import moe.styx.common.compose.navigation.Screen
import moe.styx.common.compose.navigation.ScreenKey
import moe.styx.common.compose.navigation.rememberNavigatorScreenModel
import moe.styx.common.compose.settings
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.data.MediaWatched
import moe.styx.common.extension.currentUnixSeconds
import moe.styx.common.extension.eqI
import moe.styx.common.util.launchThreaded
import moe.styx.components.anime.rememberDesktopPlaybackHandler
import moe.styx.logic.utils.pushMediaView

class MovieDetailView(private val mediaID: String) : Screen {

    override val key: ScreenKey
        get() = mediaID

    @Composable
    override fun Content() {
        val nav = LocalGlobalNavigator.current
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
            OnlineUsersIcon(sm) { nav.pushMediaView(it, true) }
            MediaPreferencesIconButton(mediaStorage.preferences, mediaStorage.media, sm)
            FavouriteIconButton(mediaStorage.media, sm, storage)
        }) {
            val scrollState = rememberScrollState()
            ElevatedCard(
                Modifier.padding(8.dp).fillMaxSize(),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                val playEntry = rememberDesktopPlaybackHandler(sm)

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
                                    movieEntry?.let(playEntry)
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
                                MovieDownloadRow(movieEntry, Modifier.padding(8.dp, 5.dp).fillMaxWidth())
                            watched?.let {
                                WatchedIndicator(it, Modifier.fillMaxWidth().padding(0.dp, 2.dp, 0.dp, 5.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    Text("About", Modifier.padding(6.dp, 2.dp), style = MaterialTheme.typography.titleLarge)
                    MediaGenreListing(mediaStorage.media)
                    val preferGerman = remember { settings["prefer-german-metadata", false] }
                    val cleanedSynopsis = remember(mediaStorage.media, preferGerman) {
                        mediaStorage.media.localizedSynopsis(preferGerman)
                    }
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
}
