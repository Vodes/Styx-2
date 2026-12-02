package moe.styx

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.dokar.sonner.ToastWidthPolicy
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import com.russhwolf.settings.get
import com.russhwolf.settings.set
import io.kamel.image.config.LocalKamelConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import moe.styx.Styx_2.BuildConfig
import moe.styx.common.compose.AppConfig
import moe.styx.common.compose.AppContextImpl.appConfig
import moe.styx.common.compose.components.*
import moe.styx.common.compose.extensions.kamelConfig
import moe.styx.common.compose.http.Endpoints
import moe.styx.common.compose.http.sendObject
import moe.styx.common.compose.navigation.Navigator
import moe.styx.common.compose.navigation.StyxCurrentScreen
import moe.styx.common.compose.settings
import moe.styx.common.compose.threads.DownloadQueue
import moe.styx.common.compose.threads.Heartbeats
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.utils.*
import moe.styx.common.extension.formattedStrFile
import moe.styx.common.http.getHttpClient
import moe.styx.common.util.Log
import moe.styx.common.util.launchGlobal
import moe.styx.logic.DiscordRPC
import moe.styx.logic.Files
import moe.styx.logic.runner.currentPlayer
import moe.styx.views.anime.AnimeOverview
import java.io.File
import java.io.PrintStream
import kotlin.time.Clock

object Main {
    var isUiModeDark: MutableState<Boolean> = mutableStateOf(true)
    var useMonoFont: MutableState<Boolean> = mutableStateOf(false)
    var densityScale: MutableState<Float> = mutableStateOf(1f)

    private val _windowSizeFlow = MutableStateFlow<IntSize?>(null)
    val windowSizeFlow: MutableStateFlow<IntSize?>
        get() = _windowSizeFlow

    var wasLaunchedInDebug = false

    fun setupLogFile() {
        val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).formattedStrFile()
        val dir = File(Files.getAppDir(), "Logs")
        dir.mkdirs()
        val file = File(dir, "Log - $time.txt")
        val stream = PrintStream(file.outputStream())
        System.setOut(stream)
        System.setErr(stream)
        if (settings["enable-debug-logs", false])
            Log.debugEnabled = true
    }
}

private val defaultToastWidthPolicy = ToastWidthPolicy(0.dp, 450.dp)

fun main(args: Array<String>) {
    if (!args.contains("-debug") && System.getenv("STYX_DEBUG").isNullOrBlank())
        Main.setupLogFile()
    else {
        Log.i { "Launching in debug mode." }
        Main.wasLaunchedInDebug = true
        Log.debugEnabled = true
    }
    getHttpClient("${BuildConfig.APP_NAME} - ${BuildConfig.APP_VERSION}", true)
    val cachedAppConfig = AppConfig(
        BuildConfig.APP_SECRET,
        BuildConfig.APP_VERSION,
        BuildConfig.BASE_URL,
        BuildConfig.IMAGE_URL,
        null,
        Files.getCacheDir().absolutePath,
        Files.getDataDir().absolutePath,
        BuildConfig.VERSION_CHECK_URL,
        site = BuildConfig.SITE,
        siteURL = BuildConfig.SITE_URL
    )
    appConfig = { cachedAppConfig }
    if (settings["discord-rpc", true]) {
        DiscordRPC.start()
    }

    launchGlobal {
        Heartbeats.start()
        delay(10000)
        RequestQueue.start()
        DownloadQueue.start()
        while (true) {
            delay(3000)
            DiscordRPC.updateActivity()
            if (currentPlayer == null)
                Heartbeats.mediaActivity = null
        }
    }
    Main.useMonoFont.value = settings["mono-font", false]
    Main.isUiModeDark.value = settings["darkmode", true]
    Main.densityScale.value = settings["density-scale", 1f]
    val initialWindowWidth = settings["last_window_width", 800].dp
    val initialWindowHeight = settings["last_window_height", 750].dp

    application {
        val popCalled = remember { mutableStateOf(false) }
        val windowState = rememberWindowState(width = initialWindowWidth, height = initialWindowHeight)

        Window(
            onCloseRequest = { onClose() },
            title = "${BuildConfig.APP_NAME} - ${BuildConfig.APP_VERSION}",
            state = windowState,
            icon = painterResource("icons/icon.ico"),
            onKeyEvent = {
                if (it.key == Key.Escape) {
                    popCalled.value = true
                }
                false
            }
        ) {
            LaunchedEffect(Unit) {
                Log.i { "Compose window initialized with: ${window.renderApi}" }
                Log.i { "Starting ${BuildConfig.APP_NAME} v${BuildConfig.APP_VERSION}" }
            }
            LaunchedEffect(Unit) {
                Main.windowSizeFlow.debounce(500L).collect { size ->
                    if (size != null) {
                        settings["last_window_width"] = size.width
                        settings["last_window_height"] = size.height
                    }
                }
            }
            Surface(modifier = Modifier.fillMaxSize()) {
                val currentDensity = LocalDensity.current
                val densityScale by Main.densityScale
                val scaledDensity = remember(currentDensity.density, densityScale) {
                    Density(currentDensity.density * densityScale)
                }
                LaunchedEffect(windowState.size) {
                    with(currentDensity) {
                        Main.windowSizeFlow.emit(IntSize(windowState.size.width.roundToPx(), windowState.size.height.roundToPx()))
                    }
                }
                CompositionLocalProvider(LocalDensity provides scaledDensity) {
                    val darkMode by Main.isUiModeDark
                    val monoFont by Main.useMonoFont
                    val toasterState = rememberToasterState()
                    val font = if (monoFont) AppFont.JetbrainsMono() else AppFont.OpenSans()
                    val typography = remember(font) { font.Typography }
                    MaterialTheme(
                        colorScheme = if (darkMode) darkScheme else lightScheme,
                        typography = typography,
                        shapes = AppShapes
                    ) {
                        Toaster(toasterState, darkTheme = darkMode, richColors = true, widthPolicy = { defaultToastWidthPolicy })
                        val currentSizes = fetchWindowSize()
                        Navigator(AnimeOverview()) { navigator ->
                            CompositionLocalProvider(
                                LocalGlobalNavigator provides navigator,
                                LocalKamelConfig provides kamelConfig,
                                LocalLayoutSize provides currentSizes,
                                LocalToaster provides toasterState
                            ) {
                                LaunchedEffect(popCalled.value) {
                                    if (popCalled.value) {
                                        navigator.pop()
                                        popCalled.value = false
                                    }
                                }
                                StyxCurrentScreen(
                                    navigator,
                                    slideAnimationSpec = spring(
                                        stiffness = Spring.StiffnessMedium,
                                        visibilityThreshold = IntOffset.VisibilityThreshold
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ApplicationScope.onClose() {
    runCatching { DiscordRPC.clearActivity() }
    runCatching { sendObject(Endpoints.LOGOUT, "") }
    exitApplication()
}
