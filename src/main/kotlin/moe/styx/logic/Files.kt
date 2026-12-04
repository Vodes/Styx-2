package moe.styx.logic

import moe.styx.common.extension.containsAny
import moe.styx.common.extension.currentUnixSeconds
import moe.styx.common.util.launchThreaded
import java.io.File

object Files {
    private val cachedAppDir: File by lazy {
        if (System.getProperty("os.name").lowercase().contains("win")) {
            val styxDir = File(System.getenv("APPDATA"), "Styx")
            File(styxDir, "App").also { it.mkdirs() }
        } else {
            var configDir = File(System.getProperty("user.home"), ".config")
            val xdgDirEnv = System.getenv("XDG_CONFIG_HOME")
            if (!xdgDirEnv.isNullOrBlank() && File(xdgDirEnv).exists())
                configDir = File(xdgDirEnv)
            val styxDir = File(configDir, "Styx")
            File(styxDir, "App").also { it.mkdirs() }
        }
    }

    private val cachedDataDir: File by lazy {
        val oldChangesJson = File(cachedAppDir, "changes.json")
        if (oldChangesJson.exists()) {
            runCatching {
                oldChangesJson.delete()
                File(cachedAppDir, "Data").deleteRecursively()
            }
        }
        val dir = File(cachedAppDir, "Data").also { it.mkdirs() }
        launchThreaded { cleanUpLegacyData() }
        dir
    }

    private val cachedCacheDir: File by lazy {
        File(cachedAppDir, "Cache").also { it.mkdirs() }
    }

    private val cachedMpvDir: File by lazy {
        File(cachedAppDir, "mpv")
    }

    private val cachedMpvConfDir: File by lazy {
        File(cachedMpvDir, "portable_config")
    }

    fun getDataDir(): File = cachedDataDir

    fun getCacheDir(): File = cachedCacheDir

    fun getAppDir(): File = cachedAppDir

    fun getLogsDir(): File = File(cachedAppDir, "Logs").also { it.mkdirs() }

    fun getMpvDir(): File = cachedMpvDir

    fun getMpvConfDir(): File = cachedMpvConfDir

    private fun cleanUpLegacyData() {
        val imageDir = File(cachedAppDir, "Images")
        if (imageDir.exists() && imageDir.isDirectory) {
            runCatching { imageDir.deleteRecursively() }
        }
        val logsDir = File(cachedAppDir, "Logs")
        if (logsDir.exists()) {
            val files = logsDir.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
            if (files.size > 25) {
                files.take(files.size - 10).forEach {
                    runCatching { it.delete() }
                }
            }
        }
        val currentMillis = currentUnixSeconds() * 1000
        val installerFiles = cachedAppDir.listFiles()?.toList() ?: emptyList()
        installerFiles
            .filter { it.name.containsAny("msi", "rpm", "deb") }
            .filter { it.lastModified() < (currentMillis - 30000) }
            .forEach {
                runCatching { it.delete() }
            }
    }
}
