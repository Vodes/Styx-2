package moe.styx.views

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import moe.styx.common.compose.components.search.MediaSearch
import moe.styx.common.compose.navigation.Tab
import moe.styx.common.compose.utils.SearchState
import moe.styx.common.compose.viewmodels.ListPosViewModel
import moe.styx.common.compose.viewmodels.MainDataViewModelStorage
import moe.styx.common.data.Favourite
import moe.styx.common.data.Media
import moe.styx.components.overviews.MediaGrid
import moe.styx.components.overviews.MediaList
import moe.styx.views.anime.tabs.MediaListView
import moe.styx.views.anime.tabs.ScheduleView
import moe.styx.views.settings.SettingsTab

val defaultTab = MediaListView()
val movieTab by lazy { MediaListView(movies = true) }
val favsTab by lazy { MediaListView(favourites = true) }
val scheduleTab by lazy { ScheduleView() }
val settingsTab by lazy { SettingsTab() }

@OptIn(FlowPreview::class)
@Composable
internal fun Tab.barWithListComp(
    mediaSearch: MediaSearch,
    initialState: SearchState,
    storage: MainDataViewModelStorage,
    filtered: List<Media>,
    useList: Boolean = false,
    listPosViewModel: ListPosViewModel,
    showUnseen: Boolean = false,
    favourites: List<Favourite> = emptyList()
) {
    Column(Modifier.fillMaxSize()) {
        mediaSearch.Component(Modifier.fillMaxWidth().padding(10.dp))
        Column(Modifier.fillMaxSize()) {
            val debouncedFlow = remember(mediaSearch.stateEmitter) { mediaSearch.stateEmitter.debounce(150L) }
            val flow by debouncedFlow.collectAsState(mediaSearch.currentState)
            val processedMedia = remember(flow, filtered, favourites) { flow.filterMedia(filtered, favourites) }
            if (!useList)
                MediaGrid(storage, processedMedia, listPosViewModel, showUnseen)
            else
                MediaList(storage, processedMedia, listPosViewModel)
        }
    }
}
