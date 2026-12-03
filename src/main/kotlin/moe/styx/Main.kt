package moe.styx

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.rememberWindowState
import com.dokar.sonner.ToastWidthPolicy
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import com.russhwolf.settings.get
import com.russhwolf.settings.set
import dev.nucleusframework.aot.runtime.AotRuntime
import dev.nucleusframework.application.aotTraining
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.darkmodedetector.isSystemInDarkMode
import dev.nucleusframework.window.WindowAppearance
import dev.nucleusframework.window.WindowAppearanceMode
import dev.nucleusframework.window.WindowBackground
import dev.nucleusframework.window.material.MaterialDecoratedWindow
import dev.nucleusframework.window.material.MaterialTitleBar
import io.kamel.image.config.LocalKamelConfig
import kotlinx.coroutines.FlowPreview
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
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.threads.StyxGateway
import moe.styx.common.compose.utils.*
import moe.styx.common.extension.formattedStrFile
import moe.styx.common.http.getHttpClient
import moe.styx.common.util.Log
import moe.styx.common.util.launchGlobal
import moe.styx.logic.DiscordRPC
import moe.styx.logic.Files
import moe.styx.views.anime.AnimeOverview
import moe.styx.views.other.AotTrainingView
import org.jetbrains.skia.Image
import java.io.File
import java.io.PrintStream
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

object Main {
    var themeMode: MutableState<String> = mutableStateOf("System")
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

@OptIn(FlowPreview::class)
fun main(args: Array<String>) {
    val isAotTraining = AotRuntime.isTraining()
    if (!isAotTraining && !args.contains("-debug") && System.getenv("STYX_DEBUG").isNullOrBlank())
        Main.setupLogFile()
    else {
        Log.i { if (isAotTraining) "Launching in AOT training mode." else "Launching in debug mode." }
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
    if (!isAotTraining) {
        if (settings["discord-rpc", true]) {
            DiscordRPC.start()
        }

        launchGlobal {
            StyxGateway.start()
            delay(10000)
            RequestQueue.start()
            DownloadQueue.start()
            while (true) {
                delay(3000)
                DiscordRPC.updateActivity()
            }
        }
    }
    Main.useMonoFont.value = settings["mono-font", false]
    Main.themeMode.value = when {
        settings.hasKey("theme") -> settings["theme", "System"]
        settings.hasKey("darkmode") -> if (settings["darkmode", true]) "Dark" else "Light"
        else -> "System"
    }
    Main.densityScale.value = settings["density-scale", 1f]
    val initialWindowWidth = settings["last_window_width", 800].dp
    val initialWindowHeight = settings["last_window_height", 750].dp

    nucleusApplication(args) {
        aotTraining(duration = 15.seconds)

        val popCalled = remember { mutableStateOf(false) }
        val windowState = rememberWindowState(width = initialWindowWidth, height = initialWindowHeight)
        val systemIsDark = isSystemInDarkMode()
        val themeMode by Main.themeMode
        val darkMode = when (themeMode.lowercase()) {
            "system" -> systemIsDark
            "light" -> false
            else -> true
        }
        val colorScheme = if (darkMode) darkScheme else lightScheme
        val windowTitle = "${BuildConfig.APP_NAME} - ${BuildConfig.APP_VERSION}"
        val windowIcon = remember {
            ClassLoader.getSystemResourceAsStream("icons/icon.png")?.use { stream ->
                BitmapPainter(Image.makeFromEncoded(stream.readBytes()).toComposeImageBitmap())
            }
        }

        MaterialTheme(
            colorScheme = colorScheme,
            shapes = AppShapes
        ) {
            MaterialDecoratedWindow(
                onCloseRequest = { onClose() },
                title = windowTitle,
                state = windowState,
                icon = windowIcon,
                onKeyEvent = {
                    if (it.key == Key.Escape) {
                        popCalled.value = true
                    }
                    false
                }
            ) {
                WindowAppearance(
                    if (darkMode) WindowAppearanceMode.Dark else WindowAppearanceMode.Light
                )
                WindowBackground(colorScheme.background)

                MaterialTitleBar {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.Start).padding(horizontal = 12.dp)
                    )
                }

                LaunchedEffect(Unit) {
                    Log.i { "Starting ${BuildConfig.APP_NAME} v${BuildConfig.APP_VERSION}" }
                }
                if (!isAotTraining) {
                    LaunchedEffect(Unit) {
                        Main.windowSizeFlow.debounce(500L).collect { size ->
                            if (size != null) {
                                settings["last_window_width"] = size.width
                                settings["last_window_height"] = size.height
                            }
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
                        val monoFont by Main.useMonoFont
                        val toasterState = rememberToasterState()
                        val font = if (monoFont) AppFont.JetbrainsMono() else AppFont.OpenSans()
                        val typography = remember(font) { font.Typography }
                        MaterialTheme(
                            colorScheme = colorScheme,
                            typography = typography,
                            shapes = AppShapes
                        ) {
                            Toaster(toasterState, darkTheme = darkMode, richColors = true, widthPolicy = { defaultToastWidthPolicy })
                            val currentSizes = fetchWindowSize()
                            val initialScreen = remember {
                                if (isAotTraining) AotTrainingView { exitApplication() } else AnimeOverview()
                            }
                            Navigator(initialScreen) { navigator ->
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
}

private fun ApplicationScope.onClose() {
    if (!AotRuntime.isTraining()) {
        runCatching { DiscordRPC.clearActivity() }
        runCatching { StyxGateway.stop() }
        runCatching { sendObject(Endpoints.LOGOUT, "") }
    }
    exitApplication()
}
