package moe.styx.logic.utils

import com.russhwolf.settings.get
import com.russhwolf.settings.set
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.util.cio.*
import io.ktor.utils.io.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.styx.common.compose.http.Endpoints
import moe.styx.common.compose.settings
import moe.styx.common.compose.utils.MpvPreferences
import moe.styx.common.compose.utils.ServerStatus
import moe.styx.common.extension.eqI
import moe.styx.common.http.httpClient
import moe.styx.common.util.Log
import moe.styx.common.util.launchGlobal
import moe.styx.logic.Files
import net.lingala.zip4j.ZipFile
import java.io.File

fun generateNewConfig(
    mpvConfDir: File = Files.getMpvConfDir(),
    appDir: File = Files.getAppDir(),
    pref: MpvPreferences = MpvPreferences.getOrDefault()
) {
    generateMpvConfig(mpvConfDir, appDir, pref)
    generateInputConfig(mpvConfDir, appDir)
}

fun generateMpvConfig(
    mpvConfDir: File = Files.getMpvConfDir(),
    appDir: File = Files.getAppDir(),
    pref: MpvPreferences = MpvPreferences.getOrDefault()
) {
    val baseConfig = File(mpvConfDir, "base.conf")
    if (!baseConfig.exists())
        return

    val dynamics = File(mpvConfDir, "dynamic-profiles")
    val profiles = File(dynamics, "quality.conf")
    val downmix = File(dynamics, "downmix.conf")
    val oversample = File(dynamics, "oversample-interpolate.conf")
    val customConf = File(appDir, "custom-mpv.conf")
    val customText = if (customConf.exists()) customConf.readText().trim() else ""
    val gpuAPI = if (pref.gpuAPI eqI "auto") {
        if (System.getProperty("os.name").contains("win", true))
            "d3d11"
        else
            "vulkan"
    } else pref.gpuAPI

    val newConfig = buildString {
        appendLine("## This file is AUTO GENERATED - Changing anything here won't last.")
        appendLine(baseConfig.readText().trim())
        appendLine()
        appendLine("## Styx User Settings")
        appendLine()
        appendLine(if (pref.deband) "deband=yes" else "deband=no")
        appendLine("deband-iterations=${pref.debandIterations}")
        appendLine("vo=${pref.videoOutputDriver}")
        appendLine("gpu-api=$gpuAPI")
        appendLine("hwdec=${if (pref.hwDecoding) "auto-safe" else "no"}")
        appendLine("dither-depth=${if (pref.dither10bit) "10" else "8"}")
        if (customText.isNotEmpty()) {
            appendLine()
            appendLine("## Custom conf file")
            appendLine()
            appendLine(customText)
            appendLine()
            appendLine("## End")
        }
        if (pref.oversampleInterpol && oversample.exists()) {
            appendLine()
            appendLine(oversample.readText().trim())
        }
        if (pref.customDownmix && downmix.exists()) {
            appendLine()
            appendLine(downmix.readText().trim())
        }
        if (profiles.exists()) {
            appendLine()
            appendLine(profiles.readText().trim())
        }
    }

    File(mpvConfDir, "mpv.conf").writeText(newConfig)
}

fun generateInputConfig(
    mpvConfDir: File = Files.getMpvConfDir(),
    appDir: File = Files.getAppDir()
) {
    val baseInput = File(mpvConfDir, "input_base.conf")
    if (!baseInput.exists())
        return

    val customInput = File(appDir, "custom-input.conf")
    val customText = if (customInput.exists()) customInput.readText().trim() else ""

    val newInputConfig = buildString {
        appendLine("## This file is AUTO GENERATED - Changing anything here won't last.")
        appendLine(baseInput.readText().trim())
        if (customText.isNotEmpty()) {
            appendLine()
            appendLine("## Custom input conf file")
            appendLine()
            appendLine(customText)
            appendLine()
            appendLine("## End")
        }
    }

    File(mpvConfDir, "input.conf").writeText(newInputConfig)
}

object MpvUtils {
    private val _isMpvDownloadingFlow = MutableStateFlow(false)
    val isMpvDownloadingFlow: StateFlow<Boolean> = _isMpvDownloadingFlow.asStateFlow()

    private val _mpvVersionFlow = MutableStateFlow(settings["mpv-version", "None"])
    val mpvVersionFlow: StateFlow<String> = _mpvVersionFlow.asStateFlow()

    fun checkVersionAndDownload() {
        if (ServerStatus.lastKnown == ServerStatus.UNKNOWN)
            return
        launchGlobal {
            delay(8000)
            val response = runCatching { httpClient.get(Endpoints.MPV.url()) }.getOrElse {
                Log.w("MpvUtils::checkVersionAndDownload", it) { "Failed to check for mpv version." }
                return@launchGlobal
            }

            if (!response.status.isSuccess()) {
                Log.w("MpvUtils::checkVersionAndDownload") { "Failed to check for mpv version." }
                return@launchGlobal
            }

            val version = response.bodyAsText().trim()
            val confDir = Files.getMpvConfDir()
            val hasValidBundle = Files.getMpvDir().exists() &&
                    confDir.exists() &&
                    File(confDir, "base.conf").exists() &&
                    File(confDir, "input_base.conf").exists()

            if (settings["mpv-version", "None"].trim() eqI version && hasValidBundle) {
                if (!File(confDir, "mpv.conf").exists() || !File(confDir, "input.conf").exists()) {
                    generateNewConfig()
                }
                Log.i { "mpv version is up-to-date." }
                return@launchGlobal
            }

            if (!_isMpvDownloadingFlow.compareAndSet(false, true))
                return@launchGlobal
            val temp = File(Files.getAppDir(), "temp.zip")
            if (temp.exists())
                temp.delete()

            try {
                Log.i { "Downloading latest mpv bundle" }

                val downloadResp = httpClient.get(Endpoints.MPV_DOWNLOAD.url())
                if (!downloadResp.status.isSuccess()) {
                    Log.w("MpvUtils Downloader") { "Failed to download latest mpv bundle: ${downloadResp.status}" }
                    return@launchGlobal
                }
                val openChannel = downloadResp.bodyAsChannel()
                openChannel.copyAndClose(temp.writeChannel())
                delay(500)

                runCatching {
                    if (Files.getMpvDir().exists())
                        Files.getMpvDir().deleteRecursively()
                    ZipFile(temp).use { zip ->
                        zip.extractAll(Files.getMpvDir().absolutePath)
                    }
                    settings["mpv-version"] = version
                    _mpvVersionFlow.value = version
                    generateNewConfig()
                }.onFailure { Log.e("MpvUtils Downloader", it) { "Failed to extract downloaded file!" } }
            } catch (e: Exception) {
                Log.e("MpvUtils Downloader", e) { "Failed to download latest mpv bundle!" }
            } finally {
                if (temp.exists())
                    temp.delete()
                _isMpvDownloadingFlow.value = false
            }
        }
    }
}

