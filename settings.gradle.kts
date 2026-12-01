pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
rootProject.name = "pokecom-go-pb"
include(":pb-core", ":pb-session", ":desktop-app")
