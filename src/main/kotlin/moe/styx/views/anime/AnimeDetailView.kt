package moe.styx.views.anime

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.get
import moe.styx.common.compose.components.anime.*
import moe.styx.common.compose.components.buttons.FavouriteIconButton
import moe.styx.common.compose.components.layout.MainScaffold
import moe.styx.common.compose.components.misc.OnlineUsersIcon
import moe.styx.common.compose.extensions.localizedSynopsis
import moe.styx.common.compose.navigation.Screen
import moe.styx.common.compose.navigation.ScreenKey
import moe.styx.common.compose.navigation.rememberNavigatorScreenModel
import moe.styx.common.compose.settings
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.components.anime.rememberDesktopPlaybackHandler
import moe.styx.logic.utils.pushMediaView
import moe.styx.views.settings.SettingsView

class AnimeDetailView(private val mediaID: String) : Screen {

    override val key: ScreenKey
        get() = mediaID

    @Composable
    override fun Content() {
        val nav = LocalGlobalNavigator.current
        val sm = nav.rememberNavigatorScreenModel("main-vm") { MainDataViewModel() }
        val storage by sm.storageFlow.collectAsState()
        val mediaStorage = remember(mediaID, storage) { sm.getMediaStorageForID(mediaID, storage) }

        val preferGerman = remember { settings["prefer-german-metadata", false] }
        val scrollState = rememberScrollState()
        val showSelection = remember { mutableStateOf(false) }

        MainScaffold(title = mediaStorage.media.name, actions = {
            OnlineUsersIcon(sm) { nav.pushMediaView(it, true) }
            MediaPreferencesIconButton(mediaStorage.preferences, mediaStorage.media, sm)
            FavouriteIconButton(mediaStorage.media, sm, storage)
        }) {
            val playEntry = rememberDesktopPlaybackHandler(sm)
            ElevatedCard(
                Modifier.padding(8.dp).fillMaxSize()
            ) {
                Row(Modifier.padding(5.dp).fillMaxSize()) {
                    Column(Modifier.fillMaxHeight().fillMaxWidth(.52F).verticalScroll(scrollState)) {
                        StupidImageNameArea(
                            mediaStorage,
                            requiredMaxHeight = 535.dp,
                            enforceConstraints = true,
                            mappingIconModifier = Modifier.padding(8.dp, 5.dp, 8.dp, 12.dp).size(30.dp)
                        )

                        Spacer(Modifier.height(6.dp))

                        Text("About", Modifier.padding(6.dp, 2.dp), style = MaterialTheme.typography.titleLarge)
                        MediaGenreListing(mediaStorage.media)
                        val cleanedSynopsis = remember(mediaStorage.media, preferGerman) {
                            mediaStorage.media.localizedSynopsis(preferGerman)
                        }
                        if (!cleanedSynopsis.isNullOrBlank())
                            SelectionContainer {
                                Text(cleanedSynopsis, Modifier.padding(6.dp), style = MaterialTheme.typography.bodyMedium)
                            }

                        if (mediaStorage.sequel != null || mediaStorage.prequel != null) {
                            HorizontalDivider(Modifier.fillMaxWidth().padding(0.dp, 4.dp, 0.dp, 2.dp), thickness = 2.dp)
                            MediaRelations(mediaStorage) { nav.pushMediaView(it, true) }
                        }
                    }
                    VerticalDivider(Modifier.fillMaxHeight().padding(6.dp), thickness = 3.dp)

                    EpisodeList(storage, mediaStorage, showSelection, SettingsView(), onPlay = { entry ->
                        playEntry(entry)
                        ""
                    })
                }
            }
        }
    }
}
