buildscript {
    if (providers.gradleProperty("includePlayer").orNull == "true") {
        repositories { google(); mavenCentral(); gradlePluginPortal() }
        dependencies { classpath("com.android.tools.build:gradle:9.3.1") }
        configurations.classpath {
            resolutionStrategy.force("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
        }
    }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
}
allprojects {
    group = "org.digihori.pb"
    version = "0.1.0-SNAPSHOT"
}
tasks.register("verify") {
    group = "verification"
    description = "Checks the product core, session and desktop contracts."
    dependsOn(":pb-core:jvmTest", ":pb-session:jvmTest", ":desktop-app:test")
}
