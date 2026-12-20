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
            // Resolve AndroidX from its publishing repository before a Maven Central miss can hit a rate limit.
            google {
                name = "GoogleAndroidX"
                content { includeGroupByRegex("androidx[.].+") }
            }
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
if (providers.gradleProperty("includeWeb").orNull == "true") include(":web-converter")
