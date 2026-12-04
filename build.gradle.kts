import dev.nucleusframework.desktop.application.dsl.TargetFormat
import io.github.klahap.dotenv.DotEnvBuilder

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
version = "0.2.4-beta1"

// Necessary to have working Windows installers for rc/beta/etc versions.
// Count up by one for every release until a new PATCH version bump.
val subVersionClassifier = 0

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
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Pacman)
        packageName = "Styx 2"
        description = "Your friendly neighborhood anime streaming service"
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
            packageName = "styx-2"
            packageVersion = project.version.toString()
            // Nucleus uses these desktop entries for every Linux package format.
            appImage.desktopEntries = mapOf("Name" to project.name)
            iconFile.set(project.file("src/main/resources/icons/icon.png"))
            appCategory = "AudioVideo;Video"
            debMaintainer = "Vodes & Styx contributors"
            rpmLicenseType = "MPL-2.0"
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
