package moe.styx.views.anime.tabs

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.*
import com.russhwolf.settings.get
import kotlinx.coroutines.runBlocking
import moe.styx.common.compose.components.search.MediaSearch
import moe.styx.common.compose.extensions.createTabOptions
import moe.styx.common.compose.extensions.getDistinctCategories
import moe.styx.common.compose.extensions.getDistinctGenres
import moe.styx.common.compose.files.Stores
import moe.styx.common.compose.navigation.*
import moe.styx.common.compose.settings
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.utils.SearchState
import moe.styx.common.compose.viewmodels.ListPosViewModel
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.extension.toBoolean
import moe.styx.views.barWithListComp

class MediaListView(private val movies: Boolean = false, private val favourites: Boolean = false) : Tab {
    override val options: TabOptions
        @Composable
        get() {
            return if (favourites)
                createTabOptions("Favourites", Icons.Default.Star)
            else if (movies)
                createTabOptions("Movies", Icons.Default.Movie)
            else
                createTabOptions("Shows", Icons.Default.Tv)
        }

    override val key: ScreenKey
        get() {
            return if (favourites)
                "favourites-view"
            else if (movies)
                "movies-view"
            else
                "shows-view"
        }

    @Composable
    override fun Content() {
        val nav = LocalGlobalNavigator.current
        val sm = nav.rememberNavigatorScreenModel("main-vm") { MainDataViewModel() }
        val storage by sm.storageFlow.collectAsState()
        val searchStore = if (favourites) Stores.favSearchState else if (movies) Stores.movieSearchState else Stores.showSearchState

        val key = if (favourites) "favourites" else if (movies) "movies" else "shows"
        val useList = if (favourites) false else settings["$key-list", false]
        val listPosModel = nav.rememberNavigatorScreenModel("$key-pos-$useList") { ListPosViewModel() }

        val filtered = remember(storage.mediaList, if (favourites) storage.favouritesList else null, favourites, movies) {
            storage.mediaList.let { mediaList ->
                if (favourites) {
                    val favouriteByMediaId = storage.favouriteByMediaId
                    mediaList.filter { m -> m.GUID.lowercase() in favouriteByMediaId }
                } else {
                    if (movies) mediaList.filter { !it.isSeries.toBoolean() } else mediaList.filter { it.isSeries.toBoolean() }
                }
            }
        }
        val availableGenres = remember(filtered) { filtered.getDistinctGenres() }
        val availableCategories = remember(filtered, storage.categoryList) { filtered.getDistinctCategories(storage.categoryList) }
        val initialState = remember(searchStore) { runBlocking { searchStore.get() ?: SearchState() } }
        val previousSearch = remember(searchStore) { arrayOfNulls<MediaSearch>(1) }
        val mediaSearch = remember(searchStore, availableGenres, availableCategories, favourites) {
            MediaSearch(searchStore, previousSearch[0]?.currentState ?: initialState, availableGenres, availableCategories, favourites)
                .also { previousSearch[0] = it }
        }
        barWithListComp(
            mediaSearch,
            mediaSearch.currentState,
            storage,
            filtered,
            useList,
            listPosModel,
            favourites,
            if (favourites) storage.favouritesList else emptyList()
        )
    }
}
