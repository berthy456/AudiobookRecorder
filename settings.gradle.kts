pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()

        // Pour Vosk (future phase)
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "AudiobookRecorderIntelligent"

include(":app")
include(":data")
include(":domain")
include(":core")
include(":features:recording")
include(":features:library")