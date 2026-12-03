pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        maven("https://packages.jetbrains.team/maven/p/cmp/dev")
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
rootProject.name = "Styx 2"

val localCommonCompose = file("../Styx-Common-Compose")
if (localCommonCompose.isDirectory) {
    includeBuild(localCommonCompose) {
        dependencySubstitution {
            substitute(module("moe.styx:styx-common-compose"))
                .using(project(":styx-common-compose"))
        }
    }
}
