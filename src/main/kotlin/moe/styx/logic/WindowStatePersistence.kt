package moe.styx.logic

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.russhwolf.settings.get
import com.russhwolf.settings.set
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import moe.styx.common.compose.settings
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

data class PersistedWindowState(
    val width: Dp,
    val height: Dp,
    val placement: WindowPlacement
)

object WindowStatePersistence {
    private const val DEFAULT_WINDOW_WIDTH_DP = 800
    private const val DEFAULT_WINDOW_HEIGHT_DP = 750
    private const val MIN_WINDOW_WIDTH_DP = 320
    private const val MIN_WINDOW_HEIGHT_DP = 240
    private const val KEY_WINDOW_WIDTH_DP = "last_window_width_dp"
    private const val KEY_WINDOW_HEIGHT_DP = "last_window_height_dp"
    private const val KEY_WINDOW_MAXIMIZED = "last_window_maximized"
    private const val LEGACY_KEY_WINDOW_WIDTH = "last_window_width"
    private const val LEGACY_KEY_WINDOW_HEIGHT = "last_window_height"

    private data class Snapshot(
        val size: DpSize,
        val placement: WindowPlacement,
        val isMinimized: Boolean
    )

    fun load(isAotTraining: Boolean): PersistedWindowState {
        if (isAotTraining) {
            return PersistedWindowState(
                width = DEFAULT_WINDOW_WIDTH_DP.dp,
                height = DEFAULT_WINDOW_HEIGHT_DP.dp,
                placement = WindowPlacement.Floating
            )
        }
        // Legacy keys stored physical pixels multiplied by display density and grew on every launch on HiDPI displays.
        if (settings.hasKey(LEGACY_KEY_WINDOW_WIDTH)) settings.remove(LEGACY_KEY_WINDOW_WIDTH)
        if (settings.hasKey(LEGACY_KEY_WINDOW_HEIGHT)) settings.remove(LEGACY_KEY_WINDOW_HEIGHT)

        val savedWidth = settings[KEY_WINDOW_WIDTH_DP, DEFAULT_WINDOW_WIDTH_DP]
            .takeIf { it > 0 }
            ?.coerceAtLeast(MIN_WINDOW_WIDTH_DP)
            ?: DEFAULT_WINDOW_WIDTH_DP
        val savedHeight = settings[KEY_WINDOW_HEIGHT_DP, DEFAULT_WINDOW_HEIGHT_DP]
            .takeIf { it > 0 }
            ?.coerceAtLeast(MIN_WINDOW_HEIGHT_DP)
            ?: DEFAULT_WINDOW_HEIGHT_DP
        val placement = if (settings[KEY_WINDOW_MAXIMIZED, false]) {
            WindowPlacement.Maximized
        } else {
            WindowPlacement.Floating
        }
        return PersistedWindowState(
            width = savedWidth.dp,
            height = savedHeight.dp,
            placement = placement
        )
    }

    @OptIn(FlowPreview::class)
    suspend fun observe(windowState: WindowState) {
        snapshotFlow { snapshotOf(windowState) }
            .distinctUntilChanged()
            .debounce(500.milliseconds)
            .collect { save(it) }
    }

    fun save(windowState: WindowState) {
        save(snapshotOf(windowState))
    }

    private fun snapshotOf(windowState: WindowState) = Snapshot(
        size = windowState.size,
        placement = windowState.placement,
        isMinimized = windowState.isMinimized
    )

    private fun save(snapshot: Snapshot) {
        if (snapshot.isMinimized) return
        when (snapshot.placement) {
            WindowPlacement.Floating -> {
                if (snapshot.size.width.isSpecified && snapshot.size.height.isSpecified) {
                    val rawWidth = snapshot.size.width.value
                    val rawHeight = snapshot.size.height.value
                    if (rawWidth.isFinite() && rawHeight.isFinite()) {
                        val widthDp = rawWidth.roundToInt()
                        val heightDp = rawHeight.roundToInt()
                        if (widthDp >= MIN_WINDOW_WIDTH_DP && heightDp >= MIN_WINDOW_HEIGHT_DP) {
                            if (settings[KEY_WINDOW_WIDTH_DP, -1] != widthDp) {
                                settings[KEY_WINDOW_WIDTH_DP] = widthDp
                            }
                            if (settings[KEY_WINDOW_HEIGHT_DP, -1] != heightDp) {
                                settings[KEY_WINDOW_HEIGHT_DP] = heightDp
                            }
                        }
                    }
                }
                if (settings[KEY_WINDOW_MAXIMIZED, false]) {
                    settings[KEY_WINDOW_MAXIMIZED] = false
                }
            }

            WindowPlacement.Maximized -> {
                if (!settings[KEY_WINDOW_MAXIMIZED, false]) {
                    settings[KEY_WINDOW_MAXIMIZED] = true
                }
            }

            WindowPlacement.Fullscreen -> Unit
        }
    }
}
