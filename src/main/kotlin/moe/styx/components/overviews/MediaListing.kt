package moe.styx.components.overviews

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import moe.styx.common.compose.components.anime.AnimeCard
import moe.styx.common.compose.components.anime.AnimeListItem
import moe.styx.common.compose.components.misc.ScrollToTopContainer
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.viewmodels.ListPosViewModel
import moe.styx.common.compose.viewmodels.MainDataViewModelStorage
import moe.styx.common.data.Media
import moe.styx.logic.utils.pushMediaView

@Composable
fun MediaGrid(storage: MainDataViewModelStorage, mediaList: List<Media>, listPosViewModel: ListPosViewModel, showUnseen: Boolean = false) {
    val nav = LocalGlobalNavigator.current
    val listState = rememberLazyGridState(listPosViewModel.scrollIndex, listPosViewModel.scrollOffset)
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress) {
                listPosViewModel.scrollIndex = listState.firstVisibleItemIndex
                listPosViewModel.scrollOffset = listState.firstVisibleItemScrollOffset
            }
        }
    }
    val unseenCountByMediaId = remember(showUnseen, storage.entryList, storage.watchedList) {
        if (!showUnseen) {
            emptyMap()
        } else {
            val watchedByEntryId = storage.watchedByEntryId
            storage.entriesByMediaId.mapValues { (_, entries) ->
                entries.count { entry ->
                    val watched = watchedByEntryId[entry.GUID.lowercase()]
                    watched == null || watched.maxProgress < 85F
                }
            }
        }
    }
    ScrollToTopContainer(Modifier.fillMaxSize(), scrollableState = listState) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(10.dp, 7.dp),
            state = listState
        ) {
            items(mediaList, key = { it.GUID }, contentType = { "media" }) {
                Row(modifier = Modifier.animateItem()) {
                    AnimeCard(
                        it to it.thumbID?.lowercase()?.let { id -> storage.imageById[id] },
                        showUnseenBadge = showUnseen,
                        unseenCount = if (showUnseen) unseenCountByMediaId[it.GUID.lowercase()] ?: 0 else null
                    ) { nav.pushMediaView(it) }
                }
            }
        }
    }
}

@Composable
fun MediaList(storage: MainDataViewModelStorage, mediaList: List<Media>, listPosViewModel: ListPosViewModel) {
    val nav = LocalGlobalNavigator.current
    val listState = rememberLazyListState(listPosViewModel.scrollIndex, listPosViewModel.scrollOffset)
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress) {
                listPosViewModel.scrollIndex = listState.firstVisibleItemIndex
                listPosViewModel.scrollOffset = listState.firstVisibleItemScrollOffset
            }
        }
    }
    ScrollToTopContainer(Modifier.fillMaxSize(), scrollableState = listState) {
        LazyColumn(state = listState) {
            items(mediaList, key = { it.GUID }, contentType = { "media" }) {
                Row(Modifier.animateItem().padding(3.dp)) {
                    AnimeListItem(it, it.thumbID?.lowercase()?.let { id -> storage.imageById[id] }) { nav.pushMediaView(it) }
                }
            }
        }
    }
}