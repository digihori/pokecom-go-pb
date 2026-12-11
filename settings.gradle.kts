pluginManagement {
    repositories {
        if (providers.gradleProperty("ciMavenCentralMirror").orNull == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        if (providers.gradleProperty("ciMavenCentralMirror").orNull == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        mavenCentral()
        google()
    }
}
rootProject.name = "pokecom-go-pb"
include(":pb-core", ":pb-session", ":desktop-app")
if (providers.gradleProperty("includePlayer").orNull == "true") include(":player-android")
if (providers.gradleProperty("includePlayerIos").orNull == "true") include(":player-ios")
