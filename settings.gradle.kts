pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
rootProject.name = "pokecom-go-pb"
include(":pb-core", ":pb-session", ":desktop-app")
if (providers.gradleProperty("includePlayer").orNull == "true") include(":player-android")
if (providers.gradleProperty("includePlayerIos").orNull == "true") include(":player-ios")
