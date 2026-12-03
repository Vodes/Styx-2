import dev.nucleusframework.desktop.application.dsl.TargetFormat
import io.github.klahap.dotenv.DotEnvBuilder
import org.gradle.process.ExecOperations
import java.nio.file.Paths
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.nucleus)
    alias(libs.plugins.buildconfig)
    alias(libs.plugins.compose.hot.reload)
    alias(libs.plugins.dotenv)
    alias(libs.plugins.ktlint)
}

ktlint {
    version.set(libs.versions.ktlint.get())
    filter {
        exclude { element ->
            element.file.invariantSeparatorsPath.contains("/build/generated/")
        }
    }
}

group = "moe.styx"
version = "0.2.2-rc1"

// Necessary to have working Windows installers for rc/beta/etc versions.
// Count up by one for every release until a new MINOR version bump.
val subVersionClassifier = 7

repositories {
    google()
    mavenCentral()
    mavenLocal()
    maven("https://jitpack.io")
    maven("https://packages.jetbrains.team/maven/p/cmp/dev")
    maven("https://repo.styx.moe/releases")
    maven("https://repo.styx.moe/snapshots")
}

configurations.configureEach {
    // oshi-core brings jna-jpms; exclude non-JPMS jna pulled by mordant-jvm-jna to avoid duplicate classes when ProGuard joins jars
    exclude(group = "net.java.dev.jna", module = "jna")
}

dependencies {
    // Compose & Nucleus
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.nucleus.application)
    implementation(libs.nucleus.window.runtime)
    implementation(libs.nucleus.window.material3)

    // Misc
    implementation(libs.slf4j.simple)
    implementation(libs.zip4j)
    implementation(libs.kdiscord.ipc)
    implementation(libs.junixsocket)

    // Styx
    implementation(libs.styx.common.compose)
}

val envVars = DotEnvBuilder.dotEnv {
    addSystemEnv()
    addFileIfExists("$rootDir/.env")
}

val jlinkModules = arrayOf(
    "java.base",
    "java.desktop",
    "java.instrument",
    "java.logging",
    "java.management",
    "java.net.http",
    "java.prefs",
    "java.rmi",
    "jdk.unsupported",
    "jdk.crypto.ec"
)

nucleus.application {
    mainClass = "moe.styx.MainKt"
    jvmArgs += listOf("-Xmx1250M", "-Xms128M")
    nucleusOptimization = true
    nucleusOptimization {
        lastJdk = false
    }
    buildTypes.release.proguard {
        isEnabled = true
        optimize = false
        consumerRules = true
        configurationFiles.from(project.file("proguard.rules"))
    }
    nativeDistributions {
        modules(*jlinkModules)
        enableAotCache = true
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
        packageName = "Styx 2"
        copyright = "© 2026 Vodes & Styx contributors. All rights reserved."
        vendor = "Vodes & Styx contributors"
        homepage = envVars.getOrThrow("STYX_SITEURL")
        licenseFile.set(project.file("LICENSE"))
        windows {
            packageVersion = project.version.toString().split("-")[0] + subVersionClassifier.toString().padStart(4, '0')
            upgradeUuid = envVars["STYX_APP_GUID"]
            iconFile.set(project.file("src/main/resources/icons/icon.ico"))
            msi {
                perMachine = true
                oneClick = false
            }
        }
        linux {
            packageVersion = project.version.toString().replace("-", ".")
            iconFile.set(project.file("src/main/resources/icons/icon.png"))
            menuGroup = "AudioVideo;Video"
            shortcut = true
        }
        macOS {
            bundleID = "moe.styx.styx2"
            packageVersion = project.version.toString().let {
                if (it.startsWith("0.")) it.replaceFirst("0.", "1.") else it
            }.split("-")[0]
            pkg {
                appStore = false
            }
            dockName = project.name
            setDockNameSameAsPackageName = false
            signing {
                sign = false
            }
            iconFile.set(project.file("src/main/resources/icons/icon.icns"))
        }
    }
}

buildConfig {
    val siteURL = envVars.getOrThrow("STYX_SITEURL")
    buildConfigField("APP_NAME", project.name)
    buildConfigField("APP_VERSION", provider { "${project.version}" })
    buildConfigField("APP_SECRET", envVars.getOrThrow("STYX_SECRET"))
    buildConfigField("BASE_URL", envVars.getOrThrow("STYX_BASEURL")) // Example: https://api.company.com
    buildConfigField("SITE_URL", siteURL) // Example: https://company.com
    buildConfigField("IMAGE_URL", envVars.getOrThrow("STYX_IMAGEURL")) // Example: https://images.company.com
    buildConfigField("SITE", siteURL.split("https://").getOrElse(1) { siteURL })
    buildConfigField("BUILD_TIME", (System.currentTimeMillis() / 1000))
    buildConfigField("VERSION_CHECK_URL", "https://api.github.com/repos/Vodes/Styx-2/tags")
    buildConfigField("DISCORD_CLIENT_ID", "686174250259709983")
}

kotlin {
    jvmToolchain(25)
}

val optName by lazy { project.name.replace(" ", "-").lowercase() }
val desktopFile by lazy { File(projectDir, "${project.name.replace(" ", "-")}.desktop") }
val cleanupScriptFile by lazy { File(projectDir, "cleanup.sh") }
val buildDir by lazy { File(projectDir, "build") }
val installerOutDir by lazy { Paths.get(buildDir.absolutePath, "compose", "binaries", "installers").toFile().also { it.mkdirs() } }

interface PackagingExecOperations {
    @get:Inject val execOperations: ExecOperations
}

tasks.register("packageLinuxInstallers") {
    val execOperations = objects.newInstance<PackagingExecOperations>().execOperations
    dependsOn("packageReleaseUberJarForCurrentOS")
    doLast {
        val uberJar = Paths.get(buildDir.absolutePath, "compose", "jars").toFile().walkTopDown().find {
            it.isFile && it.name.endsWith("-release.jar", true) && it.name.startsWith(project.name, true)
        } ?: throw Exception("Could not find UberJar!")
        val icon = Paths.get(projectDir.absolutePath, "src").toFile().walkTopDown().find { it.isFile && it.name.equals("icon.png") }
            ?: throw Exception("Could not find app icon!")
        val portableDir = Paths.get(buildDir.absolutePath, "compose", "binaries", "portable").toFile().also { it.mkdirs() }
        uberJar.copyTo(File(portableDir, "$optName-all.jar"), overwrite = true)
        icon.copyTo(File(portableDir, "icon.png"), overwrite = true)
        val jlinkExe =
            getExecutableFromPath("jlink") ?: throw Exception("Please install jlink! It should be in some jdk development package on your distro.")
        execOperations.exec {
            executable = jlinkExe.absolutePath
            args = listOf(
                "--add-modules",
                jlinkModules.joinToString(","),
                "-G",
                "--no-header-files",
                "--no-man-pages",
                "--compress",
                "zip-6",
                "--output",
                File(portableDir, "jvm").absolutePath
            )
        }
        val fpmExe = getExecutableFromPath("fpm") ?: throw Exception("Please install fpm! https://fpm.readthedocs.io/en/v1.14.0/index.html")
        createNecessaryInstallerFiles()
        val types = listOf("rpm", "deb", "pacman")
        types.forEach {
            execOperations.exec {
                executable = fpmExe.absolutePath
                args(*getFpmArgs(it, "x86_64", portableDir))
            }
        }
    }
}

fun getFpmArgs(type: String, architecture: String, appImageDir: File): Array<String> = arrayOf(
    "-f",
    "-s",
    "dir",
    "-t",
    type,
    "-v",
    project.version.toString().replace("-", "."),
    "-a",
    architecture,
    "-p",
    installerOutDir.absolutePath,
    "--after-remove",
    cleanupScriptFile.absolutePath,
    "--before-upgrade",
    cleanupScriptFile.absolutePath,
    "--name",
    "styx-2",
    "--license",
    "mpl-2.0",
    "-m",
    "Vodes & Styx contributors",
    "--vendor",
    "Vodes & Styx contributors",
    "--url",
    envVars.getOrThrow("STYX_SITEURL"),
    "${appImageDir.absolutePath}/.=/opt/$optName",
    "${desktopFile.absolutePath}=/usr/share/applications/"
)

fun createNecessaryInstallerFiles() {
    desktopFile.writeText(
        """
        [Desktop Entry]
        Name=${project.name}
        Comment=Your friendly neighborhood anime streaming service
        Exec=bash -c "/opt/$optName/jvm/bin/java --enable-native-access=ALL-UNNAMED -Xmx1250M -Xms128M -jar /opt/$optName/$optName-all.jar"
        Icon=/opt/$optName/icon.png
        Terminal=false
        Type=Application
        Categories=AudioVideo;Video
        MimeType=
        """.trimIndent()
    )
    cleanupScriptFile.writeText("rm -rf /opt/$optName ; rm -f /usr/share/applications/${desktopFile.name}")
}

fun getExecutableFromPath(name: String): File? {
    var name = name
    val isWindows = System.getProperty("os.name").contains("win", true)
    if (isWindows && !name.contains(".exe"))
        name = "$name.exe"
    val pathDirs = System.getenv("PATH").split(File.pathSeparator)
        .map { File(it) }.filter { it.exists() && it.isDirectory }

    return pathDirs.flatMap { it.listFiles()?.asList() ?: listOf() }.find { (if (isWindows) it.name else it.nameWithoutExtension).equals(name, true) }
}
